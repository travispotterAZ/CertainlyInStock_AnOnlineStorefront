# Token Propagation Between Services

**Branch:** `auth_updates` (merged to `main`, PRs #6 and #7) · **Related:** [auth-implementation-plan.md](plans/auth-implementation-plan.md) §6

A user logs in once at Keycloak and gets a JWT access token. That same token travels with the request through the gateway and from one service to the next, so every service knows **who the user is and what roles they have**, and checks it for itself.

## 1. Architecture

```mermaid
flowchart LR
    Client["Customer<br/>Postman / browser"]
    GW["API gateway :8086"]
    KC["Keycloak :8180<br/>issues tokens"]

    subgraph LANE1["Acting for the user: the user's token travels on"]
        direction LR
        ORDER["order-service<br/>checkout preview"]
        CART["cart-service<br/>requires a token"]
        ORDER -- "user's token, propagated" --> CART
    end

    subgraph LANE2["No user yet: the service uses its own token"]
        direction LR
        AUTH["auth-service<br/>registration"]
        USER["user-service"]
        AUTH -- "auth-service's own token" --> USER
    end

    EU["Eureka<br/>service registry"]

    Client -- "log in" --> KC
    Client -- "Bearer: user's token" --> GW
    GW -- "user's token, unchanged" --> ORDER
    GW -- "user's token, unchanged" --> AUTH
    ORDER -. "where is cart-service?" .-> EU
    AUTH -. "client credentials" .-> KC
```

Key points:

- **One login, one token.** The customer's token reaches cart-service even though the customer never called cart-service.
- **Every service validates the token itself** (signature, expiry, issuer, roles). No service trusts a request just because it came from inside the system.
- **The downstream service sees the real user.** cart-service sees `customer@certainlyinstock.local` with role `CUSTOMER`, not "order-service".

## 2. A request, step by step

`GET /api/payments/checkout-preview/1`: order-service builds a checkout summary from the customer's cart, which lives in cart-service.

```mermaid
sequenceDiagram
    autonumber
    participant C as Customer
    participant KC as Keycloak
    participant GW as API gateway
    participant O as order-service
    participant E as Eureka
    participant CS as cart-service

    C->>KC: log in (username + password)
    KC-->>C: JWT access token
    C->>GW: GET /api/payments/checkout-preview/1<br/>Authorization: Bearer token
    GW->>O: same request, same token
    Note over O: validates the token<br/>role CUSTOMER: allowed
    O->>E: where is cart-service?
    E-->>O: 172.18.0.13:8080
    O->>CS: GET /users/1/cart<br/>Authorization: Bearer same token
    Note over CS: validates the token again<br/>role CUSTOMER: allowed
    CS-->>O: cart items
    O-->>GW: userId, itemCount, items
    GW-->>C: 200 OK
```

Without propagation, step 8 would carry no token, cart-service would answer **401**, and the checkout would fail.

## 3. Three ways a token travels

| Call | Token used | Why | Our example |
|---|---|---|---|
| Client → gateway → service | **User's token**, forwarded unchanged | The gateway only routes; services decide | Every gateway route |
| Service → service **for a user** | **User's token**, propagated | The downstream service must act for, and check, that user | order-service → cart-service (checkout preview, checkout); order-service → product-service (checkout); cart-service → user-service (`/me`, for the owner check) |
| Service → service, **no user** | **The service's own token** (client credentials) | No user is logged in yet | auth-service → user-service (creating the profile on registration) |

## 4. How it is built

```mermaid
flowchart TB
    subgraph OS["order-service"]
        CC["CheckoutController<br/>GET /api/payments/checkout-preview/id"]
        CL["CartClient<br/>GET /users/id/cart"]
        RC["RestClient<br/>@LoadBalanced: finds cart-service in Eureka"]
        INT["BearerTokenPropagationInterceptor<br/>copies the caller's token"]
        SEC["SecurityContext<br/>validated JWT of the caller"]
        CC --> CL --> RC
        RC -- "every outgoing request" --> INT
        INT -- "reads token" --> SEC
    end
    INT -- "Authorization: Bearer token" --> CART["cart-service"]
```

| Piece | File | Role |
|---|---|---|
| Interceptor | [BearerTokenPropagationInterceptor.java](../parent/order-service/src/main/java/com/certainlyinstock/order_service/config/BearerTokenPropagationInterceptor.java) | Reads the validated JWT from the `SecurityContext` and sets it as `Authorization: Bearer` on the outgoing request. Logs which user's token went where |
| Client setup | [CartClientConfig.java](../parent/order-service/src/main/java/com/certainlyinstock/order_service/config/CartClientConfig.java) | `RestClient` with the interceptor and a `@LoadBalanced` builder, so `http://cart-service` is resolved through Eureka |
| Cart client | [CartClient.java](../parent/order-service/src/main/java/com/certainlyinstock/order_service/client/CartClient.java) | Calls cart-service's `GET /users/{userId}/cart` |
| Endpoint | [CheckoutController.java](../parent/order-service/src/main/java/com/certainlyinstock/order_service/controller/CheckoutController.java) | `GET /api/payments/checkout-preview/{userId}`; passes cart-service errors (401/403) back, 502 if unreachable |
| Tests | [TokenPropagationTests.java](../parent/order-service/src/test/java/com/certainlyinstock/order_service/TokenPropagationTests.java) | Stub cart-service records the `Authorization` header it receives |

The core of the interceptor:

```java
Authentication auth = SecurityContextHolder.getContext().getAuthentication();
if (auth instanceof JwtAuthenticationToken jwtAuth) {
    request.getHeaders().setBearerAuth(jwtAuth.getToken().getTokenValue());
}
```

This is the Spring Boot 4 version of the course's Chapter 9 `KeycloakRestTemplate`.

## 5. Evidence

**Running stack (Docker, through the gateway):**

| Request | Result | What it shows |
|---|---|---|
| cart-service directly, no token | 401 | cart-service really requires a token |
| Checkout preview, customer token | 200 + the cart | The customer's token reached cart-service |
| Checkout preview, no token | 401 | Rejected at order-service, before cart-service is called |

**order-service log** (`docker compose logs order-service`):

```
Propagating bearer token of user 'customer@certainlyinstock.local' to GET http://172.18.0.13:8080/users/1/cart
```

Whose token, where it went, and an address that came from Eureka rather than a hard-coded URL.

**Automated tests** (`TokenPropagationTests`, 4 tests):

- The customer's exact token (`Bearer customer-token-abc`) arrives at cart-service.
- An admin's token is forwarded the same way.
- A request with no token is rejected before cart-service is called.
- When cart-service refuses a token (403), the caller gets that 403.

**Postman** (`CertainlyInStock-Auth` collection, folder 6): "Checkout preview as customer -> 200 (token propagated to cart-service)" and "Checkout preview without a token -> 401".

## 6. Gotchas we hit

- **The load-balanced client must be opt-in.** As an ordinary `RestClient.Builder` bean, the Eureka client picked it up too and tried to resolve the Eureka servers' own hostnames as service names, so registration broke while every test still passed. It is now `@Bean(defaultCandidate = false)` and injected with `@LoadBalanced`. Testing in Docker caught it.
- **The token lives in a thread-local.** Calls made on another thread (`@Async`) need the security context copied, for example with `DelegatingSecurityContextExecutor`.
- **Owner checks came later.** When this was first built, the preview did not check that the cart belonged to the caller. cart-service now does: it forwards the same token to user-service's `/me` and compares the profile id with the cart's `userId` (403 otherwise). Orders and notifications check the token's email. Payments still have no owner check.

## 7. Demo script (about 30 seconds)

1. Postman: checkout preview **without** a token → **401**.
2. Same request **with** the customer token → **200** and the cart.
3. `docker compose logs order-service` → the "Propagating bearer token of user ..." line.
