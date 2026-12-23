package com.agentforge.config;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class ProductionSecretsValidatorTest {

    private static final String VALID_SECRET = "prod-secret-value-that-exceeds-32-bytes-length-securely";
    private static final String VALID_DB_PASSWORD = "strong-prod-db-password-9876";

    @Test
    void passesWhenJwtSecretAndDbPasswordAreStrong() {
        JwtProperties jwt = new JwtProperties(VALID_SECRET, 3600000L, 604800000L, "agentforge");
        ProductionSecretsValidator validator = new ProductionSecretsValidator(jwt, VALID_DB_PASSWORD);
        assertDoesNotThrow(validator::validate);
    }

    @Test
    void failsWhenJwtSecretContainsChangeMe() {
        JwtProperties jwt = new JwtProperties(
                "agentforge-dev-secret-key-change-me-in-production-32bytes-min",
                3600000L,
                604800000L,
                "agentforge"
        );
        ProductionSecretsValidator validator = new ProductionSecretsValidator(jwt, VALID_DB_PASSWORD);
        assertThrows(IllegalStateException.class, validator::validate);
    }

    @Test
    void failsWhenJwtSecretIsShorterThan32Bytes() {
        JwtProperties jwt = new JwtProperties("too-short-secret", 3600000L, 604800000L, "agentforge");
        ProductionSecretsValidator validator = new ProductionSecretsValidator(jwt, VALID_DB_PASSWORD);
        assertThrows(IllegalStateException.class, validator::validate);
    }

    @Test
    void failsWhenJwtSecretIsBlank() {
        JwtProperties jwt = new JwtProperties("   ", 3600000L, 604800000L, "agentforge");
        ProductionSecretsValidator validator = new ProductionSecretsValidator(jwt, VALID_DB_PASSWORD);
        assertThrows(IllegalStateException.class, validator::validate);
    }

    @Test
    void failsWhenDbPasswordIsDefaultDevPassword() {
        JwtProperties jwt = new JwtProperties(VALID_SECRET, 3600000L, 604800000L, "agentforge");
        ProductionSecretsValidator validator = new ProductionSecretsValidator(jwt, "agentforge_dev");
        assertThrows(IllegalStateException.class, validator::validate);
    }

    @Test
    void failsWhenDbPasswordIsBlank() {
        JwtProperties jwt = new JwtProperties(VALID_SECRET, 3600000L, 604800000L, "agentforge");
        ProductionSecretsValidator validator = new ProductionSecretsValidator(jwt, "");
        assertThrows(IllegalStateException.class, validator::validate);
    }
}
