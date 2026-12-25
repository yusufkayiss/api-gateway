package com.ecommerce.gateway.security;

import tools.jackson.databind.json.JsonMapper;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

import java.net.InetSocketAddress;
import java.util.Base64;
import java.util.Date;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

class ActuatorSecurityWebFilterTest {

    private String base64Secret;
    private ActuatorSecurityWebFilter filter;

    @BeforeEach
    void setUp() {
        base64Secret = Base64.getEncoder().encodeToString("01234567890123456789012345678901".getBytes());
        JwtUtil jwtUtil = new JwtUtil();
        ReflectionTestUtils.setField(jwtUtil, "secret", base64Secret);
        filter = new ActuatorSecurityWebFilter(jwtUtil, new JsonMapper());
    }

    @Test
    @DisplayName("/actuator/health ve /actuator/health/readiness anonim gecebilmeli")
    void shouldAllowHealthProbesWithoutAuth() {
        AtomicBoolean called = new AtomicBoolean(false);
        WebFilterChain chain = ex -> {
            called.set(true);
            return Mono.empty();
        };

        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/actuator/health/readiness").build()
        );

        filter.filter(exchange, chain).block();
        assertThat(called.get()).isTrue();
    }

    @Test
    @DisplayName("/actuator/prometheus tokensiz istekte 401 donmeli")
    void shouldReturn401WhenNoTokenForActuatorPrometheus() {
        AtomicBoolean called = new AtomicBoolean(false);
        WebFilterChain chain = ex -> {
            called.set(true);
            return Mono.empty();
        };

        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/actuator/prometheus").build()
        );

        filter.filter(exchange, chain).block();
        assertThat(called.get()).isFalse();
        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    @DisplayName("/actuator/metrics USER rolundeki token ile 403 donmeli")
    void shouldReturn403WhenNonAdminTokenCallsActuator() {
        String userToken = buildToken("user@test.com", "USER");
        AtomicBoolean called = new AtomicBoolean(false);
        WebFilterChain chain = ex -> {
            called.set(true);
            return Mono.empty();
        };

        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/actuator/metrics")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + userToken)
                        .build()
        );

        filter.filter(exchange, chain).block();
        assertThat(called.get()).isFalse();
        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    @DisplayName("/actuator/metrics ADMIN rolundeki token ile gecebilmeli")
    void shouldAllowAdminTokenForActuatorEndpoints() {
        String adminToken = buildToken("admin@test.com", "ADMIN");
        AtomicBoolean called = new AtomicBoolean(false);
        WebFilterChain chain = ex -> {
            called.set(true);
            return Mono.empty();
        };

        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/actuator/metrics")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .build()
        );

        filter.filter(exchange, chain).block();
        assertThat(called.get()).isTrue();
    }

    @Test
    @DisplayName("/actuator/prometheus ayri yonetim portunda anonim gecebilmeli")
    void shouldAllowPrometheusOnDedicatedManagementPort() {
        JwtUtil jwtUtil = new JwtUtil();
        ReflectionTestUtils.setField(jwtUtil, "secret", base64Secret);
        ActuatorSecurityWebFilter mgmtFilter = new ActuatorSecurityWebFilter(jwtUtil, new JsonMapper(), "8080", "8084");

        AtomicBoolean called = new AtomicBoolean(false);
        WebFilterChain chain = ex -> {
            called.set(true);
            return Mono.empty();
        };

        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/actuator/prometheus")
                        .localAddress(new InetSocketAddress("127.0.0.1", 8084))
                        .build()
        );

        mgmtFilter.filter(exchange, chain).block();
        assertThat(called.get()).isTrue();
    }

    @Test
    @DisplayName("/actuator/prometheus ana portta sahte Host basligiyla bile 401 donmeli")
    void shouldRejectPrometheusOnPublicPortEvenWithSpoofedHost() {
        JwtUtil jwtUtil = new JwtUtil();
        ReflectionTestUtils.setField(jwtUtil, "secret", base64Secret);
        ActuatorSecurityWebFilter mgmtFilter = new ActuatorSecurityWebFilter(jwtUtil, new JsonMapper(), "8080", "8084");

        AtomicBoolean called = new AtomicBoolean(false);
        WebFilterChain chain = ex -> {
            called.set(true);
            return Mono.empty();
        };

        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/actuator/prometheus")
                        .header(HttpHeaders.HOST, "api-gateway:8084")
                        .localAddress(new InetSocketAddress("127.0.0.1", 8080))
                        .build()
        );

        mgmtFilter.filter(exchange, chain).block();
        assertThat(called.get()).isFalse();
        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    @DisplayName("/actuator/metrics ayri yonetim portunda tokensiz 401 donmeli")
    void shouldRejectMetricsOnDedicatedManagementPortWithoutToken() {
        JwtUtil jwtUtil = new JwtUtil();
        ReflectionTestUtils.setField(jwtUtil, "secret", base64Secret);
        ActuatorSecurityWebFilter mgmtFilter = new ActuatorSecurityWebFilter(jwtUtil, new JsonMapper(), "8080", "8084");

        AtomicBoolean called = new AtomicBoolean(false);
        WebFilterChain chain = ex -> {
            called.set(true);
            return Mono.empty();
        };

        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/actuator/metrics")
                        .localAddress(new InetSocketAddress("127.0.0.1", 8084))
                        .build()
        );

        mgmtFilter.filter(exchange, chain).block();
        assertThat(called.get()).isFalse();
        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    private String buildToken(String subject, String role) {
        return Jwts.builder()
                .subject(subject)
                .claim("role", role)
                .issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis() + 60_000))
                .signWith(Keys.hmacShaKeyFor(Decoders.BASE64.decode(base64Secret)))
                .compact();
    }
}