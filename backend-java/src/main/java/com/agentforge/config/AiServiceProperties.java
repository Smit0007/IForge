package com.agentforge.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;

@ConfigurationProperties(prefix = "app.ai-service")
public record AiServiceProperties(
        String baseUrl,
        boolean streamEnabled,
        long heartbeatIntervalMs,
        long emitterTimeoutMs,
        String internalApiKey,
        boolean allowSimulatedFallback
) {
    @ConstructorBinding
    public AiServiceProperties {
    }

    public AiServiceProperties(String baseUrl, boolean streamEnabled, long heartbeatIntervalMs, long emitterTimeoutMs) {
        this(baseUrl, streamEnabled, heartbeatIntervalMs, emitterTimeoutMs, "", true);
    }

    public AiServiceProperties(
            String baseUrl,
            boolean streamEnabled,
            long heartbeatIntervalMs,
            long emitterTimeoutMs,
            String internalApiKey
    ) {
        this(baseUrl, streamEnabled, heartbeatIntervalMs, emitterTimeoutMs, internalApiKey, true);
    }
}
