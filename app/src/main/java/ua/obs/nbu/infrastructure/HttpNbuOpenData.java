package ua.obs.nbu.infrastructure;

import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.net.URI;
import java.util.concurrent.Semaphore;
import javax.net.ssl.SSLSocket;
import org.apache.hc.client5.http.classic.methods.HttpGet;
import org.apache.hc.client5.http.config.ConnectionConfig;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.client5.http.ssl.DefaultClientTlsStrategy;
import org.apache.hc.client5.http.ssl.HostnameVerificationPolicy;
import org.apache.hc.core5.http.ClassicHttpResponse;
import org.apache.hc.core5.reactor.ssl.SSLBufferMode;
import org.apache.hc.core5.ssl.SSLContexts;
import org.apache.hc.core5.util.Timeout;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import ua.obs.nbu.application.NbuOpenData;
import ua.obs.nbu.domain.NbuProblem;

/**
 * Client of bank.gov.ua, whose server offers TLS 1.2 at most. The weaker protocol is enabled on this client's sockets only,
 * with forward-secret AEAD suites and full certificate and host name verification. Requests carry no OBS data.
 */
@Component
public class HttpNbuOpenData implements NbuOpenData {
    private static final String[] PROTOCOLS = {"TLSv1.2"};
    private static final String[] GROUPS = {"x25519", "secp256r1", "secp384r1"};
    private static final String[] SUITES = {"TLS_ECDHE_ECDSA_WITH_AES_256_GCM_SHA384", "TLS_ECDHE_ECDSA_WITH_AES_128_GCM_SHA256",
            "TLS_ECDHE_RSA_WITH_AES_256_GCM_SHA384", "TLS_ECDHE_RSA_WITH_AES_128_GCM_SHA256"};
    private static final int CONCURRENCY = 4;
    private final NbuProperties properties;
    private final CloseableHttpClient http;
    private final Semaphore slots = new Semaphore(CONCURRENCY);
    private final JsonMapper json = JsonMapper.builder().enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).build();

    public HttpNbuOpenData(NbuProperties properties) {
        this.properties = properties;
        var tls = new DefaultClientTlsStrategy(SSLContexts.createSystemDefault(), PROTOCOLS, SUITES, SSLBufferMode.STATIC,
                HostnameVerificationPolicy.BUILTIN, null) {
            @Override protected void initializeSocket(SSLSocket socket) {
                // The process-wide default allows only the hybrid group, which TLS 1.2 cannot negotiate.
                var parameters = socket.getSSLParameters();
                parameters.setNamedGroups(GROUPS);
                socket.setSSLParameters(parameters);
            }
        };
        var connections = PoolingHttpClientConnectionManagerBuilder.create().setTlsSocketStrategy(tls).setMaxConnPerRoute(CONCURRENCY)
                .setDefaultConnectionConfig(ConnectionConfig.custom().setConnectTimeout(Timeout.of(properties.connectTimeout()))
                        .setSocketTimeout(Timeout.of(properties.responseTimeout())).setTimeToLive(Timeout.ofMinutes(5)).build()).build();
        http = HttpClients.custom().setConnectionManager(connections).disableRedirectHandling().disableCookieManagement()
                .disableAutomaticRetries().setUserAgent("obs-nbu-adapter")
                .setDefaultRequestConfig(RequestConfig.custom().setResponseTimeout(Timeout.of(properties.responseTimeout())).build()).build();
    }

    @Override public JsonNode get(String path) {
        var uri = URI.create(properties.origin() + path);
        try {
            slots.acquire();
            try {
                for (int attempt = 1; ; attempt++) {
                    try { return http.execute(new HttpGet(uri), this::read); }
                    catch (IOException unavailable) {
                        if (attempt >= properties.attempts()) throw NbuProblem.unavailable(unavailable);
                        Thread.sleep(250L << attempt);
                    }
                }
            } finally { slots.release(); }
        } catch (InterruptedException stopping) {
            Thread.currentThread().interrupt();
            throw NbuProblem.unavailable(stopping);
        }
    }

    private JsonNode read(ClassicHttpResponse response) throws IOException {
        int status = response.getCode();
        if (status == 404) throw NbuProblem.notFound("NBU_DATA_NOT_FOUND");
        // An IOException is retried; other answers will not improve.
        if (status == 429 || status >= 500) throw new IOException("HTTP " + status);
        if (status != 200 || response.getEntity() == null) throw NbuProblem.rejected("UNEXPECTED_NBU_STATUS");
        byte[] body;
        try (var content = response.getEntity().getContent()) { body = content.readNBytes(properties.maxResponseBytes() + 1); }
        if (body.length > properties.maxResponseBytes()) throw NbuProblem.rejected("NBU_RESPONSE_TOO_LARGE");
        try { return json.readTree(body); }
        catch (JacksonException malformed) { throw NbuProblem.rejected("INVALID_NBU_JSON"); }
    }

    @PreDestroy void close() throws IOException { http.close(); }
}
