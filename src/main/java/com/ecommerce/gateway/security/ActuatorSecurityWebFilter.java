package com.ecommerce.gateway.security;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
public class ActuatorSecurityWebFilter implements WebFilter {

    private final JwtUtil jwtUtil;
    private final JsonMapper objectMapper;
    private final int serverPort;
    private final int managementPort;

    public ActuatorSecurityWebFilter(JwtUtil jwtUtil, JsonMapper objectMapper) {
        this(jwtUtil, objectMapper, "8080", "-1");
    }

    @Autowired
    public ActuatorSecurityWebFilter(
            JwtUtil jwtUtil,
            JsonMapper objectMapper,
            @Value("${server.port:8080}") String serverPort,
            @Value("${management.server.port:-1}") String managementPort) {
        this.jwtUtil = jwtUtil;
        this.objectMapper = objectMapper;
        this.serverPort = parsePort(serverPort, 8080);
        this.managementPort = parsePort(managementPort, -1);
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        String path = exchange.getRequest().getURI().getPath();
        if (!path.equals("/actuator") && !path.startsWith("/actuator/")) {
            return chain.filter(exchange);
        }

        // Liveness / readiness health probe'lari acik kalir (show-details: never)
        if (path.equals("/actuator/health") || path.startsWith("/actuator/health/")) {
            return chain.filter(exchange);
        }

        // Sadece ayri ic yonetim portunda Prometheus scrape erisimine izin verilir (dis 8080 portunda 401/403 korunur)
        if (path.equals("/actuator/prometheus") && isDedicatedManagementPort(exchange)) {
            return chain.filter(exchange);
        }

        String authHeader = exchange.getRequest().getHeaders().getFirst(HttpHeaders.AUTHORIZATION);
        if (authHeader == null || !authHeader.startsWith("Bearer ")) {
            return writeError(exchange, HttpStatus.UNAUTHORIZED, "Authentication required for actuator endpoints.");
        }

        String token = authHeader.substring(7).trim();
        try {
            Claims claims = jwtUtil.validateAndExtractClaims(token);
            String role = jwtUtil.extractRole(claims);
            if (!"ADMIN".equalsIgnoreCase(role) && !"ROLE_ADMIN".equalsIgnoreCase(role)) {
                return writeError(exchange, HttpStatus.FORBIDDEN, "ADMIN role required for actuator endpoints.");
            }
            return chain.filter(exchange);
        } catch (JwtException | IllegalArgumentException ex) {
            return writeError(exchange, HttpStatus.UNAUTHORIZED, "Invalid or expired JWT token.");
        }
    }

    private boolean isDedicatedManagementPort(ServerWebExchange exchange) {
        if (managementPort <= 0 || managementPort == serverPort) {
            return false;
        }
        InetSocketAddress localAddress = exchange.getRequest().getLocalAddress();
        return localAddress != null && localAddress.getPort() == managementPort;
    }

    private static int parsePort(String value, int defaultPort) {
        if (value == null || value.isBlank()) {
            return defaultPort;
        }
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException ex) {
            return defaultPort;
        }
    }

    private Mono<Void> writeError(ServerWebExchange exchange, HttpStatus status, String message) {
        ServerHttpResponse response = exchange.getResponse();
        response.setStatusCode(status);
        response.getHeaders().setContentType(MediaType.APPLICATION_JSON);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("timestamp", Instant.now().toString());
        body.put("status", status.value());
        body.put("error", status.getReasonPhrase());
        body.put("message", message);

        byte[] bytes;
        try {
            bytes = objectMapper.writeValueAsBytes(body);
        } catch (JacksonException e) {
            bytes = ("{\"status\":" + status.value() + ",\"message\":\"" + message + "\"}")
                    .getBytes(StandardCharsets.UTF_8);
        }

        DataBuffer buffer = response.bufferFactory().wrap(bytes);
        return response.writeWith(Mono.just(buffer));
    }
}
