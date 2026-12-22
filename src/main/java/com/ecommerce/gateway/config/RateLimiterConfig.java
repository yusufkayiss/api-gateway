package com.ecommerce.gateway.config;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.gateway.filter.ratelimit.KeyResolver;
import org.springframework.cloud.gateway.filter.ratelimit.RedisRateLimiter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.http.server.reactive.ServerHttpRequest;
import reactor.core.publisher.Mono;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

@Configuration
public class RateLimiterConfig {

    private static final Pattern IPV4_PATTERN = Pattern.compile("^(\\d{1,3}\\.){3}\\d{1,3}$");
    private static final Pattern IPV6_PATTERN = Pattern.compile("^[0-9a-fA-F:.]+$");

    private final List<IpRange> trustedProxies;

    public RateLimiterConfig() {
        this("");
    }

    @Autowired
    public RateLimiterConfig(@Value("${rate-limit.trusted-proxies:}") String trustedProxiesRaw) {
        this.trustedProxies = parseTrustedProxies(trustedProxiesRaw);
    }

    @Bean
    @Primary
    public RedisRateLimiter redisRateLimiter() {
        return new RedisRateLimiter(10, 20, 1);
    }

    @Bean
    @Qualifier("authRateLimiter")
    public RedisRateLimiter authRateLimiter() {
        // Brute-force korumasi: saniyede 2 istek, maksimum 5 burst
        return new RedisRateLimiter(2, 5, 1);
    }

    @Bean
    @Primary
    public KeyResolver userKeyResolver() {
        return exchange -> {
            ServerHttpRequest request = exchange.getRequest();
            String userId = request.getHeaders().getFirst("X-User-Id");
            if (userId != null && !userId.isBlank()) {
                return Mono.just("user:" + userId.trim());
            }

            return Mono.just("ip:" + resolveClientIp(request));
        };
    }

    String resolveClientIp(ServerHttpRequest request) {
        if (request.getRemoteAddress() == null || request.getRemoteAddress().getAddress() == null) {
            return "anonymous";
        }

        InetAddress remoteAddr = request.getRemoteAddress().getAddress();
        String remoteIp = remoteAddr.getHostAddress();

        // Varsayilan (fail-closed): guvenilen proxy tanimli degilse veya dogrudan istemci baglandiysa
        // X-Forwarded-For ve X-Real-IP header'larini tamamen yok say.
        if (trustedProxies.isEmpty() || !isTrustedProxy(remoteAddr.getAddress())) {
            return remoteIp;
        }

        // Guvenilen proxy arkasindayken X-Forwarded-For degerlerini sagdan sola tara.
        List<String> xffHeaders = request.getHeaders().get("X-Forwarded-For");
        if (xffHeaders != null && !xffHeaders.isEmpty()) {
            for (int h = xffHeaders.size() - 1; h >= 0; h--) {
                String headerValue = xffHeaders.get(h);
                if (headerValue == null || headerValue.isBlank()) {
                    continue;
                }
                String[] hops = headerValue.split(",");
                for (int i = hops.length - 1; i >= 0; i--) {
                    String candidate = hops[i].trim();
                    if (candidate.isEmpty()) {
                        continue;
                    }
                    InetAddress candidateAddr = parseLiteralIp(candidate);
                    if (candidateAddr == null) {
                        return remoteIp;
                    }
                    if (!isTrustedProxy(candidateAddr.getAddress())) {
                        return candidateAddr.getHostAddress();
                    }
                }
            }
        }

        String realIp = request.getHeaders().getFirst("X-Real-IP");
        if (realIp != null && !realIp.isBlank()) {
            InetAddress realAddr = parseLiteralIp(realIp.trim());
            if (realAddr != null && !isTrustedProxy(realAddr.getAddress())) {
                return realAddr.getHostAddress();
            }
        }

        return remoteIp;
    }

    private boolean isTrustedProxy(byte[] address) {
        for (IpRange range : trustedProxies) {
            if (range.matches(address)) {
                return true;
            }
        }
        return false;
    }

    private static List<IpRange> parseTrustedProxies(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        List<IpRange> ranges = new ArrayList<>();
        for (String token : raw.split(",")) {
            String trimmed = token.trim();
            if (!trimmed.isEmpty()) {
                ranges.add(IpRange.parse(trimmed));
            }
        }
        return List.copyOf(ranges);
    }

    private static InetAddress parseLiteralIp(String value) {
        boolean isIpv4 = IPV4_PATTERN.matcher(value).matches();
        boolean isIpv6 = value.contains(":") && IPV6_PATTERN.matcher(value).matches();
        if (!isIpv4 && !isIpv6) {
            return null;
        }
        try {
            return InetAddress.getByName(value);
        } catch (UnknownHostException ex) {
            return null;
        }
    }

    private record IpRange(byte[] network, int prefixLength) {
        static IpRange parse(String entry) {
            String[] parts = entry.split("/", -1);
            if (parts.length > 2) {
                throw new IllegalArgumentException("Invalid trusted proxy entry: " + entry);
            }
            InetAddress addr = parseLiteralIp(parts[0].trim());
            if (addr == null) {
                throw new IllegalArgumentException("Invalid trusted proxy IP: " + entry);
            }
            byte[] bytes = addr.getAddress();
            int maxPrefix = bytes.length * 8;
            int prefix = maxPrefix;
            if (parts.length == 2) {
                prefix = Integer.parseInt(parts[1].trim());
                if (prefix < 0 || prefix > maxPrefix) {
                    throw new IllegalArgumentException("Invalid CIDR prefix in trusted proxy: " + entry);
                }
            }
            return new IpRange(bytes, prefix);
        }

        boolean matches(byte[] candidate) {
            if (candidate.length != network.length) {
                return false;
            }
            int fullBytes = prefixLength / 8;
            for (int i = 0; i < fullBytes; i++) {
                if (candidate[i] != network[i]) {
                    return false;
                }
            }
            int remainingBits = prefixLength % 8;
            if (remainingBits > 0) {
                int mask = (0xFF << (8 - remainingBits)) & 0xFF;
                return (candidate[fullBytes] & mask) == (network[fullBytes] & mask);
            }
            return true;
        }
    }
}