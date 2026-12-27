package ua.obs.nbu.infrastructure;

import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("nbu.source")
public record NbuProperties(URI origin, Duration connectTimeout, Duration responseTimeout, int maxResponseBytes, int attempts) {
    public NbuProperties {
        boolean loopback = origin != null && "http".equals(origin.getScheme()) && "127.0.0.1".equals(origin.getHost());
        if (origin == null || origin.getHost() == null || !("https".equals(origin.getScheme()) || loopback)
                || origin.getUserInfo() != null || origin.getQuery() != null || !origin.getPath().isEmpty())
            throw new IllegalArgumentException("nbu.source.origin must be an HTTPS origin without a path");
        if (connectTimeout == null || !connectTimeout.isPositive() || responseTimeout == null || !responseTimeout.isPositive()
                || maxResponseBytes < 1024 || attempts < 1 || attempts > 5) throw new IllegalArgumentException("Invalid nbu.source limits");
    }
}
