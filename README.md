# 🚪 E-Commerce API Gateway Service (`api-gateway`)

[![Java CI with Maven](https://github.com/yusufkayiss/api-gateway/actions/workflows/maven.yml/badge.svg)](https://github.com/yusufkayiss/api-gateway/actions/workflows/maven.yml)
![Java](https://img.shields.io/badge/Java-21-orange?logo=openjdk)
![Spring Boot](https://img.shields.io/badge/Spring%20Boot-3.4.2-brightgreen?logo=springboot)
![Spring Cloud Gateway](https://img.shields.io/badge/Spring%20Cloud-Gateway-6DB33F?logo=spring&logoColor=white)
![Redis](https://img.shields.io/badge/Redis-Rate%20Limiting-DC382D?logo=redis&logoColor=white)
![Resilience4j](https://img.shields.io/badge/Resilience4j-Circuit%20Breaker-blueviolet)
![Kubernetes](https://img.shields.io/badge/Kubernetes-Ready-326CE5?logo=kubernetes&logoColor=white)

High-performance, reactive, and resilient API Gateway service for the E-Commerce Microservices Architecture built with **Spring Cloud Gateway**, **Java 21**, **Stateless JWT Security**, **Redis Rate Limiting**, and **Resilience4j Circuit Breakers**.

---

## 🌐 English

### 🚀 Overview
Central Entry Point and Reverse Proxy for the E-Commerce Microservices ecosystem. Designed to handle stateless JWT edge authentication, header spoofing protection, hybrid user/IP rate limiting via Reactive Redis (Token Bucket Algorithm), and fault-tolerant routing with graceful fallbacks across distributed backend services.

### 🧩 Microservices Ecosystem

| Service | Repository | Port | Stack | Responsibility |
| :--- | :--- | :---: | :--- | :--- |
| **API Gateway** | **`api-gateway`** *(this repo)* | **`8080`** | **Java 21, Spring Boot 3.4.2, Spring Cloud Gateway, Redis, Resilience4j** | **Central entry point, JWT validation, `X-User-Id` propagation, Rate Limiting & Circuit Breaker** |
| **Core Domain API** | [`ecommerce-core-api`](https://github.com/yusufkayiss/ecommerce-core-api) | `8081` | Java 17, Spring Boot 3.2, PostgreSQL, Redis, Elasticsearch, RabbitMQ | Auth/RBAC, Catalog, Search, Cart, Transactional Outbox & Saga Inventory Orchestrator |
| **Payment Service** | [`payment-service`](https://github.com/yusufkayiss/payment-service) | `8083` | Java 21, Spring Boot 3.2, PostgreSQL, Flyway, RabbitMQ, Redis | Idempotent payment processing, Transactional Outbox & Saga compensation events |
| **Notification Service** | [`notification-service`](https://github.com/yusufkayiss/notification-service) | `8082` | Java 21, Spring Boot 4.x, RabbitMQ, Brave/Zipkin | Asynchronous consumer listening to order/payment events for customer notifications |

### 📐 Architecture & Request Flow

```mermaid
flowchart TD
    Client[Client / Postman / Frontend] -->|HTTP Request| Gateway[Spring Cloud Gateway :8080]

    subgraph GatewayEngine ["Gateway Engine (Security, Rate Limiting & Resilience)"]
        direction TB
        Gateway --> AuthFilter["1. JwtAuthenticationFilter (Order: -100)<br/>Strip Spoofed X-User-Id & Verify JWT"]
        
        AuthFilter -->|Authorized / Public| KeyRes["2. KeyResolver (RateLimiterConfig)<br/>Resolve user:id or ip:addr"]
        AuthFilter -.->|Invalid / Missing Token| Err401["401 Unauthorized (JSON)"]
        
        KeyRes --> RedisLimiter["3. RedisRateLimiter (10 rps / 20 burst)<br/>Token Bucket Check"]
        
        RedisLimiter <--> Redis[(Redis :6379)]
        RedisLimiter -.->|Limit Exceeded| Err429["429 Too Many Requests"]
        
        RedisLimiter -->|Allowed| CB["4. Resilience4j CircuitBreaker<br/>3s Timeout & Failure Threshold"]
        CB -.->|Timeout / Down| Fallback["FallbackController → 503 Service Unavailable"]
    end

    CB -->|Healthy| Routing{"Route Matcher (GatewayConfig)"}
    
    Routing -->|/api/v1/auth/**<br>/products/**<br>/orders/**| CoreAPI["Core API Service :8081"]
    Routing -->|/api/v1/notifications/**| NotifAPI["Notification Service :8082"]

    style GatewayEngine fill:#161b22,stroke:#30363d,stroke-width:1px,color:#fff
    style Err401 fill:#4a1515,stroke:#ff7b72,color:#fff
    style Err429 fill:#4a3215,stroke:#d29922,color:#fff
    style Fallback fill:#4a1515,stroke:#ff7b72,color:#fff
    style CoreAPI fill:#0d261a,stroke:#2ea043,color:#fff
    style NotifAPI fill:#0d261a,stroke:#2ea043,color:#fff
```

### ✨ Key Architectural Features
- **Edge JWT Security & Header Spoofing Protection:** Global reactive filter (`Order = -100`) strips any client-supplied `X-User-Id` header, validates the `Bearer` JWT signature/expiration, and injects the verified `X-User-Id` for downstream services before Redis tokens are consumed.
- **Hybrid Distributed Rate Limiting:** Token Bucket rate limiter (`10 rps` replenish rate, `20` burst capacity) keyed by `user:<userId>` for authenticated traffic (preventing shared NAT/corporate Wi-Fi bottlenecks) and `ip:<clientIp>` for public routes.
- **Circuit Breaker & Graceful Degradation:** Isolates downstream failures via Resilience4j with a `3s` `TimeLimiter`, `50%` failure threshold, and `10s` open-state wait duration, returning clean `503 Service Unavailable` JSON payloads instead of raw `500` errors.
- **Programmatic Java Routing:** Type-safe `RouteLocatorBuilder` configuration with standardized JSON error handling (`GlobalErrorWebExceptionHandler`).
- **Ephemeral Integration Testing:** Automated test suite spinning up real `redis:7-alpine` containers via Testcontainers and stubbing downstream microservices with WireMock.

### 🚦 Routing & Security Matrix

| Path Pattern | HTTP Methods | Access Policy | Downstream Target | Fallback Endpoint |
| :--- | :--- | :--- | :--- | :--- |
| `/api/v1/auth/**` | `ALL` | Public | `core-api` (`:8081`) | `/fallback/core-api` |
| `/api/v1/products/**` | `GET` | Public | `core-api` (`:8081`) | `/fallback/core-api` |
| `/api/v1/products/**` | `POST`, `PUT`, `DELETE` | **JWT Required** | `core-api` (`:8081`) | `/fallback/core-api` |
| `/api/v1/cart/**` | `ALL` | **JWT Required** | `core-api` (`:8081`) | `/fallback/core-api` |
| `/api/v1/orders/**` | `ALL` | **JWT Required** | `core-api` (`:8081`) | `/fallback/core-api` |
| `/api/v1/notifications/**` | `ALL` | **JWT Required** | `notification-service` (`:8082`) | `/fallback/notifications` |
| `/actuator/**` | `GET` | Public | Gateway Local | — |

### 🧪 Testing Rate Limits & Resilience

Execute the following PowerShell script against a public route to verify Token Bucket & Circuit Breaker behavior:

```powershell
1..30 | ForEach-Object { 
    try { 
        (Invoke-WebRequest -Uri "http://localhost:8080/api/v1/products/1" -UseBasicParsing).StatusCode 
    } catch { 
        $_.Exception.Response.StatusCode.Value__ 
    } 
}
```

- **1 to 20 Requests:** Returns `503 Service Unavailable` via `FallbackController` when `core-api` (`:8081`) is offline (or `200 OK` when online).
- **21+ Requests:** Returns `429 Too Many Requests` (Redis bucket depleted, rejected immediately at the gateway layer).
- **Protected Routes without JWT (`/api/v1/orders`):** Returns `401 Unauthorized` immediately at `JwtAuthenticationFilter`.

### 💻 Getting Started & Deployment

1. **Run Integration Tests (Docker Desktop required):**
   ```bash
   ./mvnw test
   ```

2. **Start Redis Container:**
   ```bash
   docker run -d --name ecommerce-redis -p 6379:6379 redis:7-alpine
   ```

3. **Run Gateway Application:**
   ```bash
   ./mvnw spring-boot:run
   ```

4. **Deploy to Kubernetes:**
   ```bash
   kubectl apply -f k8s/configmap.yaml
   kubectl apply -f k8s/api-gateway.yaml
   ```

---

## 📍 Türkçe

### 🚀 Genel Bakış
E-Ticaret Mikroservis mimarisinin merkezi giriş kapısı ve ters proxy (reverse proxy) servisi. Stateless JWT kimlik doğrulama, sahte header (Header Spoofing) engelleme, Reactive Redis ile kullanıcı/IP bazlı dinamik istek sınırlama (Rate Limiting) ve Resilience4j Circuit Breaker ile hata toleranslı yönlendirme sağlamak için tasarlanmıştır.

### 🧩 Mikroservis Ekosistemi

| Servis | GitHub Deposu | Port | Teknoloji Yığını | Sorumluluk |
| :--- | :--- | :---: | :--- | :--- |
| **API Gateway** | **`api-gateway`** *(bu repo)* | **`8080`** | **Java 21, Spring Boot 3.4.2, Spring Cloud Gateway, Redis, Resilience4j** | **Tek giriş noktası, JWT doğrulama, `X-User-Id` enjeksiyonu, Rate Limiting ve Circuit Breaker** |
| **Core Domain API** | [`ecommerce-core-api`](https://github.com/yusufkayiss/ecommerce-core-api) | `8081` | Java 17, Spring Boot 3.2, PostgreSQL, Redis, Elasticsearch, RabbitMQ | Auth/RBAC, Katalog, Arama, Sepet, Transactional Outbox ve Saga Stok Orkestratörü |
| **Payment Service** | [`payment-service`](https://github.com/yusufkayiss/payment-service) | `8083` | Java 21, Spring Boot 3.2, PostgreSQL, Flyway, RabbitMQ, Redis | Idempotent ödeme işleme, Transactional Outbox ve Saga telafi (compensation) olayları |
| **Notification Service** | [`notification-service`](https://github.com/yusufkayiss/notification-service) | `8082` | Java 21, Spring Boot 4.x, RabbitMQ, Brave/Zipkin | RabbitMQ üzerinden sipariş/ödeme olaylarını dinleyip asenkron bildirim işleme |

### 📐 Mimari ve İstek Akışı

```mermaid
flowchart TD
    Client[İstemci / Postman / Frontend] -->|HTTP İsteği| Gateway[Spring Cloud Gateway :8080]

    subgraph GatewayEngine ["Gateway Motoru (Güvenlik, Kota ve Dayanıklılık)"]
        direction TB
        Gateway --> AuthFilter["1. JwtAuthenticationFilter (Order: -100)<br/>Sahte Header Temizle & JWT Doğrula"]
        
        AuthFilter -->|Yetkili / Açık Uç| KeyRes["2. KeyResolver (RateLimiterConfig)<br/>user:id veya ip:addr Çözümle"]
        AuthFilter -.->|Geçersiz / Eksik Token| Err401["401 Unauthorized (JSON)"]
        
        KeyRes --> RedisLimiter["3. RedisRateLimiter (10 rps / 20 burst)<br/>Token Bucket Kota Kontrolü"]
        
        RedisLimiter <--> Redis[(Redis :6379)]
        RedisLimiter -.->|Kota Aşıldı| Err429["429 Too Many Requests"]
        
        RedisLimiter -->|İzin Verildi| CB["4. Resilience4j CircuitBreaker<br/>3s Zaman Aşımı & Devre Kesici"]
        CB -.->|Zaman Aşımı / Kapalı| Fallback["FallbackController → 503 Service Unavailable"]
    end

    CB -->|Sağlıklı| Routing{"Rota Eşleştirici (GatewayConfig)"}
    
    Routing -->|/api/v1/auth/**<br>/products/**<br>/orders/**| CoreAPI["Core API Servisi :8081"]
    Routing -->|/api/v1/notifications/**| NotifAPI["Bildirim Servisi :8082"]

    style GatewayEngine fill:#161b22,stroke:#30363d,stroke-width:1px,color:#fff
    style Err401 fill:#4a1515,stroke:#ff7b72,color:#fff
    style Err429 fill:#4a3215,stroke:#d29922,color:#fff
    style Fallback fill:#4a1515,stroke:#ff7b72,color:#fff
    style CoreAPI fill:#0d261a,stroke:#2ea043,color:#fff
    style NotifAPI fill:#0d261a,stroke:#2ea043,color:#fff
```

### ✨ Öne Çıkan Mimari Özellikler
- **Merkezi JWT Doğrulama ve Header Spoofing Koruması:** En yüksek öncelikli reaktif filtre (`Order = -100`), dışarıdan gönderilen sahte `X-User-Id` başlıklarını temizler, `Bearer` JWT imzasını doğrular ve iç servislere güvenli `X-User-Id` bilgisini iletir.
- **Hibrit Dağıtık Redis Rate Limiting:** Giriş yapmış kullanıcıları `user:<userId>` anahtarıyla kişiye özel sınırlandırarak ortak ağ (NAT / kurumsal Wi-Fi) çakışmalarını önler; anonim istekleri ise `ip:<ipAdresi>` üzerinden (`10 rps`, `20 burst`) korur.
- **Circuit Breaker ve Graceful Degradation:** Downstream servislerdeki gecikme (`3s` timeout) veya kesintilerde devreyi açarak sistemin kilitlenmesini önler ve istemciye standart `503 Service Unavailable` JSON yanıtı döner.
- **Programmatik Java Rotalama:** Tip güvenliği sağlayan `RouteLocatorBuilder` yapısı ve merkezi JSON hata yönetimi (`GlobalErrorWebExceptionHandler`).
- **Testcontainers Entegrasyon Testleri:** Docker üzerinde izole `redis:7-alpine` konteyneri ve WireMock kullanarak tüm güvenlik, kota ve devre kesici senaryolarını otomatik doğrular.

### 🚦 Rotalama ve Güvenlik Matrisi

| Yol Deseni (Path) | HTTP Metotları | Erişim Politikası | Hedef Servis | Fallback Ucu |
| :--- | :--- | :--- | :--- | :--- |
| `/api/v1/auth/**` | `ALL` | Herkese Açık (Public) | `core-api` (`:8081`) | `/fallback/core-api` |
| `/api/v1/products/**` | `GET` | Herkese Açık (Public) | `core-api` (`:8081`) | `/fallback/core-api` |
| `/api/v1/products/**` | `POST`, `PUT`, `DELETE` | **JWT Zorunlu** | `core-api` (`:8081`) | `/fallback/core-api` |
| `/api/v1/cart/**` | `ALL` | **JWT Zorunlu** | `core-api` (`:8081`) | `/fallback/core-api` |
| `/api/v1/orders/**` | `ALL` | **JWT Zorunlu** | `core-api` (`:8081`) | `/fallback/core-api` |
| `/api/v1/notifications/**` | `ALL` | **JWT Zorunlu** | `notification-service` (`:8082`) | `/fallback/notifications` |
| `/actuator/**` | `GET` | Herkese Açık (Public) | Gateway Yerel | — |

### 🧪 Rate Limit ve Dayanıklılık Test Adımları

Redis Rate Limiter ve Circuit Breaker davranışını doğrulamak için aşağıdaki PowerShell komutunu çalıştırabilirsiniz:

```powershell
1..30 | ForEach-Object { 
    try { 
        (Invoke-WebRequest -Uri "http://localhost:8080/api/v1/products/1" -UseBasicParsing).StatusCode 
    } catch { 
        $_.Exception.Response.StatusCode.Value__ 
    } 
}
```

- **1 - 20 Arası İstekler:** `core-api` (`:8081`) kapalıysa `FallbackController` devreye girerek `503 Service Unavailable` döner (servis açıksa `200 OK`).
- **21 ve Üzeri İstekler:** `429 Too Many Requests` döner (Redis jeton kovası dolar, Gateway isteği backend'e iletmeden kapıda engeller).
- **Tokensız Korumalı Uç İsteği (`/api/v1/orders`):** Doğrudan kapıda `401 Unauthorized` döner.

### 💻 Kurulum, Test ve Dağıtım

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
