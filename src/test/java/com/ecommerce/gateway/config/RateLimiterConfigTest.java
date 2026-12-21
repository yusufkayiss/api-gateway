package com.ecommerce.gateway.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.gateway.filter.ratelimit.KeyResolver;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;

import java.net.InetSocketAddress;

import static org.assertj.core.api.Assertions.assertThat;

class RateLimiterConfigTest {

    private final KeyResolver keyResolver = new RateLimiterConfig().userKeyResolver();

    @Test
    @DisplayName("X-User-Id header varsa user anahtari donmeli")
    void shouldResolveByUserIdWhenPresent() {
        MockServerHttpRequest request = MockServerHttpRequest.get("/api/v1/orders")
                .header("X-User-Id", "42")
                .header("X-Forwarded-For", "203.0.113.50")
                .build();

        String key = keyResolver.resolve(MockServerWebExchange.from(request)).block();
        assertThat(key).isEqualTo("user:42");
    }

    @Test
    @DisplayName("X-Forwarded-For header varsa ilk gercek istemci IP'si kullanilmali")
    void shouldResolveFirstIpFromXForwardedForHeader() {
        MockServerHttpRequest request = MockServerHttpRequest.get("/api/v1/products")
                .remoteAddress(new InetSocketAddress("10.0.0.5", 12345))
                .header("X-Forwarded-For", "203.0.113.50, 70.41.3.18, 10.0.0.5")
                .build();

        String key = keyResolver.resolve(MockServerWebExchange.from(request)).block();
        assertThat(key).isEqualTo("ip:203.0.113.50");
    }

    @Test
    @DisplayName("X-Forwarded-For yoksa remoteAddress IP'sine dusmeli")
    void shouldFallbackToRemoteAddressWhenNoForwardedHeader() {
        MockServerHttpRequest request = MockServerHttpRequest.get("/api/v1/products")
                .remoteAddress(new InetSocketAddress("198.51.100.7", 54321))
                .build();

        String key = keyResolver.resolve(MockServerWebExchange.from(request)).block();
        assertThat(key).isEqualTo("ip:198.51.100.7");
    }
}