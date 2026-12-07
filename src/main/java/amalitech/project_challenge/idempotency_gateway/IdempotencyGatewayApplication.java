package amalitech.project_challenge.idempotency_gateway;

import amalitech.project_challenge.idempotency_gateway.config.GatewayProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

@SpringBootApplication
@EnableConfigurationProperties(GatewayProperties.class)
public class IdempotencyGatewayApplication {

    public static void main(String[] args) {
        SpringApplication.run(IdempotencyGatewayApplication.class, args);
    }

}
