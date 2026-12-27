package ua.obs.nbu.interfaces.grpc;

import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Exact SPIFFE URI SAN allowlist. An empty list denies the service. */
@ConfigurationProperties("nbu.grpc")
public record WorkloadAccessProperties(Set<String> readers) {
    public WorkloadAccessProperties { readers = readers == null ? Set.of() : Set.copyOf(readers); }
}
