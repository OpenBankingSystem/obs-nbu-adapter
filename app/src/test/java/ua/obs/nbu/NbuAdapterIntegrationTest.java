package ua.obs.nbu;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import io.grpc.ManagedChannel;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.netty.GrpcSslContexts;
import io.grpc.netty.NettyChannelBuilder;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.grpc.server.lifecycle.GrpcServerLifecycle;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import ua.obs.nbu.api.v1.DirectoryEntry;
import ua.obs.nbu.api.v1.GetDirectoryRequest;
import ua.obs.nbu.api.v1.GetOfficialRatesRequest;
import ua.obs.nbu.api.v1.ListDirectoriesRequest;
import ua.obs.nbu.api.v1.NbuDataServiceGrpc;

/** Real gRPC/mTLS and HTTP client against a local stand-in that answers in the National Bank's formats. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class NbuAdapterIntegrationTest {
    private static final String DIM = "/NBUStatService/v1/statdirectory/stat/dim";
    private static final String RATES = "/NBUStatService/v1/statdirectory/exchange?date=20261020&json";
    private static final String USD = "{\"r030\":840,\"txt\":\"Долар США\",\"rate\":44.9557,\"cc\":\"USD\",\"exchangedate\":\"20.10.2026\",\"special\":null}";
    private static final String GEL = "{\"r030\":8,\"txt\":\"Тест\",\"rate\":0.000000012345,\"cc\":\"ALL\",\"exchangedate\":\"20.10.2026\"}";
    private record Answer(int status, String body) { }
    private static final Map<String, Answer> ANSWERS = new ConcurrentHashMap<>();
    private static final AtomicInteger CALLS = new AtomicInteger();
    private static final AtomicInteger FAILURES = new AtomicInteger();
    private static final HttpServer bank;
    private static final TlsTestMaterial tls;
    static {
        try {
            tls = new TlsTestMaterial();
            bank = HttpServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0);
            bank.createContext("/", exchange -> {
                CALLS.incrementAndGet();
                var answer = FAILURES.getAndUpdate(left -> Math.max(0, left - 1)) > 0 ? new Answer(503, "")
                        : ANSWERS.getOrDefault(exchange.getRequestURI().toString(), new Answer(404, "{}"));
                var body = answer.body().getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(answer.status(), body.length == 0 ? -1 : body.length);
                if (body.length > 0) exchange.getResponseBody().write(body);
                exchange.close();
            });
            bank.start();
        } catch (Exception failure) { throw new ExceptionInInitializerError(failure); }
    }

    @DynamicPropertySource static void properties(DynamicPropertyRegistry p) {
        p.add("spring.grpc.server.port", () -> 0);
        p.add("spring.ssl.bundle.pem.grpc-server.keystore.certificate", () -> tls.authorized.certificate().toString());
        p.add("spring.ssl.bundle.pem.grpc-server.keystore.private-key", () -> tls.authorized.key().toString());
        p.add("spring.ssl.bundle.pem.grpc-server.truststore.certificate", () -> tls.caCertificate.toString());
        p.add("nbu.grpc.readers", () -> "spiffe://obs.test/reference-data");
        p.add("nbu.source.origin", () -> "http://127.0.0.1:" + bank.getAddress().getPort());
        p.add("nbu.source.max-response-bytes", () -> 4096);
    }

    @Autowired GrpcServerLifecycle server;
    private static ManagedChannel reader;

    @BeforeEach void reset() { ANSWERS.clear(); CALLS.set(0); FAILURES.set(0); }
    @AfterAll static void close() { bank.stop(0); if (reader != null) reader.shutdownNow(); }

    @Test void ratesKeepExactDecimalsAndUnpublishedDaysAreEmpty() throws Exception {
        ANSWERS.put(RATES, new Answer(200, "[" + USD + "," + GEL + "]"));
        var rates = stub().getOfficialRates(rates("2026-10-20"));
        assertThat(rates.getDate()).isEqualTo("2026-10-20");
        assertThat(rates.getRates(0).getUahPerUnit()).isEqualTo("44.9557");
        assertThat(rates.getRates(1).getUahPerUnit()).isEqualTo("0.000000012345");
        assertThat(rates.getRates(1).getNumericCode()).isEqualTo("008");
        ANSWERS.put(RATES, new Answer(200, "[]"));
        assertThat(stub().getOfficialRates(rates("2026-10-20")).getRatesCount()).isZero();
    }

    @Test void suspiciousRatesAreRejectedAsAWhole() {
        for (var body : new String[] {"{}", "[" + USD + "," + USD + "]", "[" + USD.replace("20.10.2026", "19.10.2026") + "]",
                "[" + USD.replace("44.9557", "0") + "]", "[" + USD.replace("44.9557", "\"44.9557\"") + "]", "[" + USD.replace("USD", "usd") + "]",
                "<html>", "[" + " ".repeat(5000) + "]"}) {
            ANSWERS.put(RATES, new Answer(200, body));
            assertStatus(Status.Code.FAILED_PRECONDITION, () -> stub().getOfficialRates(rates("2026-10-20")));
        }
        for (var date : new String[] {"", "20261020", "1990-01-01", "2999-01-01"})
            assertStatus(Status.Code.INVALID_ARGUMENT, () -> stub().getOfficialRates(rates(date)));
    }

    @Test void outagesAreRetriedAndThenReportedAsUnavailable() throws Exception {
        ANSWERS.put(RATES, new Answer(200, "[" + USD + "]"));
        FAILURES.set(2);
        assertThat(stub().getOfficialRates(rates("2026-10-20")).getRatesCount()).isEqualTo(1);
        assertThat(CALLS).hasValue(3);
        FAILURES.set(3);
        assertStatus(Status.Code.UNAVAILABLE, () -> stub().getOfficialRates(rates("2026-10-20")));
    }

    @Test void directoriesAreKeyedByTheirOwnCodeOrByACombination() throws Exception {
        ANSWERS.put(DIM, new Answer(200, "[{\"typeMnemonic\":\"kl_r040\",\"typeName\":\"R040 Код статті\",\"lastModify\":\"2026-01-02T00:00:00.000\"}]"));
        assertThat(stub().listDirectories(ListDirectoriesRequest.getDefaultInstance()).getDirectoriesList())
                .extracting(info -> info.getCode() + info.hasRevision()).containsExactly("banksfalse", "bank_branchesfalse", "kl_r040true");
        ANSWERS.put(DIM + "/kl_r040", new Answer(200,
                "[{\"TXT\":\" Послуги \",\"R040\":\"2507\",\"R041\":\"2\",\"DECL\":null},{\"TXT\":\"Без коду\",\"R040\":null,\"R041\":null}]"));
        var own = stub().getDirectory(directory("kl_r040"));
        assertThat(own.getKeyFieldsList()).containsExactly("R040");
        assertThat(own.getEntriesList()).containsExactly(DirectoryEntry.newBuilder().setCode("2507").setName("Послуги").putAttributes("R041", "2").build());
        ANSWERS.put(DIM + "/kl_d020", new Answer(200, "[{\"D020\":\"01\",\"R020\":\"2082\",\"TXT\":\"А\"},{\"D020\":\"01\",\"R020\":\"2083\",\"TXT\":\"Б\"}]"));
        var combined = stub().getDirectory(directory("kl_d020"));
        assertThat(combined.getKeyFieldsList()).containsExactly("D020", "R020");
        assertThat(combined.getEntriesList()).extracting(DirectoryEntry::getCode).containsExactly("01:2082", "01:2083");
        ANSWERS.put(DIM + "/kl_d020", new Answer(200, "[{\"D020\":\"01\",\"TXT\":\"А\"},{\"D020\":\"01\",\"TXT\":\"Б\"}]"));
        assertStatus(Status.Code.FAILED_PRECONDITION, () -> stub().getDirectory(directory("kl_d020")));
        assertStatus(Status.Code.NOT_FOUND, () -> stub().getDirectory(directory("kl_missing")));
        assertStatus(Status.Code.INVALID_ARGUMENT, () -> stub().getDirectory(directory("../exchange")));
    }

    @Test void onlyOperatingBanksAreActive() throws Exception {
        var closed = "{\"GLMFO\":300012,\"MFO\":300012,\"TYP\":0,\"KSTAN\":4,\"SHORTNAME\":\"Закритий\",\"N_STAN\":\"Ліквідація\",\"IDNBU\":\"300012\",\"D_OPEN\":\"26.08.1992\"}";
        var open = "{\"GLMFO\":322001,\"MFO\":322001,\"TYP\":0,\"KSTAN\":1,\"STAN_GOL\":1,\"SHORTNAME\":\"Чинний\",\"N_STAN\":\"Нормальний\",\"IDNBU\":\"322001\"}";
        var branch = "{\"GLMFO\":322001,\"MFO\":322001,\"TYP\":2,\"KSTAN\":1,\"STAN_GOL\":1,\"SHORTNAME\":\"Відділення\",\"IDNBU\":\"ABC123\"}";
        ANSWERS.put("/NBU_BankInfo/get_data_branch?json", new Answer(200, "[" + closed + "," + open + "," + branch + "]"));
        ANSWERS.put("/NBU_BankInfo/get_data_branch_glbank?json", new Answer(200, "[" + open + "]"));
        var banks = stub().getDirectory(directory("banks")).getEntriesList();
        assertThat(banks).extracting(entry -> entry.getCode() + entry.getAttributesOrThrow("ACTIVE")).containsExactly("300012false", "322001true");
        assertThat(banks.getFirst().getAttributesOrThrow("OPENED")).isEqualTo("1992-08-26");
        var branches = stub().getDirectory(directory("bank_branches")).getEntriesList();
        assertThat(branches).singleElement().satisfies(entry -> {
            assertThat(entry.getCode()).isEqualTo("ABC123");
            assertThat(entry.getAttributesOrThrow("BANK_CODE")).isEqualTo("322001");
        });
        // An empty register must not make every bank unknown.
        ANSWERS.put("/NBU_BankInfo/get_data_branch_glbank?json", new Answer(200, "[]"));
        assertStatus(Status.Code.FAILED_PRECONDITION, () -> stub().getDirectory(directory("banks")));
    }

    @Test void onlyAllowlistedWorkloadsMayRead() throws Exception {
        var stranger = channel(tls.denied);
        try {
            assertStatus(Status.Code.PERMISSION_DENIED, () -> NbuDataServiceGrpc.newBlockingStub(stranger)
                    .withDeadlineAfter(10, TimeUnit.SECONDS).listDirectories(ListDirectoriesRequest.getDefaultInstance()));
        } finally { stranger.shutdownNow(); }
        assertThat(CALLS).hasValue(0);
    }

    private NbuDataServiceGrpc.NbuDataServiceBlockingStub stub() throws Exception {
        if (reader == null) reader = channel(tls.reader);
        return NbuDataServiceGrpc.newBlockingStub(reader).withDeadlineAfter(20, TimeUnit.SECONDS);
    }
    private ManagedChannel channel(TlsTestMaterial.Leaf leaf) throws Exception {
        return NettyChannelBuilder.forAddress("localhost", server.getPort()).sslContext(GrpcSslContexts.forClient()
                .trustManager(tls.caCertificate.toFile()).keyManager(leaf.certificate().toFile(), leaf.key().toFile()).build()).build();
    }
    private static GetOfficialRatesRequest rates(String date) { return GetOfficialRatesRequest.newBuilder().setDate(date).build(); }
    private static GetDirectoryRequest directory(String code) { return GetDirectoryRequest.newBuilder().setCode(code).build(); }
    private static void assertStatus(Status.Code code, org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(StatusRuntimeException.class, e -> assertThat(e.getStatus().getCode()).isEqualTo(code));
    }
}
