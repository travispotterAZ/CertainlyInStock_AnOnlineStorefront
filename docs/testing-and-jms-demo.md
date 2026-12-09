# Testing the Platform and Demoing JMS

A step-by-step script for starting the stack, opening every UI, and showing the JMS order flow
in action: first the normal path, then a consumer outage where Artemis holds the message until
the consumer comes back.

All commands run from the repository root. Logins are development values only.

---

## Part 1: Start the platform

1. Start Docker Desktop and wait until it says it is running.
2. Build and start everything, and wait for every container to report healthy:

   ```bash
   docker compose -f parent/docker-compose.yml up --build -d --wait
   ```

   The first build takes several minutes. `--wait` returns once every health check passes.
3. Check that everything is up:

   ```bash
   docker compose -f parent/docker-compose.yml ps
   ```

   Every service should show `running (healthy)`. `db-init` shows `exited (0)`, which is
   expected because it is a one-shot setup job.
4. Wait about **90 seconds** before sending API calls. The gateway only routes to a service
   once Eureka has registered it.

## Part 2: Open the UIs

This demo drives the system through the API (Postman), because the React storefront
(`frontend/`, see its README) shows a checkout preview but does not place orders yet. You
watch the system work through these consoles. Open each one in its own browser tab:

| UI | URL | Login | What to show |
| --- | --- | --- | --- |
| Eureka dashboard | <http://localhost:8761> | none | Every service registered under "Instances currently registered" (peers on `:8762`, `:8763`) |
| Artemis console | <http://localhost:8161/console> | `artemis` / `artemis` | Topics, the durable-subscription queues, message counts |
| Mailpit inbox | <http://localhost:8025> | none | Every email the system sends (order confirmations) |
| Zipkin | <http://localhost:9411> | none | One trace per checkout, covering gateway → order → JMS → consumers |
| Keycloak admin | <http://localhost:8180> | `admin` / `admin` | The `certainlyinstock` realm, its users and roles |
| Gateway health | <http://localhost:8086/actuator/health> | none | `{"status":"UP"}` |

### Find the queues in the Artemis console

1. Log in as `artemis` / `artemis`.
2. Click **Artemis** in the left navigation, then open the **Queues** tab.
3. These are the queues to watch. Each one is a durable subscription on the `orders.placed`
   topic:

   | Queue | Consumer | What it does with `OrderPlaced` |
   | --- | --- | --- |
   | `inventory` | product-service | Lowers stock |
   | `notification-service` | notification-service | Emails the customer |

   Useful columns: **Message Count** (messages waiting right now), **Messages Added** (total
   ever delivered to the queue), **Messages Acknowledged** (total consumed), and **Consumer
   Count**.

## Part 3: Set up Postman

1. Open Postman and **Import** `postman/CertainlyInStock-Orders-JMS.postman_collection.json`.
2. You don't need an environment or a login step. The collection's pre-request script fetches
   the admin and customer tokens from Keycloak on its own.
3. To run one folder: hover over the folder → **⋯** → **Run folder** → **Run**. Keep the
   runner's option to persist variable values switched on. Folder 1 needs the `productId` that
   folder 0 saves, and folder 6 needs it to delete the product.
   (You can also open each request in the folder and click **Send**, top to bottom.)

Folders used in this demo:

| Folder | What it does |
| --- | --- |
| `0. Setup` | Creates a demo product with 5 in stock and empties the customer's cart |
| `1. Checkout` | Adds 2 of that product to the cart and checks out. order-service publishes **one `OrderPlaced`** message to `orders.placed` |
| `2. Async results (JMS)` | (Optional) Checks that stock went 5 → 3, the confirmation is recorded, and the email is in Mailpit |
| `6. Cleanup` | Resumes the `inventory` queue if paused, empties the cart, deletes the demo product |

> Every run of folder 0 creates a **new** demo product and overwrites `productId`. Run folder 6
> before you run folder 0 again, or the previous product is left behind.

---

## Demo A: Normal JMS flow (messages go up on Artemis)

**Goal:** show that one checkout produces one message, and that Artemis delivers a copy to each
consumer straight away.

1. In the Artemis console **Queues** tab, write down **Messages Added** for `inventory` and
   `notification-service`. Both **Message Count** values should be `0`.
2. In Postman, run **folder 0 (Setup)**. All requests pass. Artemis doesn't change yet,
   because no order has been placed.
3. Run **folder 1 (Checkout)**. The checkout returns `201` with status `PLACED`.
4. Refresh the Artemis Queues tab (refresh button or F5):
   - **Messages Added** went up by **1** on both `inventory` and `notification-service`. That
     is one `OrderPlaced` message, with one copy per subscriber.
   - **Messages Acknowledged** also went up by 1, and **Message Count** is back to `0`. Both
     consumers handled their copy right away.
5. Show the effects of the message:
   - **Mailpit**: a new email, "Your CertainlyInStock order #N is confirmed".
   - **Zipkin**: click **Run Query**. The newest trace shows the checkout plus
     `product-service: orders.placed process` and `notification-service: orders.placed process`
     as consumer spans. The Postman console (View → Show Postman Console) also prints the trace
     URL for the checkout.
   - (Optional) Run **folder 2** to have Postman assert the stock drop, the notification record
     and the email.
6. Run **folder 6 (Cleanup)** to delete the demo product before Demo B.

## Demo B: Consumer down, message waits in Artemis

**Goal:** show that the subscriptions are durable. While a consumer is offline, Artemis keeps
its message, and delivers it once the consumer is back. No email is lost.

The consumer to stop is **notification-service**. Don't stop product-service: folder 0 needs it
to create the demo product.

1. Stop the consumer:

   ```bash
   docker compose -f parent/docker-compose.yml stop notification-service
   ```

   In the Artemis Queues tab, `notification-service` now shows **Consumer Count `0`**.
   `inventory` still shows a consumer.
2. In Postman, run **folder 0 (Setup)** again, then **folder 1 (Checkout)**. The checkout still
   returns `201 PLACED`. order-service doesn't depend on notification-service; it only
   publishes to the topic.
3. Refresh the Artemis Queues tab:
   - `notification-service`: **Message Count `1`**. The message is sitting in the queue,
     waiting for its consumer. You can click the queue and choose **Browse** to see the
     `OrderPlaced` message body (orderId, items, customer email).
   - `inventory`: Message Count `0`. product-service was up, so it already took its copy and
     lowered the stock.
   - **Mailpit**: no new email.
4. Bring the consumer back:

   ```bash
   docker compose -f parent/docker-compose.yml start notification-service
   ```

   The service takes about 30–60 seconds to start. To watch it pick up the message:

   ```bash
   docker compose -f parent/docker-compose.yml logs -f notification-service
   ```

   Look for `Emailed order N ORDER_CONFIRMATION to customer@certainlyinstock.local (attempt 1)`.
   Press Ctrl+C to stop following the log.
5. Refresh Artemis and Mailpit:
   - `notification-service`: **Message Count back to `0`**, Messages Acknowledged up by 1,
     Consumer Count back above `0`.
   - **Mailpit**: the confirmation email for that order has arrived.
6. (Optional) Run **folder 2** to confirm through the API. Give the gateway a minute after the
   restart: until Eureka re-registers notification-service, `/api/notifications` can return
   `503`.
7. Run **folder 6 (Cleanup)** to delete the demo product.

---

## Shutting down

```bash
docker compose -f parent/docker-compose.yml down
```

Database data is kept in the `postgres-data` volume. Mailpit and Zipkin keep everything in
memory, so their contents are cleared on restart.

## Troubleshooting

| Symptom | Fix |
| --- | --- |
| Postman requests return `503` right after startup | Wait ~90 s for Eureka registration and retry |
| Folder 1 or 6 fails with a bad URL or `404` on the product | `productId` is empty: run folder 0 first, with variable persistence on |
| `inventory` queue shows as paused | A run stopped inside folder 4. Run folder 6, which resumes it |
| Message stuck in `notification-service` after the service is back | Check `docker compose -f parent/docker-compose.yml logs notification-service`. After 5 failed attempts a message moves to the `DLQ` queue |
| Mailpit inbox is empty after a restart | Expected, because Mailpit keeps mail in memory |
