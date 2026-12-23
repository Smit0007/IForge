package com.agentforge.config;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * Fails fast on startup under the {@code prod} profile when insecure or default secrets are present.
 */
@Component
@Profile("prod")
public class ProductionSecretsValidator implements ApplicationRunner {

    private static final int MIN_JWT_SECRET_BYTES = 32;
    private static final String DEFAULT_DB_PASSWORD = "agentforge_dev";

    private final JwtProperties jwtProperties;
    private final String datasourcePassword;

    public ProductionSecretsValidator(
            JwtProperties jwtProperties,
            @Value("${spring.datasource.password:}") String datasourcePassword
    ) {
        this.jwtProperties = jwtProperties;
        this.datasourcePassword = datasourcePassword;
    }

    @Override
    public void run(ApplicationArguments args) {
        validate();
    }

    public void validate() {
        String secret = jwtProperties != null ? jwtProperties.secret() : null;
        if (!StringUtils.hasText(secret)) {
            throw new IllegalStateException("Production JWT secret (JWT_SECRET / app.jwt.secret) must be configured.");
        }
        if (secret.toLowerCase(Locale.ROOT).contains("change-me")) {
            throw new IllegalStateException("Production JWT secret must not contain the placeholder 'change-me'.");
        }
        if (secret.getBytes(StandardCharsets.UTF_8).length < MIN_JWT_SECRET_BYTES) {
            throw new IllegalStateException(
                    "Production JWT secret must be at least " + MIN_JWT_SECRET_BYTES + " bytes."
            );
        }

        if (!StringUtils.hasText(datasourcePassword)) {
            throw new IllegalStateException(
                    "Production database password (DATABASE_PASSWORD / spring.datasource.password) must be configured."
            );
        }
        if (DEFAULT_DB_PASSWORD.equals(datasourcePassword)) {
            throw new IllegalStateException(
                    "Production database password must not use the default development password."
            );
        }
    }
}
