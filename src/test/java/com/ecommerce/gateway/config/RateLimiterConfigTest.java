package com.ecommerce.gateway.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.gateway.filter.ratelimit.KeyResolver;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;

import java.net.InetSocketAddress;

import static org.assertj.core.api.Assertions.assertThat;

class RateLimiterConfigTest {

    private final KeyResolver defaultKeyResolver = new RateLimiterConfig().userKeyResolver();
    private final KeyResolver trustedProxyKeyResolver = new RateLimiterConfig("10.0.0.0/8").userKeyResolver();

    @Test
    @DisplayName("X-User-Id header varsa user anahtari donmeli")
    void shouldResolveByUserIdWhenPresent() {
        MockServerHttpRequest request = MockServerHttpRequest.get("/api/v1/orders")
                .header("X-User-Id", "42")
                .header("X-Forwarded-For", "203.0.113.50")
                .build();

        String key = defaultKeyResolver.resolve(MockServerWebExchange.from(request)).block();
        assertThat(key).isEqualTo("user:42");
    }

    @Test
    @DisplayName("Guvenilen proxy yokken sahte X-Forwarded-For ve X-Real-IP yok sayilmali")
    void shouldIgnoreForwardedHeadersWhenNoTrustedProxyConfigured() {
        MockServerHttpRequest request = MockServerHttpRequest.get("/api/v1/products")
                .remoteAddress(new InetSocketAddress("198.51.100.7", 54321))
                .header("X-Forwarded-For", "203.0.113.50")
                .header("X-Real-IP", "203.0.113.99")
                .build();

        String key = defaultKeyResolver.resolve(MockServerWebExchange.from(request)).block();
        assertThat(key).isEqualTo("ip:198.51.100.7");
    }

    @Test
    @DisplayName("Istek guvenilmeyen bir IP'den geliyorsa trusted proxy tanimli olsa bile header yok sayilmali")
    void shouldIgnoreForwardedHeadersFromUntrustedRemoteAddress() {
        MockServerHttpRequest request = MockServerHttpRequest.get("/api/v1/products")
                .remoteAddress(new InetSocketAddress("198.51.100.7", 54321))
                .header("X-Forwarded-For", "203.0.113.50, 10.0.0.5")
                .header("X-Real-IP", "203.0.113.99")
                .build();

        String key = trustedProxyKeyResolver.resolve(MockServerWebExchange.from(request)).block();
        assertThat(key).isEqualTo("ip:198.51.100.7");
    }

    @Test
    @DisplayName("Guvenilen proxy arkasinda X-Forwarded-For sagdan sola taranmali, soldaki sahte IP atlanmali")
    void shouldWalkXForwardedForRightToLeftBehindTrustedProxy() {
        MockServerHttpRequest request = MockServerHttpRequest.get("/api/v1/products")
                .remoteAddress(new InetSocketAddress("10.0.0.5", 12345))
                .header("X-Forwarded-For", "203.0.113.50, 70.41.3.18, 10.0.0.5")
                .build();

        String key = trustedProxyKeyResolver.resolve(MockServerWebExchange.from(request)).block();
        assertThat(key).isEqualTo("ip:70.41.3.18");
    }

    @Test
    @DisplayName("Birden fazla X-Forwarded-For header satirinda en sagdaki guvenilmeyen IP alinmali")
    void shouldResolveRightmostUntrustedIpAcrossMultipleHeaders() {
        MockServerHttpRequest request = MockServerHttpRequest.get("/api/v1/products")
                .remoteAddress(new InetSocketAddress("10.0.0.5", 12345))
                .header("X-Forwarded-For", "198.51.100.99", "203.0.113.50, 10.0.0.5")
                .build();

        String key = trustedProxyKeyResolver.resolve(MockServerWebExchange.from(request)).block();
        assertThat(key).isEqualTo("ip:203.0.113.50");
    }

    @Test
    @DisplayName("Guvenilen proxy arkasinda X-Forwarded-For yoksa X-Real-IP kullanilmali")
    void shouldUseXRealIpBehindTrustedProxyWhenNoXForwardedFor() {
        MockServerHttpRequest request = MockServerHttpRequest.get("/api/v1/products")
                .remoteAddress(new InetSocketAddress("10.0.0.5", 12345))
                .header("X-Real-IP", "203.0.113.42")
                .build();

        String key = trustedProxyKeyResolver.resolve(MockServerWebExchange.from(request)).block();
        assertThat(key).isEqualTo("ip:203.0.113.42");
    }

    @Test
    @DisplayName("Guvenilen proxy arkasinda bozuk X-Forwarded-For degeri gelirse remoteAddress'e dusmeli")
    void shouldFallbackToRemoteAddressWhenXForwardedForIsMalformed() {
        MockServerHttpRequest request = MockServerHttpRequest.get("/api/v1/products")
                .remoteAddress(new InetSocketAddress("10.0.0.5", 12345))
                .header("X-Forwarded-For", "not-an-ip")
                .build();

        String key = trustedProxyKeyResolver.resolve(MockServerWebExchange.from(request)).block();
        assertThat(key).isEqualTo("ip:10.0.0.5");
    }

    @Test
    @DisplayName("X-Forwarded-For yoksa remoteAddress IP'sine dusmeli")
    void shouldFallbackToRemoteAddressWhenNoForwardedHeader() {
        MockServerHttpRequest request = MockServerHttpRequest.get("/api/v1/products")
                .remoteAddress(new InetSocketAddress("198.51.100.7", 54321))
                .build();

        String key = defaultKeyResolver.resolve(MockServerWebExchange.from(request)).block();
        assertThat(key).isEqualTo("ip:198.51.100.7");
    }
}