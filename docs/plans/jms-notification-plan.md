# JMS, Notification & Inventory — Implementation Plan

**Branch:** `jms_and_notification_service`
**Owner:** Travis Potter (JMS workstream)
**Status:** Phases 1–7 implemented — 2026-12-07 (see §12 for what differs from this plan)

## 1. Goal and scope

Phase 3 requires us to **"Demonstrate the use of JMS"** in the final video. This workstream delivers an end-to-end asynchronous flow with **one event and two independent consumers**:

> Customer checks out → order-service checks stock and saves a real order → publishes `OrderPlaced` to a JMS **topic** → **notification-service** emails an order confirmation (captured by Mailpit) **and** **product-service** decrements inventory.

In scope:

- An ActiveMQ Artemis broker in docker-compose
- A real checkout in order-service (today it only stores `Payment` rows, so there's no "order placed" moment to publish)
- Inventory in product-service: stock levels, admin stock management, a stock check at checkout, and a stock decrement when the event arrives
- A JMS producer in order-service, plus two consumers: a new **notification-service** and product-service
- Simple HTML order-confirmation email over SMTP to Mailpit
- Traces that carry across the broker, so Zipkin shows one trace fanning out to both consumers
- This workstream's Postman collection, README section, and video segment

Out of scope: Gatling scenarios (Gatling workstream), cloud deployment of the new containers (cloud workstream; see §11).

## 2. Decisions (agreed 2026-12-07)

| # | Question | Decision | Why |
|---|---|---|---|
| 1 | Which broker? | **ActiveMQ Artemis** | The rubric says JMS, and Artemis is a native JMS broker that Spring Boot sets up. RabbitMQ is AMQP. |
| 2 | Queue or topic? | **Topic `orders.placed`, with a durable subscription per consumer** | We first chose a queue for a single consumer. Adding inventory gives two consumers that each need every message. A queue would split messages between them, so it's now a topic. A durable subscription keeps messages for a consumer while it's down. |
| 3 | Checkout route | **New `/api/orders` gateway route** | Keeps orders separate from `/api/payments` |
| 4 | Customer email source | **`email` claim in the caller's JWT** | Already available at checkout. user-service reads are admin-only. Confirm the claim is in Keycloak's access token. |
| 5 | User ID source | **Path parameter** (`/checkout/{userId}`), same as cart-service | Consistent APIs. Known limitation: no check that the path ID belongs to the token's user (§9). |
| 6 | Notification storage | **`notification` table in `notification_db`** | 3-layer stack like the other services, skips duplicate messages, gives Postman something to query |
| 7 | Broker down at checkout | **Publish after commit; log an error if the send fails; document the gap** | A transactional outbox is out of scope. Publishing after commit avoids announcing an order that rolled back. |
| 8 | Message class sharing | **Each service has its own `OrderPlacedEvent` record; JSON with logical type id `OrderPlaced`** | No shared jar tying the services' builds together |
| 9 | Eureka and gateway for notification-service | **Yes, both** | Consistent with other services; reachable from Postman; traces start at the gateway |
| 10 | Email format | **Simple HTML** | Readable in the Mailpit demo without much effort |
| 11 | Inventory | **In scope for this workstream** | The README promises stock management, `product.sql` already has an `inventory` table, and it makes the JMS demo stronger |
| 12 | SMTP in the cloud | **Mailpit** (cloud deployment exposes its UI) | No secrets or provider setup. SMTP settings stay env-var driven anyway. |
| 13 | Gatling hitting checkout | Not our call (Gatling workstream). We'll tell them checkout sends email and decrements stock. | — |
| 14 | Postman | **One collection per workstream.** Ours is described in §8. | — |

## 3. Architecture

```mermaid
flowchart LR
    Client[Postman / Gatling]
    GW[API gateway]
    ORD[order-service]
    CART[cart-service]
    PROD[product-service<br/>+ inventory]
    MQ[(Artemis<br/>topic orders.placed)]
    NOTIF[notification-service]
    MP[Mailpit<br/>SMTP 1025 / UI 8025]
    ZK[Zipkin]

    Client -- POST /api/orders/checkout/userId --> GW --> ORD
    ORD -- GET cart, then clear it --> CART
    ORD -- GET price + stock --> PROD
    ORD -- OrderPlaced JSON --> MQ
    MQ -- "subscription: notification" --> NOTIF
    MQ -- "subscription: inventory" --> PROD
    NOTIF -- SMTP --> MP
    ORD -.-> ZK
    NOTIF -.-> ZK
    PROD -.-> ZK
```

**Synchronous vs. asynchronous:** checkout checks stock **synchronously** and returns 409 if there isn't enough, so we never accept an order we know we can't fill. The stock **decrement** and the email happen **asynchronously** after the order is saved. Two customers checking out the last unit at the same moment could both pass the check. That's eventual consistency; we document it rather than solve it (§9).

## 4. Current state (what we build on)

- **order-service**: only `Payment` (orderId, userId, amount, method, status, date) with CRUD at `/api/payments`. `orderId` is a value the client makes up. It has `CartClient` (load-balanced `RestClient` + bearer-token propagation) and `GET /api/payments/checkout-preview/{userId}`.
- **cart-service**: `GET /users/{userId}/cart` returns `productId` + `quantity` only, with **no prices**. `DELETE /users/{userId}/cart/items` clears the cart.
- **product-service**: CRUD at `/certainlyinstock/product-service/products`; writes are admin-only. **Products have no name field** (pid, category, image, price, status, dates). `ddl-auto=validate`, and tables are defined in `parent/database/product.sql`, which **already defines `inventory (pid, qty, backorder)`** that no code uses.
- **Mailpit**: running in docker-compose, SMTP `mailpit:1025`, UI `localhost:8025`.
- **Tracing**: Micrometer + Zipkin configured for all services through config-repo `application.properties`.
- **Gateway**: route files `api-gateway.properties` and `api-gateway-docker.properties` must stay in sync (`RouteFilesInSyncTest`).
- **Database init** (checked 2026-12-07):
  - `init.sql` creates one database per service and only runs on an **empty** Postgres volume.
  - `database/product.sql` is **not** run automatically. `parent/README.md` has a manual `docker compose exec database psql ... -f /docker-entrypoint-initdb.d/database/product.sql` step, and Compose mounts `database/` for exactly that reason. The README's rule is: *keep future schema changes in separate SQL migrations instead of resetting the data volume.*
  - product-service tests also load `product.sql` into **H2 (PostgreSQL mode)**: the pom copies it to `classpath:db/product.sql`. Anything added to `product.sql` must work in H2 and also runs in every test.
  - Demo products are currently created through the Products Postman collection, not SQL, so existing databases have products **with no inventory rows**.
  - **order-service in Docker has no schema strategy. Confirmed 2026-12-07: `order_db` has zero tables.** Its `ddl-auto=update` sits in the `!database` profile section, but Docker runs with `SPRING_PROFILES_ACTIVE=database`, and there's no `order-service.properties` in config-repo, so Boot defaults to `ddl-auto=none` on Postgres. The existing `/api/payments` endpoints can't work in Docker today.
  - Current local data: `product_db` has 11 products and **0 inventory rows**. `auth_db` is empty (expected; auth-service stores nothing).

## 5. Message contract

Topic: `orders.placed` · Type id: `OrderPlaced` · Body (JSON):

```json
{
  "eventId": "6f1c2b0e-...",
  "orderId": 42,
  "userId": 7,
  "customerEmail": "customer@certainlyinstock.local",
  "customerName": "Casey Customer",
  "items": [ { "productId": 3, "category": "Electronics", "quantity": 2, "unitPrice": 19.99 } ],
  "total": 39.98,
  "placedAt": "2026-12-07T18:30:00Z"
}
```

Durable subscriptions: `notification-service` and `inventory` (product-service). Tracing headers travel as JMS message properties, added by Micrometer.

## 6. Implementation phases

Each phase ends with something runnable, so we can commit and check in after each one.

### Phase 1: Broker in docker-compose
- Add an `artemis` service (`apache/activemq-artemis`) with ports `61616` (JMS) and `8161` (web console), credentials from env vars, and a healthcheck.
- Add the shared env vars `SPRING_ARTEMIS_BROKER_URL=tcp://artemis:61616`, `SPRING_ARTEMIS_USER`, and `SPRING_ARTEMIS_PASSWORD` for order, product, and notification services.
- Configure redelivery (delay, max attempts) and the dead-letter address (`DLQ`) in Artemis.
- **Done when:** the Artemis console loads at `localhost:8161`.

### Phase 2: Inventory in product-service (REST part)
- `Inventory` entity mapped to the existing `inventory` table (pid, qty, backorder), plus a repository.
- When a product is created, also create its inventory row (qty 0). Deleting a product must delete its inventory row first, because of the foreign key.
- Endpoints:
  - `GET /certainlyinstock/product-service/products/{pid}/stock`, readable by any authenticated user. Used by checkout.
  - `PUT /certainlyinstock/product-service/products/{pid}/stock` (ADMIN), to set qty and backorder.
- **Automatic DB setup:** a one-shot `db-init` container runs every database's SQL on **every** `docker compose up`. Every script is idempotent, so it works on fresh and existing volumes and nobody runs `psql` by hand or wipes data. Details in Phase 2a.
- Add `processed_order_event (event_id PRIMARY KEY, processed_at)` to `database/product.sql` (`IF NOT EXISTS`, valid in both H2 and Postgres).
- **Done when:** an admin can set stock, anyone logged in can read it through the gateway, the product-service tests still pass on H2, and `docker compose up` twice in a row changes nothing the second time.

### Phase 2a: Automatic database setup (`db-init`)

**Why not the alternatives:**
- Postgres's built-in `docker-entrypoint-initdb.d` only runs on an empty volume, so it would never reach the team's existing databases.
- Flyway is the "proper" tool, but it can't create the databases themselves, would need baselining on databases where `product.sql` was applied by hand, and changes how the H2 tests build their schema. That's more moving parts than this phase needs.

**How it works:**
- docker-compose gets a new service:
  ```yaml
  db-init:
    image: postgres:17
    depends_on:
      database: { condition: service_healthy }
    environment:
      PGHOST: database
      PGUSER: postgres
      PGPASSWORD: password
    volumes:
      - ./database:/sql:ro
    command: ["psql", "-v", "ON_ERROR_STOP=1", "-d", "postgres", "-f", "/sql/run-all.sql"]
    restart: "no"
  ```
- `x-service-dependencies` switches from `database: service_healthy` to `db-init: service_completed_successfully`. That's one line, because every service uses the anchor. Services start only after setup succeeds; if a script fails, `docker compose up` stops and shows the psql error.
- `database/run-all.sql` is a plain psql script, so no shell script (and no Windows CRLF line-ending trouble):
  1. Creates each missing database idempotently: `SELECT 'CREATE DATABASE order_db' WHERE NOT EXISTS (SELECT FROM pg_database WHERE datname = 'order_db')\gexec`, repeated for auth, user, product, cart, order, and **notification**. This replaces `init.sql`.
  2. `\connect product_db` → `\ir product.sql` → `\ir product-seed.sql`
- `product.sql` becomes idempotent: `CREATE TABLE IF NOT EXISTS`. That's still valid for the H2 tests, which keep loading it as before.
- `product-seed.sql` is dev demo data that tests never load:
  - Inserts a few demo products **only if the `product` table is empty** (your 11 existing products are left alone).
  - `INSERT INTO inventory (pid, qty, backorder) SELECT pid, 25, false FROM product ON CONFLICT (pid) DO NOTHING`. Every product gets starting stock once, and stock an admin has changed is never overwritten.
  - Inserts never hard-code `pid`, so the identity sequence stays correct.
- Remove the two `docker-entrypoint-initdb.d` mounts from the `database` service (one setup path, not two) and delete `init.sql`.
- Other services' tables: cart, user, order, and notification are created by Hibernate (`ddl-auto=update`), so `db-init` only needs to create their databases.
- README: replace the manual `psql` section with "`docker compose up` sets up all databases automatically", plus a note on adding new SQL (append it to `run-all.sql` and keep it idempotent).
- **Done when:** on the existing volume, `docker compose up` creates `notification_db`, gives all 11 products stock, and leaves the products untouched. On a fresh volume (test with a throwaway project name, `docker compose -p dbtest up`), everything is created from scratch. A second `up` changes nothing.

### Phase 3: Real checkout in order-service
- First, fix the empty `order_db` (§4) by adding `config-repo/order-service.properties` with `spring.jpa.hibernate.ddl-auto=update`, matching how cart-service and user-service dev profiles work. Hibernate then creates `payment` and the new order tables, with no SQL files for order_db. This also fixes the existing `/api/payments` endpoints in Docker.
- New entities `CustomerOrder` (id, userId, customerEmail, status `PLACED`, total, createdAt) and `OrderItem` (productId, category, quantity, unitPrice), plus a repository. The entity is named `CustomerOrder` because `order` is a reserved word in SQL.
- New `ProductClient` (reuses the load-balanced builder and token propagation) that reads price and stock.
- `OrderService.checkout(userId, jwt)`:
  1. Read the cart. Empty → 400.
  2. For each line, read price and stock. Not enough stock (and backorder off) → 409 listing the products.
  3. Save the order and a `Payment` (status `COMPLETED`) in one transaction.
  4. Clear the cart.
  5. Publish `OrderPlaced` after commit (Phase 4).
- Endpoints on the new `/api/orders` route (added to both gateway route files):
  - `POST /api/orders/checkout/{userId}` (CUSTOMER/ADMIN) → 201 with the order
  - `GET /api/orders/{id}`, `GET /api/orders/user/{userId}` (CUSTOMER/ADMIN)
  - `GET /api/orders` (ADMIN)
- Leave the existing `/api/payments` endpoints alone.
- **Done when:** checkout through the gateway creates an order and empties the cart, and an over-stock order gets 409.

### Phase 4: JMS producer (order-service)
- Add `spring-boot-starter-artemis` and set `spring.jms.pub-sub-domain=true` (topic).
- Configure a Jackson JSON `MessageConverter` (Spring Framework 7 / Jackson 3 version; check the class name for Boot 4.1) with type id property `_type` mapped to `OrderPlaced`.
- `OrderEventPublisher` calls `jmsTemplate.convertAndSend("orders.placed", event)`, triggered by `@TransactionalEventListener(phase = AFTER_COMMIT)`. If the send fails, log an error (decision 7).
- **Done when:** after checkout, the Artemis console shows a message on `orders.placed`. If no subscriptions exist yet, the message is dropped. That's expected; Phases 5–6 create the subscriptions.

### Phase 5: notification-service (new module)
- Generate it to match the existing services: Spring Boot 4.1.1, Java 21, package `com.certainlyinstock.notification_service`, Dockerfile, `.dockerignore`, mvnw. Add it to `parent/pom.xml` modules if the other services are listed there.
- Dependencies: webmvc, actuator, artemis, mail, thymeleaf (for the HTML template), data-jpa + postgres (H2 for tests), config client, Eureka client, oauth2 resource server, zipkin.
- Layers:
  - `OrderPlacedListener`: `@JmsListener(destination = "orders.placed", subscription = "notification-service")` on a container factory set up for a durable topic subscription (`pubSubDomain`, `subscriptionDurable`, a fixed client id) → `NotificationService`
  - `NotificationService`: skip it if `orderId` was already notified; otherwise render and send the email and save a `Notification` row (orderId, recipient, subject, status `SENT`/`FAILED`, sentAt).
  - `EmailSender`: `JavaMailSender` + `MimeMessageHelper`, simple HTML from a Thymeleaf template (order #, item table, total).
  - `NotificationController`: `GET /api/notifications` (ADMIN), `GET /api/notifications/order/{orderId}`.
- Error handling: if a send fails, the listener throws → Artemis redelivers → after max attempts the message goes to `DLQ`.
- Config: `notification-service.properties` in config-repo. Mail settings are env vars only (`SPRING_MAIL_HOST=mailpit`, `SPRING_MAIL_PORT=1025`). `notification_db` is created by `db-init` (Phase 2a). Add the service to docker-compose (depends on artemis, mailpit, db-init, configserver/eureka), and add the gateway route `/api/notifications/**`.
- **Done when:** a checkout produces an HTML email in Mailpit and a row in `notification_db`.

### Phase 6: Inventory consumer (product-service)
- Add `spring-boot-starter-artemis` and the same JSON converter / type-id mapping.
- `OrderPlacedInventoryListener`: `@JmsListener(destination = "orders.placed", subscription = "inventory")`, durable topic subscription.
- In one transaction, decrement `qty` for each item. If qty would go negative: with backorder on, allow it (or floor it at 0 and log, depending on what the team decides backorder means); otherwise log a warning and floor at 0.
- Duplicate deliveries: keep a small `processed_order_event (event_id)` table in product_db and skip events already seen, so a redelivery doesn't decrement stock twice.
- **Done when:** checking out 2 units lowers `GET .../stock` by 2, and the email still arrives. One message, two consumers.

### Phase 7: Tracing across the broker
- Confirm Boot instruments `JmsTemplate` and both listener containers with Micrometer observations. Enable observation on the listener container factories explicitly if their spans are missing.
- **Done when:** one Zipkin trace shows gateway → order-service → cart/product calls → JMS send → **two** receive spans (notification-service, product-service) → SMTP send.
- Share the findings with the tracing workstream.

### Phase 8: Tests
- **product-service:**
  - Stock endpoints and security rules.
  - Listener decrements stock, a duplicate `eventId` is ignored, and qty never goes below 0 without backorder.
- **order-service:**
  - Checkout unit test (mock `CartClient`, `ProductClient`, `JmsTemplate`): total is correct, cart is cleared, the event is published.
  - Empty cart → 400; not enough stock → 409, with no order saved and nothing published.
  - Extend `SecurityRulesTests`.
- **notification-service:**
  - With a mocked `JavaMailSender`: the HTML contains the order details, a duplicate `orderId` is ignored, and a failed send → `FAILED` and a rethrow.
- **Optional:** embedded Artemis integration test (`artemis-jakarta-server` test dependency) to check that one message reaches both subscriptions.
- All existing tests still pass, including `RouteFilesInSyncTest`.

### Phase 9: Deliverables for this workstream
- Postman collection (§8), README section (architecture, URLs: Artemis console `:8161`, Mailpit `:8025`, Zipkin `:9411`, reset steps), and the video segment (§10).

## 7. Files touched (expected)

| Area | Files |
|---|---|
| Compose and DB | `parent/docker-compose.yml` (new `db-init`, dependency anchor, remove initdb mounts), delete `parent/init.sql`, `parent/database/product.sql` (idempotent + `processed_order_event`), new `parent/database/run-all.sql`, new `parent/database/product-seed.sql`, `parent/README.md` DB section |
| Config | `config-repo/order-service*.properties` (create if missing), `config-repo/notification-service.properties`, product-service JMS settings, both gateway route files |
| product-service | `pom.xml`, `model/Inventory`, `repository/InventoryRepository`, stock endpoints, `messaging/OrderPlacedEvent`, `messaging/OrderPlacedInventoryListener`, `config/JmsConfig`, tests |
| order-service | `pom.xml`, `entity/CustomerOrder`, `entity/OrderItem`, `repository/CustomerOrderRepository`, `client/ProductClient`, `messaging/OrderPlacedEvent`, `messaging/OrderEventPublisher`, `config/JmsConfig`, `controller/CustomerOrderController`, checkout service, tests |
| notification-service | new module (everything) |
| Docs | `README.md`, `postman/CertainlyInStock-Orders-JMS.postman_collection.json`, this plan |

## 8. Postman collection: `CertainlyInStock-Orders-JMS`

Postman sends requests and checks the responses. It can't see the broker or the inbox directly, so the collection proves the asynchronous effects by querying the services afterward. Collection variables hold the gateway URL, tokens, `userId`, `productId`, and `orderId`. Test scripts pass values between requests and assert on them, so the whole thing runs in one go with the Collection Runner.

| Folder | Requests | What it proves |
|---|---|---|
| **0. Setup** | Get admin token · get customer token (Keycloak) · admin sets stock on a product (`PUT .../stock`) · read stock and save it as `stockBefore` | Inventory management works and is admin-only |
| **1. Happy path** | Add item(s) to cart · `POST /api/orders/checkout/{userId}` (assert 201, save `orderId`) · `GET /api/orders/{orderId}` · `GET` cart (assert empty) | Real checkout: order saved, cart cleared |
| **2. Async results** | Wait about 2 s (pre-request delay) · `GET .../stock` (assert `stockBefore − qty`) · `GET /api/notifications/order/{orderId}` (assert `SENT`) · optional: Mailpit's REST API `GET localhost:8025/api/v1/search?query=...` (assert the email exists) | One JMS message reached **both** consumers. The Mailpit call checks email delivery from Postman, without opening the UI. |
| **3. Error cases** | Checkout with an empty cart → 400 · quantity above stock → 409 · customer calls `GET /api/orders` → 403 · customer calls `PUT .../stock` → 403 · no token → 401 | Validation and security rules |
| **4. Admin views** | `GET /api/orders` (all) · `GET /api/notifications` (all) | Admin endpoints |

The asynchronous-delivery demo (stop notification-service, check out, restart it) is done live in the video rather than in Postman, because Postman can't stop containers.

**As built (2026-12-08):** `postman/CertainlyInStock-Orders-JMS.postman_collection.json`, 40 requests in folders 0–6 (see the README's Postman section). Differences from the table above:

- **Self-contained**: a collection pre-request script fetches and refreshes both tokens (no login folder). Folder 0 creates a demo product with stock 5 instead of relying on seeded products, and folder 6 (cleanup) deletes it.
- **Folder 4 "Shortage race"** (added): pauses the `inventory` queue through Artemis's Jolokia API, places two orders for the last unit, and resumes. It then checks UNFULFILLED with the reason, payment REFUNDED, the ORDER_UNFULFILLED email, and stock 0. The Jolokia body is built in a pre-request script, because the MBean name's quotes would break a `{{variable}}` in raw JSON.
- **Folder 3** also proves backorder no longer allows ordering beyond stock (409). Admin views moved to folder 5.
- **Waiting**: async checks use a fixed pre-request delay, `asyncWaitMs` (3 s), not polling.
- **Verified**: two consecutive Newman runs against the Docker stack each gave 42 requests (40 plus 2 token fetches) and 75/75 assertions passed. The queue was left running with no messages waiting.

## 9. Risks, gotchas, and known limitations

- **Boot 4 / Spring Framework 7 API changes**: Jackson 3 message-converter class names and some auto-configuration packages moved. Check against Boot 4.1 docs.
- **Durable subscriptions need stable names**: each consumer needs a fixed client id and subscription name. Scaling notification-service to 2+ instances would need *shared* durable subscriptions. One instance each is fine for this phase.
- **Messages sent before a subscription exists are lost**: start the stack once so both subscriptions get created before demoing.
- **Overselling race**: two checkouts can both pass the stock check for the last unit. Accepted and documented (eventual consistency).
- **Database setup**: handled automatically by `db-init` (Phase 2a) on every `up`, for fresh and existing volumes. The rule going forward is that every SQL script must be idempotent; a non-idempotent script would fail the second `up` and block the whole stack. notification-service uses `ddl-auto=update` like order-service. Nobody needs `down -v`.
- **Gatling**: each checkout sends an email and decrements stock. Mailpit only keeps recent messages, so email is fine; the Gatling owner should give test products plenty of stock or use backorder.
- **Cloud**: adds the Artemis and notification-service containers, and Mailpit's UI must be reachable there (decision 12). Coordinate early.
- **No ownership checks (already the case today)**: no service checks that `{userId}` belongs to the token's user.

## 10. Video segment script (JMS, about 2–3 minutes)

1. Show the architecture diagram (§3): one topic, two subscribers.
2. Postman: admin sets stock to 10, the customer adds 2 to the cart and checks out → 201.
3. Mailpit UI: the HTML order confirmation arrives. Postman: stock is now 8. One message, two consumers.
4. Artemis console: the `orders.placed` address and its two durable subscriptions.
5. Zipkin: the checkout trace with the send span and two receive spans.
6. **Async delivery:** `docker compose stop notification-service` → check out again → still 201, and stock still drops (product-service got it). The Artemis console shows 1 message held for the notification subscription. Start the service → the email arrives.

## 11. Hand-offs to other workstreams

- **Gatling**: `POST /api/orders/checkout/{userId}` crosses 4 services plus the broker. It's the best endpoint for tracing under load, but it has side effects (email, stock).
- **Tracing**: we'll confirm JMS spans in Phase 7 and share how they were enabled.
- **Cloud**: two more containers (Artemis, notification-service); Mailpit's UI must be exposed; a new `notification_db` database.

## 12. Implementation notes (what differs from the plan)

**Phases 1, 2, 2a: done 2026-12-07** (branch `jms_and_notification_service`, committed)

- **Artemis**: pinned to `apache/activemq-artemis:2.44.0-alpine`. Redelivery (2 s delay, 5 attempts) and the `DLQ` address are set in `parent/artemis/broker.properties`, which the image copies into its config only when the container is first created; recreate the container after changing it. The shared `SPRING_ARTEMIS_*` env vars are deferred to Phase 4, when the first service actually uses JMS.
- **Stock reads are public**, not "any authenticated user". product-service already permits all `GET /products/**`, and stock is catalog information. Checkout doesn't need a token to read it.
- **Deleting a product**: allowed when its stock is 0 (the inventory row is removed with it); 409 when stock is above 0. This keeps the original intent of the existing test (products with inventory are protected), renamed to `productWithStockCannotBeDeleted`. It now updates the auto-created row instead of inserting one.
- **`processed_order_event`** moved to Phase 6, where it's first used.
- **`init.sql` deleted**; `db-init` runs `database/run-all.sql`, which creates all 6 databases. The `docker-entrypoint-initdb.d` mounts are gone. `PGOPTIONS=-c client_min_messages=warning` hides the "already exists" notices on re-runs.
- **Verified**:
  - The existing volume got `notification_db` and 25 stock for all 11 products, with the products untouched; a second run changed nothing.
  - A fresh volume (`-p dbtest`) got all 6 databases plus 5 demo products with stock, and the identity sequence still works.
  - 16/16 product-service tests pass, including 8 new `InventoryTests`.
  - Through the gateway with real Keycloak tokens: GET stock 200 without a token; PUT 401 without a token, 403 as customer, 200 as admin, 400 for a negative qty; a new product starts at 0; delete at 0 stock → 204, with stock → 409.
- Not yet done from Phase 2: the stock check at checkout (Phase 3) and the decrement (Phase 6).

**Phase 3: done 2026-12-07** (committed)

- **Payments were never persisted.** `OrderRepository` was an in-memory `ConcurrentHashMap`, even though `Payment` is an `@Entity`. Converted it to `JpaRepository<Payment, Long>` with the same methods (`findByOrderId`, `findByUserId`), so `/api/payments` keeps working and its data now survives restarts.
- **order-service had database support switched off** without the `database` profile (`spring.autoconfigure.exclude=DataSourceAutoConfiguration`), so the H2 settings under it were dead config. Removed the exclude: local runs and tests use in-memory H2, and Docker uses Postgres. Together with `config-repo/order-service.properties` (`ddl-auto=update`), `order_db` now has `payments`, `customer_orders`, `order_items`.
- **Gateway**: `/api/orders/**` was added to the existing order-service route instead of creating a second route, because `RouteFilesInSyncTest` requires each route id to equal its service name. Both route files were updated, plus 2 new `GatewayRoutingTest` cases.
- **Shared builder bug avoided**: the load-balanced `RestClient.Builder` is mutable and shared, and the existing cart client configured it in place. Both clients now `clone()` it, so product-service calls don't inherit the cart base URL or a duplicate token interceptor.
- **HTTP calls outside the transaction**: cart and product reads happen first, then one `TransactionTemplate` saves the order and payment, then the cart is cleared (failure only logged). No DB connection is held while waiting on other services.
- **Errors**: 400 (empty cart) and 409 (with a `problems` list) as `ProblemDetail`, because Boot hides `ResponseStatusException` messages by default. A downstream 4xx/5xx is passed back; unreachable → 502. Products with `status=false` are rejected as "not for sale".
- **Decision 4 confirmed**: Keycloak's access token includes `email` and `name`.
- **Verified**:
  - 18/18 order-service tests pass (10 new `CheckoutTests` against a stub cart and product backend), and 14/14 gateway tests.
  - In Docker through the gateway: empty cart → 400; checkout → 201 with Location, total 194.25 (2×22.00 + 150.25), cart emptied, `COMPLETED` payment; over-stock plus not-for-sale → 409 listing both; customer `GET /api/orders` → 403, admin → 200; no token → 401; the order and payment survive an order-service restart.
- **Pre-existing bug, fixed**: `PUT /api/payments/{id}` went through `processPayment`, which sets `id = null`, so it created a new payment instead of updating. It now uses `OrderService.updatePayment`, which loads the payment, replaces its writable fields, and **keeps the original `transactionDate`**; an unknown id returns 404. Covered by `PaymentUpdateTests` (2 tests) and checked in Docker.
- **Next**: Phase 4 publishes `OrderPlaced` after the transaction commits, right after the order is saved in `CheckoutService.checkout`.

**Phase 4: done 2026-12-07** (committed)

- **Converter**: Spring Framework 7.0.9 has `JacksonJsonMessageConverter` (Jackson 3; `MappingJackson2MessageConverter` is gone). It's built from Boot's `JsonMapper`, so the message JSON matches the REST JSON (ISO `placedAt`, decimal prices). `_type=OrderPlaced` is mapped to `OrderPlacedEvent`.
- **Publishing**: `CheckoutService` raises `OrderPlacedEvent` inside the checkout `TransactionTemplate`. `OrderEventPublisher` is a `@TransactionalEventListener(AFTER_COMMIT)` that calls `jmsTemplate.convertAndSend("orders.placed", event)`. A `JmsException` is logged, not thrown, so a broker outage never fails a checkout that was already saved. Names live in `messaging/OrderEvents`.
- **Topic**: `spring.jms.pub-sub-domain=true`. A topic drops messages that have no subscription, so Phase 5/6 must create durable subscriptions before the demo.
- **Tests**: `artemis-jakarta-server` (test scope) gives Boot an embedded broker. `CheckoutTests` subscribes to the real topic before each test and checks one message per checkout: the `_type` property, the JSON round-trip into `OrderPlacedEvent`, a unique `eventId` per order, and no message on 400/409. `OrderEventPublisherTests` (Mockito) checks that a broker failure is swallowed. 24/24 pass.
- **Docker**: new `x-artemis-environment` anchor (`SPRING_ARTEMIS_MODE=native`, `SPRING_ARTEMIS_BROKER_URL=tcp://artemis:61616`, credentials). order-service also `depends_on` artemis healthy. Boot's JMS health indicator makes `/actuator/health` DOWN when the broker is unreachable or refuses the login.
- **Found and fixed (already existed): order-service's whole `application.properties` was ignored in Docker.** Spring Boot only treats `#---` as a document separator when the lines directly above and below it are **not comments**. The line below was a comment, so the file was one document and `spring.config.activate.on-profile=!database` switched off **all** of it whenever `database` was active (every Docker run). Docker only worked because env vars happened to override the properties that mattered. It surfaced as `AMQ229031 ... Username: null`. Fixed with a blank line above `#---` and the activation line directly below it. Verified locally: with the `database` profile, the file's port 8085 and Artemis credentials now apply.
- **Same latent pattern in auth-service, user-service and cart-service** (a comment directly under `#---`). Not changed: outside this workstream. Each owner should check whether their file's base settings are silently ignored under the `database` profile.
- **Verified in Docker**: checkout → 201 (order 2); order-service logged `Published OrderPlaced for order 2 to topic orders.placed`; Artemis's CLI consumer on `topic://orders.placed` received the JSON with all fields. Trace ids show in the publisher log line (Phase 7 will check spans across the broker).
- **Dev-environment note**: restarting order-service (and my throwaway probe container) left stale instances in Eureka. The gateway round-robined onto a dead IP (`NoRouteToHostException`, 500). They were removed with `DELETE /eureka/apps/ORDER-SERVICE/{instanceId}` on each peer. Normal restarts clear within about 90 s; a killed container can linger longer.

**Phase 5: done 2026-12-07** (committed)

- **Shared durable subscription, no client id**: the container factory sets `pubSubDomain`, `subscriptionDurable` and `subscriptionShared`. A shared subscription (JMS 2.0) doesn't need a fixed client id, and two instances would split the messages instead of failing to connect. Artemis shows it as the queue `notification-service` on address `orders.placed`.
- **Classes**: the plan's `EmailSender` is `OrderConfirmationEmail` (subject, Thymeleaf render, send). `NotificationService` owns the decision logic.
- **Statuses**: `SENT`, `FAILED`, and **`SKIPPED`** (added) for an order without an email address. Redelivering can't fix that, so the listener doesn't throw. The row also stores `eventId`, `attempts` and `lastError`. `orderId` is unique, so a retry updates the same row.
- **Idempotency**: a message for an order that's already `SENT` or `SKIPPED` is ignored. `NotificationService` is deliberately not `@Transactional`, so a `FAILED` row is saved even though the exception then rolls back the JMS message. If the email goes out but saving `SENT` fails, the redelivery sends a second email: a duplicate is better than a lost one.
- **`GET /api/notifications/order/{orderId}`** allows CUSTOMER and ADMIN (no owner check, like `/api/orders/{id}`). It returns 404 when there's no row yet.
- **Mail health**: Boot's mail health check stays on, so `/actuator/health` is DOWN while Mailpit is unreachable. The tests switch it off because their `JavaMailSender` is a mock. SMTP timeouts are 5 s.
- **Gateway**: new route 5 `notification-service` (`/api/notifications`, `/api/notifications/**`) in both route files, plus 2 `GatewayRoutingTest` cases.
- **Tests**: 9/9 pass. `OrderConfirmationFlowTests` publishes through the embedded broker and checks four cases: the HTML email (recipient, sender, subject, `text/html`, formatted prices); a duplicate message sends one email; a failed send is redelivered and succeeds with `attempts=2`; no email gives `SKIPPED`. `NotificationControllerTests` covers 401, 403, 200 and 404. Gateway: 16/16.
- **Verified in Docker** (through the gateway, real Keycloak tokens):
  - Checkout of order 3 → email in Mailpit, from `no-reply@certainlyinstock.local` to `customer@certainlyinstock.local`; `GET /api/notifications/order/3` → `SENT`, attempts 1. Admin list → 200, customer list → 403.
  - **Durable subscription**: with notification-service stopped, checkout of order 4 left 1 message on the `notification-service` queue with 0 consumers. It was emailed as soon as the service restarted.
  - **Redelivery**: with Mailpit stopped, order 5 failed on attempt 1 (`Couldn't connect to host`) and was sent on attempt 2, 2 s later, after Mailpit came back.
  - Listener log lines already carry trace and span ids (Phase 7 checks they join order-service's trace in Zipkin).
- **Next**: Phase 6, the inventory consumer in product-service (subscription `inventory`).

**Phase 6: done 2026-12-07** (committed)

- **Same consumer setup as notification-service**: its own `OrderEvents` (subscription `inventory`), `OrderPlacedEvent` copy, and `JmsConfig` (converter plus a shared durable listener factory). product-service gets `spring-boot-starter-artemis`, the `x-artemis-environment` anchor, and `depends_on` artemis healthy in Compose.
- **`StockDecrementService.apply`**, one `@Transactional`:
  1. `processed_order_event` lookup; a known `eventId` is skipped.
  2. The event row is inserted and flushed **first**, so if two copies race, the primary key rejects one of them and its redelivery is skipped.
  3. Each item's inventory row is loaded with `PESSIMISTIC_WRITE` (`SELECT … FOR UPDATE`) and lowered. That prevents lost updates between concurrent orders and an admin `PUT /stock`.
- **Stock stops at 0, and an order that can't be covered is reported** (decided 2026-12-07; it replaces a first version where backorder stock went negative). An item asking for more than the stock takes what's left and becomes a shortage. So does a product with no inventory row (deleted since the order). The other items are still applied. Shortages go back through JMS (a new flow, not in the original plan):
  1. product-service publishes `StockShortage {eventId, orderId, orderEventId, shortages[productId, requested, available], detectedAt}` to the topic **`orders.stock-shortage`**. The send uses the listener's transacted session, so it commits together with the OrderPlaced acknowledgement.
  2. order-service consumes it on the shared durable subscription **`order-service`** (`StockShortageListener` → `OrderFulfillmentService`) and sets the order to **`UNFULFILLED`**, with a new `statusReason` column, e.g. "Not enough stock: product 6 (ordered 3, available 1)". `OrderResponse` gained `statusReason`. An order that's already UNFULFILLED is left alone (idempotent); an unknown order is logged and ignored.
- **Shortages survive a redelivery**: `processed_order_event` has a `shortages` column (`pid:requested:available,…`). If the database commit succeeded but the JMS commit didn't, the redelivered OrderPlaced doesn't touch stock but sends StockShortage again.
- **Known gaps**: closed by the Phase 6 follow-up below (refund, unfulfilled email, checkout ignores backorder).
- **No retry for bad data**: an invalid item is logged and skipped, without throwing. Only a database or broker error throws and gets redelivered.
- **Schema**: `processed_order_event (event_id VARCHAR(64) PK, order_id BIGINT, processed_at TIMESTAMP WITH TIME ZONE, shortages VARCHAR(1000))` in `database/product.sql` (idempotent; works in H2 and Postgres; validated by `ddl-auto=validate`). `customer_orders.status_reason` is added by order-service's `ddl-auto=update`.
- **Tests**:
  - product-service 22/22. `StockDecrementTests` (6) also listen on `orders.stock-shortage`: a multi-item decrement sends no shortage; a redelivery is applied once; a short order stops at 0 and reports `{4, 3, 1}`; backorder also stops at 0; an unknown product is reported as available 0; a redelivered short order re-sends the shortage without touching stock.
  - order-service 28/28. `StockShortageTests` (4): the order becomes UNFULFILLED with the reason in `GET /api/orders/{id}`; a repeated shortage keeps the first reason; an unknown order is ignored; a new order has no reason.
- **Verified in Docker**: Artemis shows the subscriptions `inventory` and `notification-service` on `orders.placed`, and `order-service` on `orders.stock-shortage`, each with 1 consumer. Checkout of 2× product 4 (order 6) took stock **25 → 23**, and the email was still `SENT`. Product 6 set to stock 1 with backorder, then checkout of 3 (order 7): 201 PLACED, then **UNFULFILLED** "Not enough stock: product 6 (ordered 3, available 1)", with stock 0. One trace id runs through order-service → product-service → order-service. Product 6 was set back to 25 without backorder. Orders 1–5 were placed before Phase 6, so they never lowered stock.
- **Next**: Phase 7, tracing across the broker. Both listener log lines already carry the same trace id as order-service's publish (`6b17432…` for order 6).

**Phase 6 follow-up: done 2026-12-08** (committed). Closes the known gaps above.

- **Checkout ignores backorder**: it returns 409 whenever an item asks for more than its stock (`CheckoutTests.backorderDoesNotAllowOrderingBeyondStock`). `backorder` is still stored and returned by the stock API but changes nothing. A shortage can now only come from the race: two checkouts both pass the stock check for the last units.
- **All-or-nothing stock**: if any item of an order is short, product-service changes **no** stock. The order is refunded, so taking stock for its other items would lose those units. Rows are locked in product-id order (no deadlocks between orders), and repeated lines for one product are summed.
- **StockShortage carries `customerEmail` and `customerName`** (copied from OrderPlaced), so notification-service needs no lookup and doesn't depend on the confirmation having been processed.
- **Refund**: `OrderFulfillmentService` sets the order's `COMPLETED` payment to `REFUNDED` in the same transaction that marks the order UNFULFILLED.
- **Unfulfilled email**: notification-service subscribes to `orders.stock-shortage` as **`notification-service.shortage`**. Artemis names a shared durable subscription's queue after the subscription, so it can't reuse `notification-service`. It sends "We couldn't fulfil your CertainlyInStock order #N" (`templates/mail/order-unfulfilled.html`: short items, refund note).
  - `notifications` gained `kind` (`ORDER_CONFIRMATION` / `ORDER_UNFULFILLED`), unique per (order, kind). `GET /api/notifications/order/{id}` now returns a **list**.
  - `HtmlEmailSender` holds the shared render-and-send code.
- **Ordering between topics**: the two listeners run in parallel. In Docker, a slow first SMTP connection let order 9's shortage email go out before its confirmation. Now a confirmation for an order already reported as unfulfilled is saved as `SKIPPED` ("Order could not be fulfilled; the customer was already told").
- **Schema upgrade**: Hibernate `update` can't drop the old unique constraint on `order_id` or fill a new NOT NULL column. `database/notification-upgrade.sql`, run by `db-init` on `notification_db`, adds `kind` (default `ORDER_CONFIRMATION`) and drops any single-column unique constraint on `order_id`. It's idempotent and does nothing on a fresh volume. Verified on the existing volume.
- **Tests**: product-service 23/23 (all-or-nothing, customer fields on the shortage, repeated lines summed); order-service 28/28 (payment REFUNDED, PLACED keeps COMPLETED, backorder 409); notification-service 13/13 (unfulfilled email content, both emails kept per order, duplicate shortage sends one email, no address → SKIPPED, confirmation skipped after a shortage).
- **Verified in Docker** with the race forced by pausing the `inventory` queue (Jolokia / Artemis console `pause()` / `resume()`):
  - Product 6 had stock 1, and two checkouts (orders 10 and 11) both returned 201.
  - After resume: order 10 PLACED, payment COMPLETED, confirmation SENT. Order 11 UNFULFILLED "Not enough stock: product 6 (ordered 1, available 0)", payment REFUNDED, ORDER_UNFULFILLED SENT, confirmation SKIPPED. Stock ended at 0.
  - An over-stock checkout with backorder on returned 409. Product 6 was set back to 25.
- **Demo correction**: "stop product-service, then place two orders" doesn't work, because checkout calls product-service synchronously for stock. Pausing the `inventory` queue is the way to show the race.

**Phase 7: done 2026-12-08** (not yet committed)

- **No configuration needed for JMS**: Boot 4.1 already wraps `JmsTemplate` sends (`<destination> publish`, PRODUCER) and every `@JmsListener` container (`<destination> process`, CONSUMER) in observations. The trace context travels in JMS message properties. The custom listener factories keep this because they call `DefaultJmsListenerContainerFactoryConfigurer.configure`, which sets the observation registry. Sampling is 1.0 (`config-repo/application.properties`), so every request is traced.
- **Added: SMTP span**. `JavaMailSender` isn't instrumented, so `HtmlEmailSender` wraps `send` in `Observation` `mail.send` ("mail send"). It's tagged with `mail.template` and `mail.host`; the recipient is left out on purpose. A failed send marks the span as an error. Covered by `MailObservationTests` (2, plain `ObservationRegistry`, no Spring context): name and tags, no recipient, error recorded and exception rethrown. notification-service: 15/15 tests.
- **Verified in Zipkin** via the gateway's `X-Correlation-ID` header:
  - Order 13 (trace `6b17631284ff5b0c8a5853e28478d651`), 44 spans across 5 services: gateway → order-service checkout → cart GET, product GET ×2 → `orders.placed publish` → product-service `process` and notification-service `process` → `mail send` (order-confirmation) → cart DELETE.
  - Shortage race, order 15 (trace `6b17631ec6283dfcf14f7d69d273dbd5`), 48 spans: the above, plus product-service → `orders.stock-shortage publish` → notification-service `process` → `mail send` (order-unfulfilled), and order-service `process`. That's three hops across services and two topics in one trace.
- **For the tracing workstream** (also in the README, "Tracing across JMS"):
  - Use `X-Correlation-ID` to find a checkout's trace.
  - JMS hops need no extra setup.
  - Any new `DefaultJmsListenerContainerFactory` must be built through Boot's configurer, or its spans are lost.
  - Gatling: every checkout produces about 44–48 spans with sampling at 1.0. Zipkin's in-memory storage may need a lower `TRACING_SAMPLING_PROBABILITY` under load.
  - Database calls inside listeners aren't separate spans (no datasource instrumentation). That's optional if the team wants them.
- **Next**: Phase 9 deliverables (Postman collection, README pass, video script). Phase 8's tests were written phase by phase.

