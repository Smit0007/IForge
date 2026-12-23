package com.agentforge.config;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;

@ConfigurationProperties(prefix = "app.rate-limit")
public record RateLimitProperties(
        boolean enabled,
        int requestsPerMinute,
        int burstCapacity,
        List<String> trustedProxies
) {
    @ConstructorBinding
    public RateLimitProperties {
        if (requestsPerMinute <= 0) {
            requestsPerMinute = 120;
        }
        if (burstCapacity <= 0) {
            burstCapacity = 30;
        }
        trustedProxies = trustedProxies == null
                ? List.of()
                : trustedProxies.stream()
                        .filter(p -> p != null && !p.isBlank())
                        .map(String::trim)
                        .toList();
    }

    public RateLimitProperties(boolean enabled, int requestsPerMinute, int burstCapacity) {
        this(enabled, requestsPerMinute, burstCapacity, List.of());
    }
}
