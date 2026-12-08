# Authentication, Registration & Password Reset — Implementation Plan

**Branch:** `auth_updates`
**Owner:** Travis Potter (auth) · Gateway merged to `main` (PR #5) and wired in per [auth-gateway-wiring.md](auth-gateway-wiring.md)
**Status:** Phases 1–7 implemented — 2026-11-09 (see §11 for what differs from this plan)

## 1. Goal and scope

Add authentication, user registration, and password reset to CertainlyInStock using **Keycloak**, following the pattern from course Chapter 9 (Spring Microservices in Action, Ch. 9 — Keycloak + Spring Security), adapted to our stack.

In scope:

- Keycloak as the identity provider (login, token issuing, password storage, reset emails)
- Every service validates JWT bearer tokens (resource servers)
- Role-based authorization using our existing `Role` enum (`ADMIN`, `CUSTOMER`)
- Registration endpoint in `auth-service` that creates the Keycloak user and the `user-service` profile
- Password reset via Keycloak's email flow
- Bearer token propagation on service-to-service calls
- Hand-off notes for the gateway

Out of scope (see §9): correlation-ID tracking and distributed tracing — described as an extension.

## 2. Course pattern vs. our stack

Chapter 9 used Spring Boot 2.x with the Keycloak Spring adapter. We are on **Spring Boot 4.1.1 / Java 21 / Spring Cloud 2025.1.3**, where that adapter no longer exists. The *concepts* carry over directly; the *classes* change.

| Chapter 9 | CertainlyInStock |
|---|---|
| Keycloak 16 container + `realm-export.json` import | Keycloak 26.x container + `realm-export.json` import |
| `spmia-realm`, client `ds-ostock` | `certainlyinstock` realm, client `certainlyinstock-api` |
| Roles `ds-ostock-admin`, `ds-ostock-user` | Realm roles `ADMIN`, `CUSTOMER` (match `Role` enum) |
| `keycloak-spring-boot-starter` | `spring-boot-starter-oauth2-resource-server` |
| `KeycloakWebSecurityConfigurerAdapter` | `SecurityFilterChain` bean |
| `keycloak.bearer-only=true` | Resource server (stateless, bearer-only by nature) |
| `SimpleAuthorityMapper` | Custom `JwtAuthenticationConverter` reading `realm_access.roles` |
| `@EnableGlobalMethodSecurity(jsr250Enabled=true)` + `@RolesAllowed` | `@EnableMethodSecurity` + `@PreAuthorize("hasRole('ADMIN')")` |
| `KeycloakRestTemplate` (token propagation) | `RestClient` + bearer-token `ClientHttpRequestInterceptor` |
| `keycloak.*` properties in config server | `spring.security.oauth2.resourceserver.jwt.*` in config server |
| Postman collection fetching tokens | Same |

## 3. Architecture

```mermaid
flowchart LR
    Client[Browser / Postman]
    GW[API gateway<br/>port 8086]
    EU[Eureka<br/>3 peers]
    KC[Keycloak<br/>certainlyinstock realm]
    MP[Mailpit<br/>dev SMTP]
    AUTH[auth-service]
    USER[user-service]
    OTHER[product / cart / order]

    Client -- login, forgot password --> KC
    Client -- Bearer JWT --> GW
    GW -- Bearer JWT --> AUTH
    GW -- Bearer JWT --> USER
    GW -- Bearer JWT --> OTHER
    GW -. finds lb:// services .-> EU
    AUTH -- admin API, client credentials --> KC
    AUTH -- service token --> USER
    KC -- reset emails --> MP
    USER & OTHER & AUTH -. fetch signing keys .-> KC
```

Key points:

- **Keycloak owns credentials.** No service stores or hashes passwords.
- **Every service validates the JWT itself** (signature, expiry, issuer). The gateway forwards the token and may optionally validate it too, but services never trust a request just because it came through the gateway. This is the same as Chapter 9.
- **Source of truth:** Keycloak owns identity and roles; `user-service` owns the profile (name, email, etc.), linked by the Keycloak user ID (`sub` claim).

## 4. Implementation phases

Each phase is independently testable. Recommended order: 1 → 2 → 3 → 4 → 5 → 6.

### Phase 1 — Infrastructure: Keycloak + Mailpit

**Files:** `parent/docker-compose.yml`, new `parent/keycloak/realm-export.json`

1. Add a `keycloak` service:
   - Image `quay.io/keycloak/keycloak:<pinned 26.x tag>`, command `start-dev --import-realm`
   - Mount `./keycloak/realm-export.json` to `/opt/keycloak/data/import/`
   - Admin bootstrap via `KC_BOOTSTRAP_ADMIN_USERNAME` / `KC_BOOTSTRAP_ADMIN_PASSWORD`
   - Host port **8180** → container 8080 (host 8080 is already taken by `configserver`)
   - `KC_HOSTNAME=http://localhost:8180` so every token has the same `iss` claim, regardless of whether it was requested from the host or from inside Docker
   - Healthcheck (`KC_HEALTH_ENABLED=true`) so services can `depends_on` it
2. Add a `mailpit` service (`axllent/mailpit`): SMTP on 1025, web UI on host **8025**.
3. Create the realm export, `certainlyinstock`, containing:
   - Realm roles `ADMIN`, `CUSTOMER`; `CUSTOMER` is in the default roles so self-registered users get it
   - **User registration** enabled, **Forgot password** enabled, **Login with email** enabled, duplicate emails disallowed
   - SMTP settings pointing at `mailpit:1025`
   - Client `certainlyinstock-web` — public client, standard flow + PKCE, for the eventual frontend
   - Client `certainlyinstock-api` — Direct Access Grants enabled **for dev/Postman only** (same as Ch. 9's Postman flow)
   - Client `auth-service` — confidential, service accounts enabled, granted `realm-management` → `manage-users`, `view-users`. Dev-only secret in the export; real secrets come from env vars
   - Test users: one `ADMIN`, one `CUSTOMER`

**Done when:** `docker compose up` starts Keycloak and Mailpit; a Postman request to the token endpoint returns a JWT containing `realm_access.roles`.

### Phase 2 — Shared configuration in config server

**Files:** `parent/configserver/src/main/resources/config-repo/application.properties` (shared by all services)

```properties
# Expected "iss" claim in every token (the public Keycloak URL)
spring.security.oauth2.resourceserver.jwt.issuer-uri=${KEYCLOAK_ISSUER_URI:http://localhost:8180/realms/certainlyinstock}
# Where to fetch signing keys (internal Docker hostname)
spring.security.oauth2.resourceserver.jwt.jwk-set-uri=${KEYCLOAK_JWK_SET_URI:http://localhost:8180/realms/certainlyinstock/protocol/openid-connect/certs}
```

In `docker-compose.yml`, set `KEYCLOAK_JWK_SET_URI=http://keycloak:8080/realms/certainlyinstock/protocol/openid-connect/certs` in the shared `service-environment` block.

**Why both properties:** the token's issuer is the *public* URL (`localhost:8180`), but containers must reach Keycloak at `keycloak:8080`. Setting `jwk-set-uri` lets services fetch keys over the internal network while still checking the issuer claim. This is the most common Keycloak-in-Docker mistake, so we handle it up front.

`auth-service`-only config (`config-repo/auth-service.properties`): Keycloak base URL, realm name, client ID. The client secret comes from an env var, optionally stored encrypted with `{cipher}` as in the config server chapter.

**Done when:** each service starts with these properties resolved from the config server.

### Phase 3 — Resource-server security in every service

**Files per service:** `pom.xml`, `config/SecurityConfig.java`, `config/KeycloakRoleConverter.java`

1. Add dependencies: `spring-boot-starter-security`, `spring-boot-starter-oauth2-resource-server`; test: `spring-security-test`.
2. `SecurityConfig` — the Boot 4 equivalent of the Chapter 9 class:
   - `@EnableWebSecurity`, `@EnableMethodSecurity`
   - `SecurityFilterChain`:
     - `permitAll` for `/actuator/health/**` and each service's public endpoints (see §5)
     - `anyRequest().authenticated()`
     - `csrf` disabled, session policy `STATELESS`
     - `oauth2ResourceServer(jwt -> jwt.jwtAuthenticationConverter(...))`
3. `KeycloakRoleConverter` reads `realm_access.roles` from the JWT and maps `ADMIN` to `ROLE_ADMIN`. This replaces Chapter 9's `SimpleAuthorityMapper`.
4. Add method-level rules with `@PreAuthorize`. In `user-service`, for example:
   - `getAll`, `delete` → `ADMIN`
   - `credential/{id}`, `updateCredentials/{id}` → `ADMIN` or the owner (compare the JWT `sub` to the profile's `keycloakId`)
   - `create` → called only by `auth-service`, using its service-account role

**Rollout order:** `auth-service` → `user-service` → `product-service` → `cart-service` → `order-service`.

**Shared code decision:** each service gets its own copy of `SecurityConfig` and `KeycloakRoleConverter`, as the course duplicates `UserContext*` classes per service. A shared Maven module would avoid duplication but complicates the per-service Docker builds (`build: ./<service>` contexts can't see a sibling module). We can revisit this later.

**Testing:** MockMvc tests use `spring-security-test`'s `jwt()` post-processor with roles. Context-load tests mock `JwtDecoder` so they don't need a running Keycloak. Existing H2 test setups stay as they are.

**Done when:** an unauthenticated request returns 401, a wrong role returns 403, and a valid token returns 200, for each secured service.

### Phase 4 — Registration (`auth-service`)

**Files:** `controller/AuthController.java`, `service/RegistrationService.java`, `client/KeycloakAdminClient.java`, `client/UserServiceClient.java`, `dto/RegisterRequest.java`, exception handler. Add `spring-boot-starter-validation` and `spring-boot-starter-oauth2-client`.

Endpoint: `POST /auth/register` (public)

```json
{ "email": "...", "password": "...", "firstName": "...", "lastName": "..." }
```

```mermaid
sequenceDiagram
    participant C as Client
    participant A as auth-service
    participant K as Keycloak
    participant U as user-service
    C->>A: POST /auth/register
    A->>K: client_credentials token (auth-service client)
    A->>K: POST /admin/realms/certainlyinstock/users (with password)
    K-->>A: 201 + Location (Keycloak user id)
    A->>U: POST /certainlyinstock/users/create (service token, keycloakId)
    alt user-service fails
        A->>K: DELETE user (compensation)
        A-->>C: 5xx
    else
        A-->>C: 201 Created
    end
```

Details:

- Validate input with Bean Validation: email format, password length. Keycloak's realm password policy is the final check.
- Keycloak returns 409 for a duplicate email, which we map to 409. This reuses the `EmailAlreadyExistsException` style from `user-service`.
- **Compensation:** if creating the profile fails, delete the Keycloak user so the two systems don't drift apart.
- Self-registration always assigns `CUSTOMER`. Only an admin can grant `ADMIN`, and that's done in Keycloak.
- Registration has **no end-user token**, because the user doesn't exist yet. Both outbound calls use the `auth-service` service account (client credentials), managed by Spring's `OAuth2AuthorizedClientManager`. This call is the exception to token propagation (§6).
- Keycloak's hosted registration page also works if the frontend links to it. In that case the `user-service` profile is created on the user's first authenticated request (lazy provisioning). Decide in §10.

**`user-service` changes:** add a `keycloakId` column to `User` (unique, not null). Treat `role` as a mirror of the Keycloak role, or drop it (§10).

**Done when:** registering creates a Keycloak user and a `user-service` row with the same `keycloakId`, and the new user can log in.

### Phase 5 — Login

Clients get tokens from Keycloak directly. `auth-service` does not handle passwords at login.

- **Postman / dev:** Resource Owner Password grant against the `certainlyinstock-api` client, as in the Chapter 9 Postman collection.
- **Frontend (when it exists):** Authorization Code + PKCE against `certainlyinstock-web`. The password grant is deprecated in OAuth 2.1 and should not be used by a real UI.
- **Optional:** `GET /auth/me` in `auth-service` returns the current user's claims. It is handy for testing and for the frontend.
- **Logout and refresh:** Keycloak's standard endpoints handle these. Token lifetimes are set in the realm, for example 5-minute access tokens and 30-minute refresh tokens.

**Done when:** the Postman "get token" request works and its token is accepted by every service.

### Phase 6 — Password reset

There are two entry points, and both use Keycloak's email flow, delivered to Mailpit in dev:

1. **Hosted:** the "Forgot password?" link on the Keycloak login page. This needs no code beyond the Phase 1 realm settings.
2. **API:** `POST /auth/password-reset` (public) with `{ "email": "..." }`:
   - `auth-service` finds the user by email through the admin API, then calls `PUT /admin/realms/certainlyinstock/users/{id}/execute-actions-email` with `["UPDATE_PASSWORD"]` and a link lifespan.
   - It **always returns `202 Accepted`**, whether or not the email exists, so the endpoint can't be used to discover which accounts exist.
   - Add basic rate-limiting or logging for abuse. This could later move to the gateway.

The reset-link lifespan and the password policy are set in the realm, not in our code.

**Done when:** requesting a reset produces an email in the Mailpit UI (`http://localhost:8025`), the link sets a new password, and the old password stops working.

### Phase 7 — Testing and docs

- Postman collection under `docs/postman/`:
  - get admin and customer tokens
  - register
  - password reset
  - one secured call per service, with the expected 401, 403 and 200 cases
- README section: ports, test users, how to get a token, how to view emails in Mailpit.

## 5. Public vs. secured endpoints

| Service | Public (no token) | Secured |
|---|---|---|
| auth-service | `POST /auth/register`, `POST /auth/password-reset`, `/actuator/health` | `GET /auth/me` |
| user-service | `/actuator/health` | everything else |
| product-service | `GET` product listing/detail *(proposed — storefront browsing)*, health | create/update/delete → `ADMIN` |
| cart-service | health | all (owner) |
| order-service | health | all (owner; `ADMIN` can view all) |

## 6. Token propagation (service-to-service)

When one service calls another on behalf of a user, the user's token must be forwarded. Otherwise the downstream service returns 401, or worse, the call runs with the wrong identity.

Chapter 9 did this with `KeycloakRestTemplate`. The Boot 4 equivalent is a small interceptor, similar in shape to Chapter 9's `UserContextInterceptor`:

```java
public class BearerTokenPropagationInterceptor implements ClientHttpRequestInterceptor {
    @Override
    public ClientHttpResponse intercept(HttpRequest request, byte[] body,
                                        ClientHttpRequestExecution execution) throws IOException {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth instanceof JwtAuthenticationToken jwtAuth) {
            request.getHeaders().setBearerAuth(jwtAuth.getToken().getTokenValue());
        }
        return execution.execute(request, body);
    }
}
```

Register it on a `RestClient` bean built from the auto-configured `RestClient.Builder`. Using the builder matters for tracing (§9).

| Call type | Token used | Implemented in |
|---|---|---|
| Client → gateway → service | User's token, forwarded by the gateway (no code needed) | api-gateway (all routes) |
| Service → service, on behalf of a user | User's token, via the interceptor | order-service → cart-service: `GET /api/payments/checkout-preview/{userId}` |
| Service → service with no user (registration, background jobs) | Service-account token (client credentials) | auth-service → user-service: profile creation on `/auth/register` |

**The user-token example (order-service → cart-service).** `GET /api/payments/checkout-preview/{userId}` reads the user's cart from cart-service and returns a summary (`userId`, `itemCount`, `items`). cart-service requires a CUSTOMER or ADMIN token, so the call only succeeds because order-service forwards the caller's token:

- `BearerTokenPropagationInterceptor` (order-service `config/`) is the interceptor above. It also logs `Propagating bearer token of user '<name>' to GET .../users/{id}/cart`.
- `CartClientConfig` builds the `RestClient` from a `@LoadBalanced` builder, so `http://cart-service` is resolved through Eureka. That builder is declared `@Bean(defaultCandidate = false)` and injected with `@LoadBalanced`: as a normal bean, the Eureka client also picked it up and tried to resolve the Eureka servers' own hostnames as service names.
- `CheckoutController` passes a cart-service error status (for example 401/403) back to the caller, and returns 502 if cart-service cannot be reached.
- `TokenPropagationTests` uses a stub cart-service that records the `Authorization` header and refuses requests without one: the customer's and admin's exact tokens arrive, a request without a token is rejected before cart-service is called, and cart-service's refusal is passed back.
- Verified in Docker through the gateway: with the customer's token the preview returns 200 and the cart, without a token 401; calling cart-service directly without a token returns 401. Postman folder 6 has both requests.

Caveats:

- `SecurityContextHolder` is thread-local. Calls made on `@Async` or other threads need the context copied, for example with `DelegatingSecurityContextExecutor`.
- Other services get the interceptor when they gain their first user-driven outbound call.
- The preview does not check that the cart belongs to the caller (the general owner-check gap in §11); cart-service applies the same role rule either way.

## 7. Gateway integration (coordination with gateway developer)

This design works the same with or without the gateway. The gateway is now wired in; see [auth-gateway-wiring.md](auth-gateway-wiring.md) for how. Status of each item:

1. **Forward the `Authorization` header unchanged.** Spring Cloud Gateway does this by default. Don't strip it. *Done: covered by `GatewayRoutingTest`.*
2. **Allow the public routes** (§5) through without a token. *Done: the gateway does not check tokens, so `/auth/register`, `/auth/password-reset` and product `GET`s pass through.*
3. **Optional:** make the gateway a resource server too, using the same `issuer-uri` and `jwk-set-uri` from the config server, so it rejects bad tokens early. Services still validate. *Not done (optional follow-up).*
4. **Don't let path rewriting break security rules.** If the gateway strips a prefix, our `SecurityFilterChain` matchers must match the path the *service* receives. *Done: no route rewrites its path; cart's `StripPrefix` was removed.*
5. **CORS** for the frontend is configured at the gateway. *Not done: needed before a browser frontend calls the gateway.*
6. **Correlation ID:** the gateway is the natural place to generate it (§9). *Not done.*
7. Once the gateway is live, consider dropping service host ports in `docker-compose.yml` so all traffic goes through it. Services still validate tokens either way. *Not done: ports 8081–8085 are still published.*

## 8. Risks and gotchas

| Risk | Mitigation |
|---|---|
| Issuer mismatch (`localhost` vs `keycloak` hostname) causes every request to fail with 401 | `KC_HOSTNAME` pinned, plus separate `jwk-set-uri` (Phase 2) |
| Keycloak and `user-service` drift apart (orphaned users) | Compensating delete in registration; `keycloakId` unique constraint |
| Port 8080 conflict with `configserver` | Keycloak on host port 8180 |
| Services start before Keycloak is ready | JWKs are fetched lazily on the first request; add a Keycloak healthcheck and `depends_on` anyway |
| Dev secrets committed in the realm export | Clearly marked dev-only; override with env vars or `{cipher}` values |
| Account enumeration via the reset endpoint | Always return 202 |
| Course examples use removed APIs | Translation table in §2 |

## 9. Extension: tracking requests across services

Once auth is in place, the next step is tracing a single request as it moves across services. There are two levels. Level 1 is course material (Chapters 7–9). Level 2 is ahead of where we are in the course (Chapter 11 territory), modernized for Boot 4.

### Level 1 — Correlation IDs (course pattern)

This mirrors the Chapter 9 code: the gateway's `TrackingFilter` plus `UserContext`, `UserContextFilter`, `UserContextHolder` and `UserContextInterceptor` in each service.

1. **Gateway** (`TrackingFilter`): if the request has no `tmx-correlation-id` header, generate a UUID and add it. Also copy it onto the response so clients can report it.
2. **Each service** (`UserContextFilter`, a servlet filter): read `tmx-correlation-id` into `UserContextHolder`. If the header is missing because the service was called directly without the gateway, generate one.
   - Also put it in the SLF4J **MDC** so every log line includes it.
   - Unlike the course, take the **user ID from the validated JWT** (`sub`, `preferred_username`) rather than from a raw header. Chapter 9's gateway only decoded the JWT without verifying it, and the service filter is a safer place for this.
3. **Outbound calls** (`UserContextInterceptor`): add the correlation ID header next to the bearer token. This can be the same interceptor as §6 or a second one on the same `RestClient`.
4. **Logging pattern:** `%X{correlationId} %X{userId}` in `logging.pattern.level`, set once in the config server's shared `application.properties`.

Result: grepping logs for one correlation ID shows every service a request touched, and which user made it.

### Level 2 — Distributed tracing (Micrometer Tracing + Zipkin)

The course uses Spring Cloud Sleuth + Zipkin (Ch. 11). Sleuth is not available for Boot 3+, so the replacement is **Micrometer Tracing**:

1. Add `spring-boot-starter-actuator` (already present), `micrometer-tracing-bridge-brave` (or the OpenTelemetry bridge), and `zipkin-reporter-brave`.
2. Add a `zipkin` container (`openzipkin/zipkin`, UI on 9411) to `docker-compose.yml`.
3. Shared config: `management.tracing.sampling.probability=1.0` for dev, and the Zipkin endpoint.
4. Trace context (W3C `traceparent`) is propagated **automatically** by any `RestClient` built from the auto-configured `RestClient.Builder`, and by Spring Cloud Gateway. That's why §6 says to use the builder.
5. Trace and span IDs appear in logs automatically. The Level 1 correlation ID can then be retired, or kept as a user-facing "support ID".
6. Optional: tag spans with the user ID from the JWT.

Result: a timeline in the Zipkin UI per request, showing which services were called, how long each took, and where it failed. Auth failures (401/403) show up as error spans.

### What auth needs to do now so tracking is easy later

- Build every outbound HTTP client from the injected `RestClient.Builder`, never `RestClient.create()`.
- Put interceptors on that builder, so propagation of the token, correlation ID and trace headers all happens in one place.
- Keep the user identity in the `SecurityContext`, so the MDC and spans can read it from there.

## 10. Open decisions

1. **Registration entry point:** our `POST /auth/register` API only, or also Keycloak's hosted registration page with lazy profile creation? *Recommendation: the API first; add the hosted page with the frontend.*
2. **`role` column in `user-service`:** keep it as a mirror of the Keycloak roles, or remove it and rely on the JWT? *Recommendation: remove it, so there is a single source of truth.*
3. **Public product browsing:** should `GET` product endpoints be public? *Recommendation: yes, for a storefront.*
4. **Does `auth-service` need `auth_db`?** With Keycloak owning credentials, `auth-service` may not need a database. *Recommendation: leave it unused for now (the datasource autoconfig exclusion already exists) and revisit if we add audit logging.*
5. **Keycloak's own database:** dev mode uses an embedded H2 that resets with the container, which is fine since the realm is re-imported. A persistent setup would point Keycloak at the existing Postgres (`keycloak_db`).

## 11. Implementation notes (where the result differs from the plan)

- **Postman collection** lives in the existing root `postman/` folder (`CertainlyInStock-Auth.postman_collection.json`), not `docs/postman/`. It passes end to end with Newman: 27 requests, 40 assertions, against a stack started on a fresh database.
- **`SERVICE` realm role** was added and given to the `auth-service` service account; `user-service` `create` allows `ADMIN` or `SERVICE`.
- **Service-account token** is fetched and cached by a small hand-written method in `KeycloakAdminClient` instead of `spring-boot-starter-oauth2-client`. `spring-boot-starter-restclient` was added so `RestClient.Builder` is auto-configured (needed later for tracing, §9).
- **Placeholders in `config-repo`** are escaped (`\${...}`) because Config Server otherwise resolves them with its own environment and the per-container values are ignored.
- **Password reset** runs asynchronously and swallows all errors, so neither response time nor a 502 reveals whether an account exists. A 60-second per-address cooldown limits email flooding. Reset links last 30 minutes.
- **Registration** lower-cases the email before writing it to both systems.
- **`keycloakId`** in `user-service` is nullable (existing rows), unique. Prod (`ddl-auto=validate`) needs the column added manually.
- **Login hardening** (not in the plan): password policy of at least 8 characters and Keycloak brute-force protection. Failed logins less than 1 s apart lock the account for 60 s.
- **Rebased onto the gateway and Eureka** (2026-11-09). The branch now sits on `main` after PR #5 (API gateway) and `ed6daae` (Eureka). Conflicts were all "both sides added something": Eureka and Keycloak settings in the shared `config-repo/application.properties`, the Eureka peers next to Keycloak and Mailpit in `docker-compose.yml`, and test properties where each side set one value (`contextLoads` tests now set both `eureka.client.enabled=false` and the placeholder `jwk-set-uri`). auth-service registers in Eureka as `auth-service`, and the gateway routes `/auth/**` to `lb://auth-service`.
- **Still open:** owner checks for carts, payments and user profiles (now possible via `keycloakId`); open decisions 1–5 in §10; the `certainlyinstock-web` PKCE flow is configured but untested without a frontend.
