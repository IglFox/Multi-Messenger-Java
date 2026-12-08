# config

## Overview
Configures stateless JWT authentication, Spring Security filter chain, password encoding, and STOMP over WebSocket messaging with JWT validation on `CONNECT` and destination checks on `SUBSCRIBE`.

## Interface
- `[JwtService.java:JwtService]` - Generates and parses HMAC-SHA256 JWT tokens (`generateToken`, `parseValidClaims`)
- `[JwtAuthFilter.java:JwtAuthFilter]` - `OncePerRequestFilter` extracting Bearer JWTs and setting `SecurityContextHolder` principal to `Long userId`
- `[SecurityConfig.java:SecurityConfig]` - Spring `@Configuration` providing `securityFilterChain` and `BCryptPasswordEncoder` `passwordEncoder`
- `[WebSocketConfig.java:WebSocketConfig]` - `@EnableWebSocketMessageBroker` configuration registering `/ws` STOMP endpoint, `/topic` and `/queue` simple broker, `/app` application destination prefix, and STOMP `CONNECT`/`SUBSCRIBE` interceptor
- `[WebSocketPresenceListener.java:WebSocketPresenceListener]` - `@EventListener` for `SessionConnectEvent` and `SessionDisconnectEvent` forwarding STOMP session lifecycle to `SelfPresenceService`

## Invariants
- `[JwtAuthFilter.java:JwtAuthFilter]` - Must not be annotated with `@Component` so Spring Boot does not double-register it outside `SecurityFilterChain`
- `[SecurityConfig.java:SecurityConfig]` - Sessions are `SessionCreationPolicy.STATELESS`, CSRF is disabled, and `GET /, /index.html, /assets/**, /favicon.ico`, `/api/health`, `/api/auth/register`, `/api/auth/login`, `/ws/**`, `/error` are permitted without auth; all other routes require authentication
- `[WebSocketConfig.java:WebSocketConfig]` - STOMP `CONNECT` frames must include a valid `Authorization: Bearer <token>` native header or `preSend` throws `IllegalArgumentException`; principal name is `userId.toString()`. STOMP `SUBSCRIBE` frames require an authenticated user and a destination starting with `"/user/queue/"` (otherwise throws `IllegalArgumentException`)
- `[JwtService.java:JwtService]` - `app.jwt.secret` must be a valid Base64-encoded HMAC-SHA256 key; invalid/expired tokens return `null` from `parseValidClaims`

## Side Effects
- `[JwtAuthFilter.java:JwtAuthFilter.doFilterInternal]` - Mutates `SecurityContextHolder.getContext()` authentication for the current request thread
- `[WebSocketConfig.java:WebSocketConfig.configureClientInboundChannel]` - Mutates STOMP `StompHeaderAccessor` user principal on `CONNECT` and registers `/ws` WebSocket endpoint

## Verification
- Run: `mvn test`
