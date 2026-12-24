package com.ecommerce.gateway;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import com.github.tomakehurst.wiremock.WireMockServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.util.ArrayList;
import java.util.List;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

@AutoConfigureWebTestClient
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
class SecurityHardeningTest {

    @Container
    static GenericContainer<?> redis = new GenericContainer<>(DockerImageName.parse("redis:7-alpine"))
            .withExposedPorts(6379);

    private static final WireMockServer wireMock = new WireMockServer(wireMockConfig().dynamicPort());

    @DynamicPropertySource
    static void redisProps(DynamicPropertyRegistry registry) {
        if (!wireMock.isRunning()) {
            wireMock.start();
        }
        registry.add("services.core-api.uri", wireMock::baseUrl);
        registry.add("services.notification.uri", wireMock::baseUrl);
        registry.add("spring.data.redis.host", redis::getHost);
        registry.add("spring.data.redis.port", () -> redis.getMappedPort(6379));
    }

    @BeforeEach
    void resetWireMock() {
        wireMock.resetAll();
    }

    @AfterAll
    static void stopWireMock() {
        if (wireMock.isRunning()) {
            wireMock.stop();
        }
    }

    @Autowired
    private WebTestClient webTestClient;

    @Test
    void shouldAttachEnterpriseSecurityHeadersToResponses() {
        wireMock.stubFor(get(urlEqualTo("/api/v1/products"))
                .willReturn(aResponse().withStatus(200).withBody("[]")));

        webTestClient.get()
                .uri("/api/v1/products")
                .exchange()
                .expectStatus().isOk()
                .expectHeader().valueEquals("X-Content-Type-Options", "nosniff")
                .expectHeader().valueEquals("X-Frame-Options", "DENY")
                .expectHeader().valueEquals("Referrer-Policy", "strict-origin-when-cross-origin")
                .expectHeader().exists("Content-Security-Policy")
                .expectHeader().exists("Strict-Transport-Security");
    }

    @Test
    void shouldApplyStrictRateLimitOnAuthEndpoints() {
        wireMock.stubFor(post(urlEqualTo("/api/v1/auth/login"))
                .willReturn(aResponse().withStatus(401).withBody("{\"error\":\"Bad credentials\"}")));

        List<HttpStatusCode> statuses = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            webTestClient.post()
                    .uri("/api/v1/auth/login")
                    .header("X-Forwarded-For", "198.51.100." + (i + 1))
                    .header("X-Real-IP", "203.0.113." + (i + 1))
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue("{\"email\":\"attacker@test.com\",\"password\":\"123\"}")
                    .exchange()
                    .expectBody()
                    .consumeWith(res -> statuses.add(res.getStatus()));
        }

        assertThat(statuses).contains(HttpStatus.UNAUTHORIZED);
        assertThat(statuses).contains(HttpStatus.TOO_MANY_REQUESTS);
    }
}