# E-Commerce API Gateway Service (`api-gateway`)

**Dil:** [English](README.md) | Türkçe

[![Java CI with Maven](https://github.com/yusufkayiss/api-gateway/actions/workflows/maven.yml/badge.svg?branch=main)](https://github.com/yusufkayiss/api-gateway/actions/workflows/maven.yml)
![Java](https://img.shields.io/badge/Java-21-orange?logo=openjdk)
![Spring Boot](https://img.shields.io/badge/Spring%20Boot-4.2.1-brightgreen?logo=springboot)
![Spring Cloud Gateway](https://img.shields.io/badge/Spring%20Cloud-Gateway-6DB33F?logo=spring)
![Redis](https://img.shields.io/badge/Redis-Rate%20Limiting-DC382D?logo=redis&logoColor=white)
![Resilience4j](https://img.shields.io/badge/Resilience4j-Circuit%20Breaker-5C2D91)
![Kubernetes](https://img.shields.io/badge/Kubernetes-Ready-326CE5?logo=kubernetes&logoColor=white)

**Spring Cloud Gateway**, **Java 21**, **Stateless JWT**, **Redis Rate Limiting** ve **Resilience4j Circuit Breaker** ile geliştirilmiş E-Ticaret API Gateway servisi.

## Genel Bakış

E-Ticaret Mikroservis mimarisinin merkezi giriş kapısı ve ters proxy (reverse proxy) servisi. Stateless JWT kimlik doğrulama, sahte header (Header Spoofing) engelleme, Reactive Redis ile kullanıcı/IP bazlı dinamik istek sınırlama (Rate Limiting) ve Resilience4j Circuit Breaker ile hata toleranslı yönlendirme sağlamak için tasarlanmıştır.

## Mikroservis Ekosistemi

| Servis | GitHub Deposu | Port | Teknoloji Yığını & Sorumluluk |
| :--- | :--- | :---: | :--- |
| **API Gateway** | [`api-gateway`](https://github.com/yusufkayiss/api-gateway) | `8080` | `Java 21`, `Spring Boot 4.2.1`, `Spring Cloud Gateway 2026.0.1`, `Redis`, `Resilience4j`<br>Tek giriş noktası, JWT doğrulama, `X-User-Id` enjeksiyonu, Rate Limiting ve Circuit Breaker. |
| **Core Domain API** | [`ecommerce-core-api`](https://github.com/yusufkayiss/ecommerce-core-api) | `8081` | `Java 21`, `Spring Boot 4.2.1`, `PostgreSQL`, `Redis`, `Elasticsearch`, `RabbitMQ`<br>Auth/RBAC, Katalog, Arama, Sepet, Transactional Outbox ve Saga Stok Orkestratörü. |
| **Notification Service** | [`notification-service`](https://github.com/yusufkayiss/notification-service) | `8082` | `Java 21`, `Spring Boot 4.2.1`, `RabbitMQ`, `Brave/Zipkin`<br>Sipariş olaylarını dinleyip bildirim loglama ve simüle e-posta akışı. |
| **Payment Service** | [`payment-service`](https://github.com/yusufkayiss/payment-service) | `8083` | `Java 21`, `Spring Boot 4.2.1`, `PostgreSQL`, `Flyway`, `RabbitMQ`<br>Idempotent ödeme işleme, Transactional Outbox ve Saga telafi (compensation) olayları. |

## Mimari ve İstek Akışı

```mermaid
graph TD
    Client["İstemci / Postman / Frontend"] -->|"HTTP İsteği"| Gateway

    subgraph Gateway["Gateway Motoru (Güvenlik, Kota ve Dayanıklılık)"]
        direction TB
        Entry["Spring Cloud Gateway :8080"] --> JwtFilter["1. JwtAuthenticationFilter<br/>(Order: -100)<br/>Sahte Header Temizle<br/>& JWT Doğrula"]

        JwtFilter -->|"Yetkili / Açık Uç"| KeyRes["2. KeyResolver<br/>(RateLimiterConfig)<br/>user:id veya ip:addr Çözümle"]
        JwtFilter -.->|"Geçersiz / Eksik Token"| Unauth["401 Unauthorized<br/>(JSON)"]

        KeyRes --> RateLim["3. RedisRateLimiter<br/>(10 rps / 20 burst)<br/>Token Bucket Kota Kontrolü"]
        RateLim <--> Redis[("Redis :6379")]
        RateLim -.->|"Kota Aşıldı"| TooMany["429 Too Many Requests"]

        RateLim -->|"İzin Verildi"| CB["4. Resilience4j CircuitBreaker<br/>3s Zaman Aşımı & Devre Kesici"]
        CB -.->|"Zaman Aşımı / Kapalı"| Fallback["FallbackController<br/>→ 503 Service Unavailable"]
    end

    CB -->|"Sağlıklı"| Router{"Rota Eşleştirici<br/>(GatewayConfig)"}

    Router -->|"/api/v1/auth/**<br/>/products/**<br/>/cart/**<br/>/orders/**"| CoreAPI["Core API Servisi :8081"]
    Router -->|"/api/v1/notifications/**"| NotifAPI["Bildirim Servisi :8082"]

    style Gateway fill:#161b22,stroke:#30363d,stroke-width:1.5px,color:#e6edf3
    style Unauth fill:#4c1d1d,stroke:#ef4444,color:#fff
    style TooMany fill:#4a3518,stroke:#f59e0b,color:#fff
    style Fallback fill:#4c1d1d,stroke:#ef4444,color:#fff
    style CoreAPI fill:#143322,stroke:#22c55e,color:#fff
    style NotifAPI fill:#143322,stroke:#22c55e,color:#fff
```

## Öne Çıkan Mimari Özellikler

- **Merkezi JWT Doğrulama ve Header Spoofing Koruması:** En yüksek öncelikli reaktif filtre (`Order = -100`), dışarıdan gönderilen sahte `X-User-Id` başlıklarını temizler, `Bearer` JWT imzasını doğrular ve iç servislere güvenli `X-User-Id` bilgisini iletir.
- **Hibrit Dağıtık Redis Rate Limiting:** Giriş yapmış kullanıcıları `user:<userId>` anahtarıyla kişiye özel sınırlandırarak ortak ağ (NAT / kurumsal Wi-Fi) çakışmalarını önler; anonim istekleri ise `ip:<ipAdresi>` üzerinden (`10 rps`, `20 burst`) korur.
- **Circuit Breaker ve Graceful Degradation:** Downstream servislerdeki gecikme (`3s` timeout) veya kesintilerde devreyi açarak sistemin kilitlenmesini önler ve istemciye standart `503 Service Unavailable` JSON yanıtı döner.
- **Programmatik Java Rotalama:** Tip güvenliği sağlayan `RouteLocatorBuilder` yapısı ve merkezi JSON hata yönetimi (`GlobalErrorWebExceptionHandler`).
- **Testcontainers Entegrasyon Testleri:** Docker üzerinde izole `redis:7-alpine` konteyneri ve WireMock kullanarak tüm güvenlik, kota ve devre kesici senaryolarını otomatik doğrular.

## Rotalama ve Güvenlik Matrisi

| Yol Deseni (Path) | HTTP Metotları | Erişim Politikası | Hedef Servis | Fallback Ucu |
| :--- | :---: | :---: | :---: | :--- |
| `/api/v1/auth/**` | `ALL` | Herkese Açık (Public) | `core-api:8081` | `/fallback/core-api` |
| `/api/v1/products/**` | `GET` | Herkese Açık (Public) | `core-api:8081` | `/fallback/core-api` |
| `/api/v1/products/**` | `POST`, `PUT`, `DELETE` | JWT Zorunlu | `core-api:8081` | `/fallback/core-api` |
| `/api/v1/cart/**` | `ALL` | JWT Zorunlu | `core-api:8081` | `/fallback/core-api` |
| `/api/v1/orders/**` | `ALL` | JWT Zorunlu | `core-api:8081` | `/fallback/core-api` |
| `/api/v1/notifications/**` | `ALL` | JWT Zorunlu | `notification-service:8082` | `/fallback/notifications` |
| `/actuator/**` | `GET` | Herkese Açık (Public) | Gateway Yerel | — |

## Rate Limit ve Dayanıklılık Test Adımları

Redis Rate Limiter ve Circuit Breaker davranışını doğrulamak için aşağıdaki PowerShell komutunu çalıştırabilirsiniz:

```powershell
$uri = "http://localhost:8080/api/v1/products/1"
1..30 | ForEach-Object {
    try {
        (Invoke-WebRequest -Uri $uri -UseBasicParsing).StatusCode
    } catch {
        $_.Exception.Response.StatusCode.Value__
    }
}
```

- **1 - 20 Arası İstekler:** `core-api:8081` kapalıysa `FallbackController` devreye girerek `503 Service Unavailable` döner (servis açıksa `200 OK`).
- **21 ve Üzeri İstekler:** `429 Too Many Requests` döner (Redis jeton kovası dolar, Gateway isteği backend'e iletmeden kapıda engeller).
- **Tokensız Korumalı Uç İsteği (`/api/v1/orders`):** Doğrudan kapıda `401 Unauthorized` döner.

## Kurulum, Test ve Dağıtım

1. **Entegrasyon Testlerini Çalıştırın (Docker Desktop gereklidir):**
   ```bash
   ./mvnw test
   ```

2. **Redis Konteynerini Başlatın:**
   ```bash
   docker run -d --name ecommerce-redis -p 6379:6379 redis:7-alpine
   ```

3. **API Gateway Servisini Çalıştırın:**
   ```bash
   ./mvnw spring-boot:run
   ```

4. **Kubernetes Üzerine Dağıtım:**
   ```bash
   kubectl apply -f k8s/configmap.yaml
   kubectl apply -f k8s/api-gateway.yaml
   ```
