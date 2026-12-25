package ind.shubhamn.precisrest.config;

import java.time.Duration;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration
@ConfigurationProperties(prefix = "precis.expiry")
@Data
public class ExpiryConfig {

    private Duration minTtl = Duration.ofMinutes(1);

    private Duration maxTtl = Duration.ofDays(365);
}
