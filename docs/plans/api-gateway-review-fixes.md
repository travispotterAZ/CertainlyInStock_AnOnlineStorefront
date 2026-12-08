# API Gateway — Review Fixes Plan

**Branch:** `feature/api-gateway` (commit `cd565d0`)
**Status:** Complete. Merged to `main` in PR #5 (`2723c51`), 2026-11-09. Item 4 is handed to the auth plan; §4's routing approach was later replaced by Eureka (see §0).
**Related:** [auth-implementation-plan.md](auth-implementation-plan.md) §7 (gateway integration), [auth-gateway-wiring.md](auth-gateway-wiring.md)

## 0. Outcome

| # | Issue | Result |
|---|---|---|
| 1 | Config import port | Done. Uses `${CONFIG_SERVER_URL:http://localhost:8888}` like the other services |
| 2 | Local vs. Docker route URIs | Done as planned, then **superseded**. The Eureka commit (`ed6daae`, after PR #5) changed every route to `lb://<service-name>`, resolved through Eureka, so the localhost/Docker-hostname split in §4 no longer exists |
| 3 | Compose healthcheck and dependencies | Done. The Eureka commit later added the three Eureka peers to the gateway's dependencies, since routing now needs the registry |
| 4 | Security boundary | Not in this plan. Tracked in auth plan §7 and the wiring plan's follow-ups |
| 5 | Cart route prefix | Done. `/users/*/cart/**`, passed through without `StripPrefix` |
| 6 | Routing test | Done. `GatewayRoutingTest` uses the real route file; the Eureka commit switched it from rewriting URIs to a stub discovery registry |
| 7 | Cleanup | Done, including the optional dev-only `/actuator/gateway/routes` exposure in the docker profile |

Differences from the plan below:

- **§4:** the docker profile file repeats every route in full rather than overriding only the URIs. Spring replaces a list as a whole when it is defined in two property sources, so a URI-only override drops the routes' ids and predicates. A `RouteFilesInSyncTest` keeps the two files identical. Under Eureka both files now hold the same `lb://` routes.
- **§8:** the test reads the real route file and builds the full property set from it, for the same list-replacement reason.

The sections below are the original plan, kept for reference.

## 1. Summary

A review of `feature/api-gateway` found that the gateway builds, its context test passes, and all four routes match the real controller mappings. The routing works under Docker Compose. Three problems should be fixed before merge, plus a set of smaller cleanups:

| # | Issue | Severity | Section |
|---|---|---|---|
| 1 | Local config-server import uses port 8080, not 8888, so the gateway silently starts with no routes | Must fix | §3 |
| 2 | Route URIs are Docker-only hostnames, so the gateway can't route outside Compose | Must fix | §4 |
| 3 | Gateway has no Compose healthcheck and blocks on all four backends | Must fix | §5 |
| 4 | Gateway is not yet a security boundary | Tracked elsewhere | §6 |
| 5 | Cart route uses an inconsistent prefix (`/cart/users/{id}/cart`) | Should fix | §7 |
| 6 | Context test checks nothing about routing | Should fix | §8 |
| 7 | Formatting / stale comment / unused dependency | Cleanup | §9 |

## 2. Current routes (verified)

| Gateway path | Target | Backend mapping | Result |
|---|---|---|---|
| `/cart/**` + `StripPrefix=1` | cart-service | `/users/{userId}/cart` | OK: `/cart/users/1/cart` → `/users/1/cart` |
| `/certainlyinstock/users/**` | user-service | `/certainlyinstock/users` | OK |
| `/certainlyinstock/product-service/products/**` | product-service | same | OK |
| `/api/payments/**` | order-service | `/api/payments` | OK |

## 3. Fix the local config-server import

**Problem.** `parent/api-gateway/src/main/resources/application.properties` has

```properties
spring.config.import=optional:configserver:http://localhost:8080
```

When run locally, the config server listens on **8888** (`configserver/application.properties`). Because the import is `optional:`, startup doesn't fail. The gateway comes up with zero routes and returns 404 for everything. The test log shows this happening (`Connection refused ... http://localhost:8080/api-gateway/default`).

**Change.** Match every other service:

```properties
spring.config.import=optional:configserver:${CONFIG_SERVER_URL:http://localhost:8888}
```

Compose already overrides this with `SPRING_CONFIG_IMPORT`, so Docker behavior doesn't change.

**Files:** `parent/api-gateway/src/main/resources/application.properties`

## 4. Make route URIs work both locally and in Docker

**Problem.** `config-repo/api-gateway.properties` hard-codes `http://cart-service:8080` and similar Docker names. Those names only resolve inside the Compose network, so with §3 fixed a locally run gateway would load routes but couldn't reach any of them.

**Approach.** Keep the shared route definitions (IDs, predicates, filters) in the base file and use **localhost URIs** as the defaults. Put the Docker hostnames in a new `docker` profile file. The config server's native backend already serves `{application}-{profile}.properties`, which is the same mechanism as `cart-service-dev.properties`.

We deliberately don't reuse the existing `dev` profile: in Compose, `dev` already means "verbose logging, `ddl-auto=update`" and is active *inside* Docker, so it can't also mean "not in Docker".

**Changes.**

`config-repo/api-gateway.properties` (base, used when running locally):

```properties
# API Gateway routes. URIs default to the host ports published in
# docker-compose.yml; the "docker" profile overrides them with service names.

# Cart Service
spring.cloud.gateway.server.webflux.routes[0].id=cart-service
spring.cloud.gateway.server.webflux.routes[0].uri=http://localhost:8084
spring.cloud.gateway.server.webflux.routes[0].predicates[0]=Path=/users/*/cart,/users/*/cart/**

# User Service
spring.cloud.gateway.server.webflux.routes[1].id=user-service
spring.cloud.gateway.server.webflux.routes[1].uri=http://localhost:8082
spring.cloud.gateway.server.webflux.routes[1].predicates[0]=Path=/certainlyinstock/users,/certainlyinstock/users/**

# Product Service
spring.cloud.gateway.server.webflux.routes[2].id=product-service
spring.cloud.gateway.server.webflux.routes[2].uri=http://localhost:8083
spring.cloud.gateway.server.webflux.routes[2].predicates[0]=Path=/certainlyinstock/product-service/products,/certainlyinstock/product-service/products/**

# Order Service (serves the payments API at /api/payments)
spring.cloud.gateway.server.webflux.routes[3].id=order-service
spring.cloud.gateway.server.webflux.routes[3].uri=http://localhost:8085
spring.cloud.gateway.server.webflux.routes[3].predicates[0]=Path=/api/payments,/api/payments/**
```

(The cart predicate above already includes the §7 change. If §7 is rejected, keep `Path=/cart/**` + `StripPrefix=1`.)

New `config-repo/api-gateway-docker.properties`, which overrides only the URIs:

```properties
# Applied when api-gateway runs with the "docker" Spring profile (docker-compose).
spring.cloud.gateway.server.webflux.routes[0].uri=http://cart-service:8080
spring.cloud.gateway.server.webflux.routes[1].uri=http://user-service:8080
spring.cloud.gateway.server.webflux.routes[2].uri=http://product-service:8080
spring.cloud.gateway.server.webflux.routes[3].uri=http://order-service:8080
```

`docker-compose.yml`, under the `api-gateway` environment:

```yaml
SPRING_PROFILES_ACTIVE: docker
```

**Check during implementation.** Spring merges indexed list properties key by key across property sources, so overriding only `routes[N].uri` in the profile file keeps the base `id` and `predicates`. Confirm this with `curl http://localhost:8086/actuator/gateway/routes` (see §9 on exposing that endpoint in dev) or with the §8 test. If the merge turns out to replace whole list entries, copy the complete route blocks into the docker file instead.

**Files:** `config-repo/api-gateway.properties`, new `config-repo/api-gateway-docker.properties`, `parent/docker-compose.yml`

## 5. Compose healthcheck and dependencies

**Problem.** The `api-gateway` service has no `healthcheck`, so nothing can wait for it and `docker compose ps` can't report its health. It also uses `depends_on: service_healthy` for all four backends, so one slow or crash-looping service blocks the whole gateway from starting. The gateway only connects to a backend when a request arrives, so it only needs the config server at startup.

**Change.**

```yaml
  api-gateway:
    build: ./api-gateway
    ports:
      - "8086:8080"
    environment:
      SERVER_PORT: "8080"
      SPRING_APPLICATION_NAME: api-gateway
      SPRING_PROFILES_ACTIVE: docker
      SPRING_CONFIG_IMPORT: configserver:http://configserver:8080
    depends_on:
      configserver:
        condition: service_healthy
    healthcheck: *service-healthcheck
```

`*service-healthcheck` calls `/actuator/health` with curl. Both are already in the gateway image (the actuator starter and the `curl` install in the Dockerfile).

Also move the block so it sits **after** `order-service` with one blank line on each side. That removes the whitespace-only line and restores the blank line before `auth-service`.

If the team prefers "gateway starts last" for demos, use `condition: service_started` for the backends rather than `service_healthy`.

**Files:** `parent/docker-compose.yml`

## 6. Security boundary (tracked in the auth plan)

Right now the gateway forwards everything without authentication. That includes `DELETE /certainlyinstock/users/delete/{id}` and `PUT .../updateCredentials/{id}`. Backends are also still published on host ports 8081–8085, so clients can skip the gateway entirely.

**No change on this branch.** The auth plan already covers this: services validate JWTs themselves (§3), the gateway forwards `Authorization` unchanged (the default, §7.1), optional gateway-side validation (§7.3), and removing backend host ports once the gateway is live (§7.7). This plan's items keep those options open:

- §7 removes the prefix rewrite, which satisfies auth plan §7.4 (security matchers must match the path the service receives).
- Once `auth-service` has endpoints (registration lands on `auth_updates`), add a 5th route for it. Leave that until those endpoints are merged into `main`.

## 7. Make the cart route consistent

**Problem.** Cart is the only route that strips a prefix. Clients have to call `/cart/users/{id}/cart/...`, which repeats "cart" and differs from how every other service is exposed. It is also the one case where the gateway path differs from the service path, which auth plan §7.4 warns about.

**Change.** Pass the path through unchanged, like the other routes:

```properties
spring.cloud.gateway.server.webflux.routes[0].predicates[0]=Path=/users/*/cart,/users/*/cart/**
# (remove filters[0]=StripPrefix=1)
```

Gateway URLs become `/users/{id}/cart`, `/users/{id}/cart/items`, and so on, the same as calling cart-service directly.

**Open decision.** This changes the client-facing URL. If anything (frontend, Postman collection) already uses `/cart/...`, update it in the same PR or keep the current route.

**Files:** `config-repo/api-gateway.properties` (and the docker file, if routes are copied in full per §4)

## 8. Add a real routing test

**Problem.** `ApiGatewayApplicationTests.contextLoads` only proves that the context starts. It passes even with zero routes, which is exactly how §3 went unnoticed. It also spends time on three failed config-server connection attempts.

**Changes.**

1. Add `src/test/resources/application.properties`:

   ```properties
   spring.cloud.config.enabled=false
   spring.config.import=
   ```

   This stops `contextLoads` from trying to reach a config server.

2. Add `GatewayRoutingTest` (`@SpringBootTest(webEnvironment = RANDOM_PORT)` + `WebTestClient`):
   - Import the **real** route file so the test covers what ships:
     `@TestPropertySource(properties = "spring.config.import=file:../configserver/src/main/resources/config-repo/api-gateway.properties")`
   - Start a stub backend with the JDK's built-in `com.sun.net.httpserver.HttpServer` on a random port. It replies `200` with the request path as the body, so no new dependency is needed.
   - Use `@DynamicPropertySource` to point all four `routes[N].uri` at the stub.
   - For each route, call the gateway and assert the path the backend received:

     | Request to gateway | Backend should receive |
     |---|---|
     | `GET /users/1/cart` | `/users/1/cart` |
     | `GET /certainlyinstock/users/getAll` | `/certainlyinstock/users/getAll` |
     | `GET /certainlyinstock/product-service/products/5` | `/certainlyinstock/product-service/products/5` |
     | `GET /api/payments/order/7` | `/api/payments/order/7` |
     | `GET /nope` | gateway returns `404`, backend not called |

   - Add one test that `Authorization: Bearer x` reaches the backend unchanged. This guards auth plan §7.1.

   `reactor-test` is already declared, and `WebTestClient` comes with the WebFlux test support. If it isn't on the test classpath under Boot 4's modular starters, add `spring-boot-starter-webflux-test` (test scope).

**Trade-off.** The relative path into `configserver/` ties the test to the repo layout. That's acceptable for a monorepo, and it's the only way to test the actual route file without duplicating it.

**Files:** new `src/test/resources/application.properties`, new `src/test/java/.../GatewayRoutingTest.java`, possibly `api-gateway/pom.xml`

## 9. Cleanup

| Item | Change | File |
|---|---|---|
| Stale comment | Remove "Routes will be added after verifying the Config Server connection." (replaced by the header in §4) | `config-repo/api-gateway.properties` |
| Route ID vs. path | Comment that `order-service` serves `/api/payments` (included in §4) | `config-repo/api-gateway.properties` |
| Parent POM whitespace | Revert the re-indentation and add only `<module>api-gateway</module>`, tab-indented like the rest of the file | `parent/pom.xml` |
| Missing final newlines | Add a trailing newline | `api-gateway/Dockerfile`, `api-gateway/.../application.properties`, `config-repo/api-gateway.properties` |
| Unused dependency | Keep `reactor-test` only if §8 uses `StepVerifier`; otherwise remove it | `api-gateway/pom.xml` |
| Route inspection (optional) | In the docker profile only, set `management.endpoints.web.exposure.include=health,gateway` so routes can be checked at `/actuator/gateway/routes`. Don't enable it in a prod profile. | `config-repo/api-gateway-docker.properties` |

## 10. Implementation order

1. §9 POM whitespace revert and newlines. These are trivial, and the diff is easier to read with them out of the way.
2. §3 config import port.
3. §8 test scaffolding (test `application.properties` and `GatewayRoutingTest` with the **current** routes). Commit it passing.
4. §7 cart route change. Update the test expectation and watch it pass.
5. §4 split into base and `docker` profile.
6. §5 Compose healthcheck and dependencies.
7. §9 remaining cleanup.

Suggested commits: one per numbered step, or squash steps 1–2 together.

## 11. Verification

- [ ] `mvn -f parent/api-gateway/pom.xml test` passes. The log shows no `Fetching config from server` lines.
- [ ] **Local:** run configserver (8888) and one backend, such as product-service, with `mvn spring-boot:run`, then the gateway. `curl localhost:8086/certainlyinstock/product-service/products` returns the backend's response.
- [ ] **Docker:** `docker compose up --build` from `parent/`. `docker compose ps` shows `api-gateway` as `healthy`.
- [ ] **Docker:** each route answers through port 8086:
  - `curl localhost:8086/users/1/cart`
  - `curl localhost:8086/certainlyinstock/users/getAll`
  - `curl localhost:8086/certainlyinstock/product-service/products`
  - `curl localhost:8086/api/payments`
- [ ] **Docker:** stop one backend (`docker compose stop order-service`) and restart the gateway. It starts and stays healthy, and the other routes still work.
- [ ] `curl localhost:8080/api-gateway/docker` (config server) returns both the base and docker property sources.

## 12. Open decisions

1. **Cart URL (§7):** change to `/users/{id}/cart` pass-through, or keep `/cart/**`? Recommended: change it.
2. **Gateway start order (§5):** depend only on configserver, or also wait for backends with `service_started`? Recommended: configserver only.
3. **Profile name (§4):** `docker` is proposed. Other services may adopt the same name later to replace the env-var overrides in Compose.
