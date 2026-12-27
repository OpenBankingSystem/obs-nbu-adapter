package ua.obs.nbu;

import java.time.Clock;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.context.annotation.Bean;
import ua.obs.tls.HybridTls;

/** The only OBS process that talks to bank.gov.ua, which offers TLS 1.2 at most. gRPC keeps the hybrid TLS 1.3 policy. */
@SpringBootApplication
@ConfigurationPropertiesScan
public class NbuAdapterApplication {
    public static void main(String[] args) {
        HybridTls.requireExceptOutboundTls12();
        SpringApplication.run(NbuAdapterApplication.class, args);
    }

    @Bean Clock clock() { return Clock.systemUTC(); }
}
