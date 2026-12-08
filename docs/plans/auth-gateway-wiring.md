# Wiring auth-service into the API Gateway — Plan

**Branches:** `feature/api-gateway` (merged to `main` first) → `auth_updates` (rebased onto `main`)
**Status:** Implemented and verified locally, 2026-11-09. **Not yet committed or pushed:** the final Eureka adjustments, docs and Postman changes are in the working tree, and the rebased `auth_updates` still needs a force-push (see §0).
**Related:** [auth-implementation-plan.md](auth-implementation-plan.md) §7 (gateway integration), [api-gateway-review-fixes.md](api-gateway-review-fixes.md)

## 0. Outcome

| Step | Result |
|---|---|
| 0. Merge gateway to `main` | Done: PR #5 (`2723c51`) |
| 1. Rebase `auth_updates` | Done locally, **twice**: once onto PR #5, then again onto `ed6daae` (Highly Available Eureka), which landed on `main` meanwhile. The second rebase had 8 conflicts, all "both sides added something", resolved by keeping both (details in the auth plan §11). A backup branch `backup/auth_updates-before-eureka-rebase` points at the pre-Eureka tip. **Not pushed**: needs `git push --force-with-lease origin auth_updates` |
| 2. Auth route | Done, adapted to Eureka: `/auth`, `/auth/**` → `lb://auth-service` in both route files (the plan's `localhost:8081` / `auth-service:8080` URIs no longer apply) |
| 3. Tests | Done. `GatewayRoutingTest` covers register, password reset and `/auth/me`; its stub discovery registry now registers every `lb://` service named in the route file. `RouteFilesInSyncTest` checks the two route files are identical and every route is `lb://<route id>`. Full build: 8 modules, 74 tests, all passing |
| 4. Docs and Postman | Done. README gateway section (rewritten for Eureka), shell-independent token example, `psql -f` schema command; both Postman collections use `{{gatewayUrl}}`. The product collection was renamed `CertainlyInStock-Products`, and now fetches its own admin token and uses the ids it creates |
| 5. End-to-end in Docker | Done, on the full rebuilt stack (13 containers healthy; all services registered in Eureka). All checks in Step 5 passed, plus payments 401/admin 200, and every gateway response matched the same call made directly to the service. Newman through the gateway: Auth collection 27 requests / 40 assertions, Products collection 7 / 9, no failures |
| 6. Update plans | Done (this file, the review-fixes plan, and auth plan §3, §7, §11) |

What changed from the plan because of Eureka:

- Route URIs are `lb://<service-name>`, not host ports or Docker hostnames, so §4's "Docker routes target `http://<id>:8080`" check became "every route is `lb://<id>`".
- The gateway now needs Config Server **and** the Eureka registry to route; locally, services must register addresses the gateway can reach.

Found during the work, not fixed (belongs to the Eureka change on `main`):

- `config-repo/application.properties` uses an unescaped `${EUREKA_SERVICE_URL:...}`. The auth plan (§11) found Config Server resolves unescaped placeholders with its own environment, so every client gets Config Server's value. It works today because Compose gives Config Server the same `EUREKA_SERVICE_URL` as everything else; escaping it (`\${...}`) would match the Keycloak settings and let each service override it.

The sections below are the original plan, kept for reference. The §8 follow-ups (CORS, removing backend ports, locking down `/actuator/gateway/routes`, gateway-side JWT validation, correlation IDs) are still open.

## 1. Goal

Once the gateway is on `main` and `auth_updates` is rebased onto it, clients should be able to reach every service, auth-service included, through **one address: `http://localhost:8086`**. JWT validation stays in each service, as the auth plan designed.

In scope:

- A gateway route for auth-service (`/auth/**`)
- Routing tests for that route
- Switching docs and Postman collections to the gateway
- An end-to-end check that tokens, 401s and 403s behave the same through the gateway as they do directly

Out of scope (listed in §8 as follow-ups): CORS, removing backend host ports, gateway-side token validation, correlation IDs.

## 2. Where things stand

Checked on 2026-11-09 against `feature/api-gateway` @ `a199e10` and `auth_updates` @ `989bd9e`:

| Check | Result |
|---|---|
| Trial merge of `auth_updates` into `feature/api-gateway` (`git merge-tree`) | **Clean**, no conflicts (including `docker-compose.yml`) |
| Gateway forwards `Authorization` unchanged | Yes, covered by `GatewayRoutingTest.authorizationHeaderReachesBackendUnchanged` |
| Gateway path rewriting vs. service security matchers | No rewriting on any route (cart's `StripPrefix` was removed), so each service's matchers see the original path |
| Shared `config-repo/application.properties` from `auth_updates` reaching the gateway | Harmless. The gateway has no Spring Security, so it ignores the `spring.security.oauth2.*` keys. The gateway's own `api-gateway-docker.properties` takes precedence for actuator exposure |
| Gateway route for auth-service | **Missing.** `/auth/register`, `/auth/password-reset` and `/auth/me` return 404 through port 8086 |
| Postman / README | Still call services directly on 8081–8085 |

## 3. Design decisions

| Decision | Choice | Why |
|---|---|---|
| Where JWTs are validated | **Each service** (unchanged) | Auth plan §3. The gateway is not trusted as a security boundary while backend ports are still published |
| Gateway path for auth-service | `/auth`, `/auth/**`, passed through unchanged | Matches `AuthController`'s `@RequestMapping("/auth")` and the other routes. auth-service's `permitAll` matchers (`POST /auth/register`, `POST /auth/password-reset`) keep working without changes |
| Keycloak behind the gateway? | **No.** Clients keep using `http://localhost:8180` for tokens | `KC_HOSTNAME` pins the token `iss` claim to `http://localhost:8180`. Proxying Keycloak through the gateway would change the URL clients see and risk issuer mismatches. Login is Keycloak's job, not a service route |
| auth-service → user-service calls | **Direct** over the Docker network (`USER_SERVICE_URL=http://user-service:8080`), not through the gateway | Internal service-to-service traffic, with an extra hop and no benefit. It also keeps working if backend host ports are later removed |
| Mailpit | Not routed | Dev tool on 8025 only |

## 4. Steps

### Step 0 — Merge `feature/api-gateway` into `main`

- Open the PR from `feature/api-gateway` and merge it once reviewed.
- `docs/` is currently untracked on that branch. Decide whether the plans go in with it or in a separate docs PR.

### Step 1 — Rebase `auth_updates` onto `main`

```bash
git fetch origin
git switch auth_updates
git rebase origin/main
```

- The trial merge was clean, so no conflicts are expected. If `docker-compose.yml` conflicts, keep **both** sets of changes: the `keycloak` and `mailpit` services and env vars from `auth_updates`, and the `api-gateway` block from `main`.
- Run the full build before changing anything:

  ```bash
  mvn -B -f parent/pom.xml test
  ```

  Every module's tests should pass, including `GatewayRoutingTest` (6 tests).
- Force-push with lease: `git push --force-with-lease`. Tell anyone else using `auth_updates` first.

### Step 2 — Add the auth-service route

Add route index **4** to both route files. Spring replaces a list as a whole when it's defined in more than one place, so the docker file must carry the full route as well.

`parent/configserver/src/main/resources/config-repo/api-gateway.properties`:

```properties
# Auth Service (registration, password reset, /auth/me)
spring.cloud.gateway.server.webflux.routes[4].id=auth-service
spring.cloud.gateway.server.webflux.routes[4].uri=http://localhost:8081
spring.cloud.gateway.server.webflux.routes[4].predicates[0]=Path=/auth,/auth/**
```

`parent/configserver/src/main/resources/config-repo/api-gateway-docker.properties` (above the actuator block):

```properties
# Auth Service (registration, password reset, /auth/me)
spring.cloud.gateway.server.webflux.routes[4].id=auth-service
spring.cloud.gateway.server.webflux.routes[4].uri=http://auth-service:8080
spring.cloud.gateway.server.webflux.routes[4].predicates[0]=Path=/auth,/auth/**
```

No `docker-compose.yml` change is needed. The gateway still depends only on `configserver`, and auth-service is reached when a request arrives.

### Step 3 — Extend `GatewayRoutingTest`

The test already loads the real `api-gateway.properties`, so the new route is picked up automatically. Add:

| Test | Request | Expect |
|---|---|---|
| `authRegisterIsForwarded` | `POST /auth/register` with a JSON body, **no** token | 200 from stub; backend saw `/auth/register` and the method `POST` |
| `authMeIsForwardedWithToken` | `GET /auth/me` with `Authorization: Bearer x` | Backend saw `/auth/me` and the header unchanged |
| `unknownPathsAreNotForwarded` (existing) | add `/authx` | 404, backend not called |

Small stub change: record the request **method** as well as the path (`exchange.getRequestMethod()`) so the POST case can be asserted. The current helper only sends GETs.

Also add a test that the docker file and the base file define the **same route IDs and predicates**, differing only in `uri` (and the docker-only `management.*` keys). This guards the "keep both files in sync" rule that is currently only a comment.

### Step 4 — Point docs and Postman at the gateway

**`parent/README.md`** (from `auth_updates`):

- Add an **API Gateway** section with the route table:

  | Gateway path (port 8086) | Service |
  |---|---|
  | `/auth/**` | auth-service |
  | `/certainlyinstock/users/**` | user-service |
  | `/certainlyinstock/product-service/products/**` | product-service |
  | `/users/{id}/cart/**` | cart-service |
  | `/api/payments/**` | order-service |

- In "Get a token and call a service", change the example call to go through `http://localhost:8086`. Token requests still go to Keycloak on 8180.
- Keep the direct-port table, but label it "direct access (debugging)".

**Postman**:

- `postman/CertainlyInStock-Auth.postman_collection.json`: add a `gatewayUrl` collection variable (`http://localhost:8086`) and replace the hard-coded `localhost:8081`–`8085` request URLs with `{{gatewayUrl}}`. Leave `{{keycloakUrl}}` (8180) and the Mailpit links (8025) alone.
- `postman/CertainlyInStock-Products.postman_collection.json` (product requests, formerly on 8083): same change.
- Cart requests: check the paths are `/users/{id}/cart/...`. The old gateway prefix `/cart/...` no longer exists.

### Step 5 — End-to-end check in Docker

From `parent/`: `docker compose up --build`, then wait until `docker compose ps` shows every service, including `api-gateway` and `keycloak`, as `healthy`.

```bash
GW=http://localhost:8086
TOKEN=$(curl -s http://localhost:8180/realms/certainlyinstock/protocol/openid-connect/token \
  -d grant_type=password -d client_id=certainlyinstock-api \
  -d username=customer@certainlyinstock.local -d password=customer1234 \
  | python -c "import sys, json; print(json.load(sys.stdin)['access_token'])")
```

| # | Request through the gateway | Expected |
|---|---|---|
| 1 | `POST $GW/auth/register` (no token, valid body) | Success. User appears in Keycloak and user-service |
| 2 | `POST $GW/auth/password-reset` (no token) | Success. Email visible in Mailpit (http://localhost:8025) |
| 3 | `GET $GW/auth/me` with `$TOKEN` | 200, the customer's details |
| 4 | `GET $GW/auth/me` with no token | **401** from auth-service, passed through by the gateway |
| 5 | `GET $GW/certainlyinstock/product-service/products` with no token | 200 (public GET) |
| 6 | `GET $GW/users/1/cart` with `$TOKEN` | 200 or the cart's normal response |
| 7 | `GET $GW/users/1/cart` with no token | **401** |
| 8 | `GET $GW/certainlyinstock/users/getAll` with the customer token | **403** (admin only) |
| 9 | Same as 8 with an admin token | 200 |
| 10 | `GET $GW/actuator/gateway/routes` | 5 routes, all with Docker hostnames |

Each response should match what the same call returns directly on the service's port. If they differ, the gateway is changing something it shouldn't.

### Step 6 — Update the plans

- Auth plan §3 diagram: change "Gateway (in progress)" to the real gateway. Mark §7 items 1 and 4 as done (header forwarding and no path rewriting), and record which of the rest remain.
- `api-gateway-review-fixes.md`: mark items 1–3 and 5–7 done, and fix §4 to describe the full-route docker file, not the URI-only override it currently proposes.

## 5. Suggested commits on `auth_updates` (after the rebase)

1. `Route /auth/** through the API gateway`: both route files
2. `Test auth-service gateway routing`: test changes from Step 3
3. `Point README and Postman at the gateway`: Step 4
4. `Update plans after gateway + auth wiring`: Step 6

## 6. Risks and gotchas

| Risk | Mitigation |
|---|---|
| Docker route file drifts from the base file | The Step 3 sync test fails the build |
| Someone puts Keycloak behind the gateway later | Breaks the `iss` claim. Keep the §3 decision and its reason in the README |
| Clients still use the old `/cart/...` gateway prefix | Fixed in Postman in Step 4. Mention it in the PR description |
| `/actuator/gateway/routes` is unauthenticated in the docker profile | Acceptable for local dev only. See §8 |
| Rebase rewrites `auth_updates` history | Use `--force-with-lease` and tell anyone with a local copy |

## 7. Done when

- [ ] `feature/api-gateway` is merged to `main`, and `auth_updates` is rebased with all module tests green
- [ ] `/auth/**` routes through the gateway locally and in Docker
- [ ] `GatewayRoutingTest` covers auth routes and the base/docker sync
- [ ] All 10 checks in Step 5 pass
- [ ] README and both Postman collections use `{{gatewayUrl}}` / port 8086
- [ ] Both plan docs are updated

## 8. Follow-ups (separate work, not part of this plan)

From auth plan §7 and §9, in suggested order:

1. **CORS at the gateway.** Needed before any browser frontend calls port 8086. Configure `spring.cloud.gateway.server.webflux.globalcors`. Preflight `OPTIONS` requests must be answered **by the gateway**, because services require a token on everything and would return 401 to a preflight.
2. **Remove backend host ports** (8081–8085) from `docker-compose.yml`, so the gateway is the only way in. Keep 8086 (gateway), 8180 (Keycloak), 8025 (Mailpit) and the database/configserver ports as needed. Service-to-service calls are unaffected because they use the Docker network.
3. **Lock down `/actuator/gateway/routes`.** Move it to a dev-only profile, or drop it, before the stack runs anywhere shared.
4. **Optional gateway-side JWT validation** (auth plan §7.3): add `spring-boot-starter-oauth2-resource-server` to the gateway and permit `/auth/register`, `/auth/password-reset` and public product GETs. Services still validate.
5. **Correlation IDs** (auth plan §9): a gateway filter that adds `tmx-correlation-id`.
