package com.agentforge.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;

@ConfigurationProperties(prefix = "app.cookie")
public record CookieProperties(
        boolean secure,
        boolean includeTokensInBody
) {
    @ConstructorBinding
    public CookieProperties {
    }

    public CookieProperties(boolean secure) {
        this(secure, true);
    }
}
