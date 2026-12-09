# Certainly In Stock

An online storefront built from Spring Boot microservices behind one API gateway. Keycloak
handles login, Eureka finds services, Config Server serves their settings, and ActiveMQ Artemis
(JMS) carries order events between services. This README covers running, calling and observing
the system; the project overview and quick start are in [`../README.md`](../README.md).

## At a glance

### Useful URLs (Docker Compose)

| What | URL | Login |
| --- | --- | --- |
| API gateway (send every API call here) | `http://localhost:8086` | Keycloak token ([Authentication](#authentication-keycloak)) |
| Keycloak admin console | `http://localhost:8180` | `admin` / `admin` |
| Mailpit inbox (every email the system sends) | `http://localhost:8025` | none |
| Artemis console (topics, queues, DLQ) | `http://localhost:8161/console` | `artemis` / `artemis` |
| Zipkin (traces) | `http://localhost:9411` | none |
| Eureka dashboards | `http://localhost:8761`, `:8762`, `:8763` | none |
| Gateway health | `http://localhost:8086/actuator/health` | none |
| React storefront (run separately with Vite) | `http://localhost:5173` | Keycloak customer account |

Test users: `admin@certainlyinstock.local` / `admin1234` and `customer@certainlyinstock.local` /
`customer1234`. All of these are development values only.

### How an order flows (JMS)

Checkout itself is a normal HTTP call. Everything that follows travels over two Artemis topics:

```
client --POST /api/orders/checkout/{userId}--> gateway --> order-service
   checks the cart and stock over HTTP, saves the order and a COMPLETED payment, returns 201 PLACED
                                     |
                                     | OrderPlaced
                                     v
                            topic orders.placed
                 +-------------------+----------------------+
                 | "inventory"                              | "notification-service"
                 v                                          v
          product-service                          notification-service
   lowers stock (all or nothing)            emails ORDER_CONFIRMATION (Mailpit)
                 |
                 | StockShortage, only if an item can't be covered
                 | (two checkouts raced for the last units)
                 v
         topic orders.stock-shortage
       +---------+-------------------------------+
       | "order-service"                         | "notification-service.shortage"
       v                                         v
  order-service                          notification-service
  order UNFULFILLED, payment REFUNDED    emails ORDER_UNFULFILLED (Mailpit)
```

The quoted names are the durable subscriptions; Artemis shows each one as a queue of that name.

| Message | Topic | Published by | Consumed by (subscription) | Details |
| --- | --- | --- | --- | --- |
| `OrderPlaced` | `orders.placed` | order-service, after the order commits | product-service (`inventory`), notification-service (`notification-service`) | [OrderPlaced message](#orderplaced-message-jms) |
| `StockShortage` | `orders.stock-shortage` | product-service, when it can't cover an order | order-service (`order-service`), notification-service (`notification-service.shortage`) | [Stock goes down when an order is placed](#stock-goes-down-when-an-order-is-placed-jms) |

- **Topics, not queues**: every subscriber gets its own copy, so adding a consumer doesn't
  change the publisher.
- **Nothing lost while a consumer is down**: the subscriptions are durable, so Artemis keeps the
  messages and delivers them when the service comes back.
- **Safe to retry**: a listener that fails is retried every 2 s, 5 attempts in total, and the
  message then goes to the `DLQ`. Every consumer recognises a message it has already handled,
  so stock is never lowered twice and no email is sent twice.
- **One trace**: Zipkin shows the checkout and every consumer it triggers as a single trace; the
  gateway returns its id in the `X-Correlation-ID` header ([Tracing across JMS](#tracing-across-jms-zipkin)).

To see the whole flow, including a shortage, run the Orders-JMS Postman collection
([Postman](#postman)) with Mailpit and Zipkin open.

## Run with Docker Compose

From this directory, build and start the complete stack:

```sh
docker compose up --build -d
```

Each Dockerfile compiles its service with Maven and Java 21, then runs the
executable JAR in a Java 21 runtime image. No local JAR build is required.

Keep `--build` after every `git pull`. Without it, Compose keeps running the images it built
last time, so the containers don't have the new code (for example, an endpoint that exists in
the source answers 404).

| Container | Host port |
| --- | --- |
| configserver | 8080 |
| auth-service | 8081 |
| user-service | 8082 |
| product-service | 8083 |
| cart-service | 8084 |
| order-service (payments API) | 8085 |
| api-gateway (single entry point) | 8086 |
| notification-service (order confirmation emails) | 8087 |
| eureka1 | 8761 |
| eureka2 | 8762 |
| eureka3 | 8763 |
| database (PostgreSQL) | 5432 |
| keycloak (login, tokens, admin console) | 8180 |
| mailpit (dev email inbox: web UI / SMTP) | 8025 / 1025 |
| artemis (JMS broker: web console / JMS) | 8161 / 61616 |
| zipkin (traces) | 9411 |

All Java containers listen on port 8080 internally. Config Server uses its bundled
`config-repo` with the `native` profile. It waits for PostgreSQL. The three Eureka
peers then load `eureka-server.properties` and their respective `peer1`, `peer2`, or
`peer3` configuration from Config Server. Each peer registers with and replicates
to the other two; they start concurrently without depending on each other's health.
The application services wait for database setup (`db-init`, below), Config Server, and all three peers.
The gateway waits for Config Server and the peers. Compose enables the `database`
profile and requires Config Server for the six application services.

All services, including Config Server and the gateway, register with Eureka and
fetch the registry. Their `eureka.client.serviceUrl.defaultZone` includes
`http://eureka1:8080/eureka/`, `http://eureka2:8080/eureka/`, and
`http://eureka3:8080/eureka/`, allowing clients to fail over between peers.
Config Server starts independently of discovery so the peers can obtain their
configuration. Shared client settings live in `config-repo/application.properties`;
Config Server's own client settings live in its local `application.properties`.

The gateway resolves `lb://cart-service`, `lb://user-service`,
`lb://product-service`, `lb://order-service`, and `lb://notification-service` through Eureka. Requests retain
their existing paths. Registry propagation and client caching can take roughly
90 seconds after startup before a newly registered service is routable.

View the dashboards at `http://localhost:8761`, `http://localhost:8762`, and
`http://localhost:8763`. Inspect any peer's registry with:

```sh
curl -H 'Accept: application/json' http://localhost:8761/eureka/apps
```

Check Config Server at `http://localhost:8080/auth-service/database` and application
health at `http://localhost:8086/actuator/health` (gateway) or on each service's own port
(8081–8085, 8087).

Use `docker compose logs` for logs and `docker compose down` to stop the stack
while retaining database data.

### Database setup (automatic)

There is nothing to run by hand. On every `docker compose up`, the one-shot `db-init`
container runs `database/run-all.sql` against PostgreSQL and then exits; the
application services start only after it succeeds. It:

1. Creates any missing database: `auth_db`, `user_db`, `product_db`, `cart_db`,
   `order_db`, and `notification_db`.
2. Applies the `product_db` schema (`database/product.sql`: `product`,
   `inventory`, and `processed_order_event`).
3. Loads demo data (`database/product-seed.sql`): eight storefront products,
   only if the catalog is empty, and a stock row of 25 for every product
   that has none yet. Existing products and inventory quantities are preserved.

This works on a fresh volume and on an existing one, so you never need to wipe data
(`docker compose down -v`) to pick up schema changes. The local database username is
`postgres` and password is `password`. Data persists in the `postgres-data` volume.

Only `product_db` has hand-written SQL; product-service's JPA mappings validate the schema
instead of creating it. The other services' tables are created by Hibernate.

**Adding SQL:** every script must be idempotent (`CREATE TABLE IF NOT EXISTS`,
`INSERT ... ON CONFLICT DO NOTHING`, `WHERE NOT EXISTS`). A script that fails on its
second run stops the whole stack from starting. Include new files from `run-all.sql`.
`product.sql` is also loaded into H2 by the product-service tests, so it must use
syntax that both PostgreSQL and H2 accept; keep demo data in `product-seed.sql`.

If `db-init` fails, `docker compose up` stops and `docker compose logs db-init` shows the
psql error.

### JMS broker (ActiveMQ Artemis)

The Artemis console is at `http://localhost:8161/console` (log in as `artemis` /
`artemis`). Services connect on `tcp://artemis:61616`. A message whose listener fails is
redelivered after 2 seconds, up to 5 attempts, and then moved to the `DLQ` address
(`artemis/broker.properties`). Those settings are copied in when the container is first
created, so after changing them recreate the broker with
`docker compose up -d --force-recreate artemis`.

## React storefront

The project includes a React and TypeScript frontend located in
`../frontend`.

The storefront supports:

- Customer registration
- Keycloak login and logout
- Password reset
- Product browsing
- Shopping cart management
- Checkout preview

All frontend business API requests are routed through the API Gateway.
Authentication uses the `certainlyinstock-web` Keycloak client with
Authorization Code Flow and PKCE.

After starting the backend with Docker Compose, open another terminal:

```sh
cd ../frontend
npm ci
npm run dev
```

Open `http://localhost:5173` to access the storefront.

The demonstration product catalog is initialized automatically by the
backend when the catalog is empty. Product images are provided in
`frontend/public/products`.

See `../frontend/README.md` for complete frontend setup instructions
and current limitations.

## Run locally without Docker

Build all modules from this directory with:

```sh
mvn install
```

Auth, user, cart, and order services can start without a database or Config
Server. Product service always requires a database:

- Config Server is optional. The services try `http://localhost:8888` and continue
  if it is unavailable. Set `CONFIG_SERVER_URL` to use another address. Connection
  warnings are expected when the server is not running.
- For auth, user, and cart, database auto-configuration is disabled unless
  the Spring profile `database` is active. Order service instead uses an in-memory H2
  database without that profile (checkout needs one); its orders and payments are lost on
  restart.
- Product service connects to `jdbc:postgresql://localhost:5432/product_db` by default,
  using the Compose development credentials (`postgres` / `password`). Override
  `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, and
  `SPRING_DATASOURCE_PASSWORD` as needed. Compose supplies the internal hostname
  `database` instead of `localhost`. Product needs no active profile to use JPA.

For the other application services, set `SPRING_PROFILES_ACTIVE=database` and provide
`SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, and
`SPRING_DATASOURCE_PASSWORD` for each service. For example:

```sh
java -jar auth-service/target/auth-service-0.0.1-SNAPSHOT.jar --spring.profiles.active=database
```

The datasource settings can also come from Config Server.
To require Config Server locally, override `spring.config.import` with
`configserver:http://localhost:8888` (without `optional:`).

The API gateway (port 8086 when run locally) is the exception: its routes are served by
Config Server, so start Config Server (port 8888) first. Without it the gateway starts with
no routes and answers 404 to everything. It also finds the services through Eureka (see
below), so they must be registered there too.

These are Spring runtime settings, not Maven profiles. Tests run with the
`database` profile will also require a configured, reachable database.

Eureka requires Config Server. For a local registry, start Config Server on its
default port 8888, then run Eureka on 8761:

```sh
java -jar eurekaserver/target/eurekaserver-0.0.1-SNAPSHOT.jar
```

For a single local registry, pass
`--eureka.client.register-with-eureka=false --eureka.client.fetch-registry=false`
to Eureka. For three local peers, run three copies with ports 8761, 8762, and 8763
and set each peer's `--eureka.client.serviceUrl.defaultZone` to the other two
localhost URLs. Local clients default to all three localhost ports; set
`EUREKA_SERVICE_URL` to override the list. The Compose peer profiles use Docker
hostnames and are intended for running inside Compose.

The gateway needs Config Server and a running registry to route requests. Local
service instances must advertise addresses reachable from the gateway; run the
gateway and its backends together on the host or together in Compose.

## API gateway

The API gateway on `http://localhost:8086` is the single entry point for clients. It only
decides where a request goes, by path, and forwards it unchanged, including the
`Authorization` header. It does not validate tokens or request contents: every service
still checks the bearer token and the request itself, and the services remain reachable
on their own ports (8081–8085, 8087) for debugging.

| Gateway path | Service |
| --- | --- |
| `/auth/**` | auth-service |
| `/certainlyinstock/users/**` | user-service |
| `/certainlyinstock/product-service/products/**` | product-service |
| `/users/{id}/cart/**` | cart-service |
| `/api/payments/**` | order-service (payments) |
| `/api/orders/**` | order-service (orders and checkout) |
| `/api/notifications/**` | notification-service |

Paths are not rewritten, so a gateway URL is the same as the service's own URL with a
different host and port. Tokens are not issued by the gateway: get them from Keycloak at
`http://localhost:8180` (see below).

Routes live in Config Server: `config-repo/api-gateway.properties`, repeated in
`config-repo/api-gateway-docker.properties` for the `docker` profile used in Compose. Each
route targets `lb://<service-name>`, so the gateway looks the service up in Eureka and
load-balances across its registered instances. Spring replaces a list as a whole when it
is defined in two files, so the docker file repeats every route: change both files
together; a unit test fails if they drift apart. `/actuator/gateway/routes` lists the
loaded routes in Compose (development only).

## Authentication (Keycloak)

Keycloak handles login, issues JWT access tokens and stores passwords; no service sees
or stores a password. Every application service checks the bearer token on each request
(signature, expiry and issuer) and then applies role rules. Tokens carry Keycloak realm
roles; each service maps them to Spring roles (`ADMIN` becomes `ROLE_ADMIN`).

Keycloak imports the `certainlyinstock` realm from `keycloak/realm-export.json` when its
container starts. Its data lives inside the container, so removing the container resets
the realm to that file. The admin console is at `http://localhost:8180` (`admin` / `admin`).

Customer registration is handled through the Auth Service to ensure that
each registered customer has both a Keycloak account and a corresponding
User Service profile. Direct registration through Keycloak is disabled.

Accounts that did not come through the Auth Service (the test accounts below, and users
created in the Keycloak admin console) get their User Service profile on first use:
`GET /certainlyinstock/users/me` creates it from the token's email, name and role. The
storefront and cart-service both call `/me`, so these accounts can use a cart right away.
Because Keycloak's users are reset when its container is removed but `user_db` keeps its
rows, the `dev` profile (`users.relink-by-email=true`) moves an existing profile to the new
Keycloak id when the email matches. Outside `dev` that case is a 409.

Test users (development only):

| User | Password | Roles |
| --- | --- | --- |
| `admin@certainlyinstock.local` | `admin1234` | ADMIN, CUSTOMER |
| `customer@certainlyinstock.local` | `customer1234` | CUSTOMER |

### Get a token and call a service

The `certainlyinstock-api` client accepts a username and password directly. It exists for
Postman and curl only; a browser frontend should use the `certainlyinstock-web` client
(authorization code with PKCE) instead.

This one command works in bash and PowerShell (it needs Python 3 on the PATH). It
gets a token for the customer user and calls `GET /auth/me` through the gateway:

```sh
python -c "import json,urllib.request as u,urllib.parse as p;t=json.load(u.urlopen('http://localhost:8180/realms/certainlyinstock/protocol/openid-connect/token',p.urlencode({'grant_type':'password','client_id':'certainlyinstock-api','username':'customer@certainlyinstock.local','password':'customer1234'}).encode()))['access_token'];print(json.load(u.urlopen(u.Request('http://localhost:8086/auth/me',headers={'Authorization':'Bearer '+t}))))"
```

The token is not kept after the command. To reuse one for several calls, use Postman (it
stores the tokens), or request it from `/realms/certainlyinstock/protocol/openid-connect/token`
yourself and send it as an `Authorization: Bearer <token>` header.

Access tokens last 5 minutes. The token endpoint's response also contains a `refresh_token`:
send it with `grant_type=refresh_token` for a new access token (valid for 30 minutes of inactivity), and post
it to `/realms/certainlyinstock/protocol/openid-connect/logout` to log out.

### auth-service endpoints

Base URL `http://localhost:8086/auth` (through the gateway; auth-service itself is on
`http://localhost:8081/auth`).

| Method | Path | Token | Result |
| --- | --- | --- | --- |
| POST | `/register` | none | Creates the Keycloak user (role CUSTOMER) and the user-service profile; 201 |
| GET | `/me` | any | The caller's Keycloak id, email, names and roles |
| POST | `/password-reset` | none | Always 202 with no body; emails a reset link if the account exists |

Register body: `{"email", "password", "firstName", "lastName"}` (password at least 8
characters). A duplicate email returns 409 and invalid input returns 400. Registration
spans two systems: if creating the profile fails, auth-service deletes the Keycloak user
again so the two do not drift apart. The profile's `keycloakId` equals the user's token
`sub` claim.

Password reset body: `{"email"}`. The response is identical whether or not the account
exists, so the endpoint cannot reveal who is registered. One email per address per 60
seconds. In development the email goes to Mailpit: open `http://localhost:8025`, follow
the link, and set a new password on Keycloak's page. Links expire after 30 minutes and
work once. Keycloak's own "Forgot password?" link on its login page does the same.

### Who can call what

| Service | Rule |
| --- | --- |
| auth-service | `/register` and `/password-reset` are public; everything else needs a token |
| user-service | `create`: ADMIN or SERVICE; `/me`: CUSTOMER or ADMIN; all other endpoints: ADMIN |
| product-service | `GET` (products and stock) is public; create, update, delete and setting stock: ADMIN |
| cart-service | CUSTOMER for their own cart only; ADMIN for any cart |
| payment / order service | CUSTOMER or ADMIN; list all orders, list all, update and delete payments: ADMIN. A customer only sees their own orders |
| notification-service | An order's emails: CUSTOMER (their own orders only) or ADMIN; all notifications: ADMIN |

`/actuator/health` is public on every service. A missing or invalid token returns 401; a
valid token without the required role returns 403.

**Owner checks.** A customer can access only their own cart. Cart Service
forwards the customer's bearer token to User Service and retrieves their
profile through `/certainlyinstock/users/me`. The profile is identified
using the JWT `sub` claim, which corresponds to the stored `keycloakId`.
The numeric profile ID must match the `userId` in the cart request.
Unauthorized cart access returns 403. Administrators can access any cart.

A customer can also read only their own orders (`/api/orders/{id}`,
`/api/orders/user/{userId}`) and their own order emails
(`/api/notifications/order/{orderId}`). Order and notification ownership
is determined using the email claim in the token. Administrators can
access all orders and notifications.

Checkout and checkout preview forward the caller's token to Cart Service,
where cart ownership is enforced. Payment endpoints do not currently
implement equivalent ownership checks.

### Token propagation between services

A token can travel between services in three ways:

| Call | Token | Example |
| --- | --- | --- |
| Client → gateway → service | The user's token, forwarded unchanged | Every gateway route |
| Service → service for a user | The user's token, copied by `BearerTokenPropagationInterceptor` | order-service → cart-service; order-service → product-service; cart-service → user-service |
| Service → service, no user | auth-service's own service-account token | auth-service → user-service on registration |

`GET /api/payments/checkout-preview/{userId}` (order-service) reads the
user's cart from cart-service and returns `userId`, `itemCount` and
`items`. Order Service forwards the caller's bearer token to Cart Service,
which then forwards it to User Service to verify cart ownership.

To test this endpoint, register a customer through `/auth/register`,
obtain their access token from Keycloak, and call
`GET /certainlyinstock/users/me` to retrieve their numeric user ID.
Use that ID in the checkout preview request.

Order Service and Cart Service use Eureka for service discovery
when making the HTTP calls described above.

### Postman

**Cart authorization:** cart-service only lets a customer use the cart whose id matches
their own User Service profile, and those ids differ between databases. Don't hardcode
them: get the id from `/certainlyinstock/users/me`, as the Orders & JMS collection's
`0. Setup` folder does (it stores it in `userId`).

`../postman/CertainlyInStock-Auth.postman_collection.json` covers tokens, registration,
`/me`, password reset and the 401/403/200 rules for every service, with test assertions.
Requests go through the gateway (`gatewayUrl`, `http://localhost:8086`); tokens come straight
from Keycloak (`keycloakUrl`). Run the folders in order (folder 1 stores the tokens), or from
the command line:

```sh
npx newman run ../postman/CertainlyInStock-Auth.postman_collection.json
```

`../postman/CertainlyInStock-Products.postman_collection.json` holds seed and demo requests for
product-service (three creates, a list, an update and a delete). It logs in as the dev admin
itself before each request that needs a fresh token, so it works on its own. Run it in
order: the creates remember the new product ids that the update and delete then use. Each
run adds three products and deletes one.

`../postman/CertainlyInStock-Orders-JMS.postman_collection.json` covers checkout, stock,
payments, notifications and the JMS flows between them. It works on its own: its pre-request
script keeps admin and customer tokens fresh, folder 0 creates a demo product with 5 in stock,
and folder 6 deletes it again. Run the whole collection in order:

```sh
npx newman run ../postman/CertainlyInStock-Orders-JMS.postman_collection.json
```

| Folder | What it shows |
| --- | --- |
| 0. Setup | Demo product, stock set by admin (customer gets 403), stock is public |
| 1. Checkout | 201 `PLACED` with Location; correct total; `COMPLETED` payment; cart emptied |
| 2. Async results (JMS) | One `OrderPlaced`, two consumers: stock 5 → 3, `ORDER_CONFIRMATION` `SENT`, the email in Mailpit (REST API) |
| 3. Rejected checkouts | Empty cart 400; more than the stock 409, even with backorder on; 401 and 403 rules |
| 4. Shortage race (JMS reply flow) | Pauses the `inventory` queue (Artemis Jolokia API), places two orders for the last unit, resumes: the second becomes `UNFULFILLED`, payment `REFUNDED`, `ORDER_UNFULFILLED` email, stock 0 |
| 5. Admin views | All orders and all notifications |
| 6. Cleanup | Resumes the queue, deletes the demo product |

Asynchronous checks wait `asyncWaitMs` (3 s) first. The checkout requests print their Zipkin
trace URL to the Postman console (from the gateway's `X-Correlation-ID` header). A full run
takes about 15–30 s, adds four orders, and passes 75 assertions. If a run stops inside folder
4, run folder 6 so the `inventory` queue isn't left paused.

### Configuration

Keycloak settings are served by Config Server (`config-repo/application.properties` and
`config-repo/auth-service.properties`). Tokens always name `http://localhost:8180` as
their issuer, while containers download Keycloak's signing keys from
`http://keycloak:8080`; `docker-compose.yml` sets `KEYCLOAK_JWK_SET_URI`,
`KEYCLOAK_BASE_URL` and `USER_SERVICE_URL` for the containers. These placeholders are
written as `\${...}` in `config-repo` so each service, not Config Server, resolves them.
`config-repo` is packaged into the Config Server image: rebuild it
(`docker compose build configserver`) after changing those files.

The `auth-service` client secret defaults to the development value in the realm file;
set `KEYCLOAK_CLIENT_SECRET` (and change it in Keycloak) outside development.

### Troubleshooting

- **A correct password returns "Invalid user credentials".** Keycloak locks an account
  for 60 seconds after failed logins less than one second apart. Wait a minute, or clear
  it in the admin console (Users, select the user, then disable the temporary lock).
- **Every request returns 401 with a valid-looking token.** Check the token's `iss` claim is
  `http://localhost:8180/realms/certainlyinstock`, and that the service can reach
  `KEYCLOAK_JWK_SET_URI`.
- **Tests do not need Keycloak.** They use mocked tokens and a placeholder key URL.

## User CRUD

User endpoints live in user-service (host port 8082 in Compose), so the base URL is
`http://localhost:8086/certainlyinstock/users` through the gateway, or
`http://localhost:8082/certainlyinstock/users` directly. 

| Method | Path | Result |
| --- | --- | --- |
| POST | `/create` | Create; returns 201 with the user |
| GET | `/getAll` | List users |
| GET | `/credential/{id}` | Read one user |
| GET | `/me` | Retrieve the authenticated user's profile using the JWT subject |
| PUT | `/updateCredentials/{id}` | Replace its writable fields |
| DELETE | `/delete/{id}` | Delete; returns 204 |

The `/me` endpoint is available to authenticated customers and administrators.
It identifies the caller using the JWT `sub` claim rather than a supplied
user ID. If no corresponding User Service profile exists, it creates one from the
token's email, name and role (see [Authentication](#authentication-keycloak)).

The controller accepts the User entity directly; no request DTO is used.
Example POST or PUT body:

```json
{
  "email": "jane@example.com",
  "firstName": "Jane",
  "lastName": "Doe",
  "role": "CUSTOMER"
}
```

`role` must be a value of the `Role` enum. Responses also contain the generated
`id` (`Long`), `createdAt`, and `updatedAt` as ISO instants. Creation sets both
timestamps; updates preserve `createdAt` and refresh `updatedAt`. PUT replaces
`email`, `firstName`, `lastName`, and `role`; any ID or timestamps in the body are
ignored, and PUT uses the ID in the URL.

Errors return a JSON body with `timestamp`, `status`, `error`, and `message`.
Missing user IDs return 404. `email` is unique: creating or updating a user to an
email that another user already has returns 409.

## Product CRUD

Product endpoints are always enabled. The base URL in Compose is
`http://localhost:8086/certainlyinstock/product-service` through the gateway, or
`http://localhost:8083/certainlyinstock/product-service` directly. Business endpoints use
`/certainlyinstock/<service-name>/...`; health checks remain at `/actuator/health`.

| Method | Path | Result |
| --- | --- | --- |
| POST | `/products` | Create; returns 201 with the product and a Location header |
| GET | `/products` | List products |
| GET | `/products/{pid}` | Read one product |
| PUT | `/products/{pid}` | Replace its writable fields |
| DELETE | `/products/{pid}` | Delete; returns 204 |

The controller accepts the Product entity directly; no request DTO is used.
Example POST or PUT body:

```json
{
  "category": "Books",
  "image": "https://example.com/book.png",
  "price": 19.99,
  "status": true
}
```

Responses also contain the generated integer `pid`, `dateAdded`, and `lastUpdated`
as ISO dates (`YYYY-MM-DD`). Creation sets both dates; updates preserve `dateAdded`
and set `lastUpdated` to the current date. PUT replaces all four writable fields;
omitted fields become null. Any IDs or audit dates in the body are ignored; PUT
uses the ID in the URL. Missing product IDs return 404.

SQL `price` is unconstrained `NUMERIC`, mapped to Java `BigDecimal` without imposing
a scale. `status` is `BOOLEAN` / `Boolean`; the dates are `DATE` / `LocalDate`.
Category and image use unrestricted `VARCHAR` / `String`. PostgreSQL folds the
unquoted table and column names to lowercase (for example, `product.date_added`).

### Inventory (stock)

Inventory has one row per product: `pid` is both its primary key and a foreign key
to `product.pid`, `qty` is `INTEGER`, and `backorder` is `BOOLEAN`. `backorder` is stored and
returned but no longer changes anything: checkout never accepts more than the stock, and stock
never goes below 0. Creating a product also creates its row with `qty` 0.

| Method | Path | Who | Result |
| --- | --- | --- | --- |
| GET | `/products/{pid}/stock` | Anyone | `{"pid":1,"qty":25,"backorder":false}` |
| PUT | `/products/{pid}/stock` | ADMIN | Sets the level; body `{"qty":25,"backorder":false}` |

`qty` is required and may not be negative (400); `backorder` defaults to false. A product
with no inventory row (created before inventory existed) reports `qty` 0, and PUT creates
its row. Unknown products return 404.

Deleting a product also deletes its inventory row, but only when its stock is 0: a
product that still has stock returns 409. Set its stock to 0 first.

#### Stock goes down when an order is placed (JMS)

product-service consumes the `OrderPlaced` message (see Orders and checkout) on its own
durable subscription, `inventory`, and lowers `qty` for each ordered item, in one database
transaction. So a checkout of 2 units shows up in `GET /products/{pid}/stock` a moment later,
not in the checkout response itself.

- **Once per order**: each applied message's `eventId` is stored in `processed_order_event`
  in the same transaction. A redelivered message is recognised and skipped, so stock is never
  lowered twice.
- **All or nothing**: the order's stock is lowered only if every item is covered. If any item
  asks for more than the stock, or its product was deleted since the order, **no stock
  changes** and the order **cannot be fulfilled**. Checkout already rejects orders larger than
  the stock, so this only happens when two checkouts race for the last units. Stock never goes
  below 0. product-service then publishes a `StockShortage` message to the topic
  `orders.stock-shortage`:

  ```json
  {
    "eventId": "d1b9…", "orderId": 9, "orderEventId": "<the OrderPlaced eventId>",
    "customerEmail": "customer@certainlyinstock.local", "customerName": "Test Customer",
    "shortages": [ { "productId": 6, "requested": 1, "available": 0 } ],
    "detectedAt": "2026-12-08T01:37:36.800Z"
  }
  ```

  Two services consume it, each on its own durable subscription: order-service (`order-service`)
  marks the order `UNFULFILLED` and refunds its payment (see Orders and checkout), and
  notification-service (`notification-service.shortage`) emails the customer.
- The shortages are also stored in `processed_order_event`, so if the message is redelivered,
  `StockShortage` is sent again (stock is not lowered again).
- If product-service is down, Artemis keeps the messages on the `inventory` queue and they are
  applied when it comes back.

Log lines: `Received OrderPlaced for order N`, `Order N: product P stock 25 -> 23`, and for a
shortage `Order N cannot be fulfilled; published StockShortage ...`.

**To see a shortage**, force the race by pausing product-service's queue, so checkouts pass
the stock check before any stock is taken:

1. As admin, `PUT /products/6/stock` with `{"qty":1}`.
2. Pause the `inventory` queue: Artemis console (`http://localhost:8161`, artemis/artemis) →
   Queues → `inventory` → Operations → `pause()`.
3. Check out 1 of product 6 twice (add it to the cart before each checkout). Both return 201
   `PLACED`, and the stock still shows 1.
4. Resume the queue (`resume()`). The first order takes the unit. The second becomes
   `UNFULFILLED` with its payment `REFUNDED`, and Mailpit shows "We couldn't fulfil your
   CertainlyInStock order #N". Stock is 0.
5. Set the stock back afterwards.

Run product tests with `./mvnw -f product-service/pom.xml test` from this directory.
The CRUD integration tests use H2 in PostgreSQL mode and the same external SQL file;
they do not require Docker or Config Server. The product test classes activate
the `test` profile to use an isolated H2 database rather than the running PostgreSQL
database.

## Cart

Carts live in cart-service (host port 8084 in Compose). Through the gateway the base URL is
`http://localhost:8086/users/{userId}/cart`, where `{userId}` is the numeric user-service
profile id (get it from `GET /certainlyinstock/users/me`). Every endpoint needs a CUSTOMER or
ADMIN token, and a customer may only use their own cart (see Owner checks); otherwise 403.

| Method | Path | Result |
| --- | --- | --- |
| GET | `/` | The cart: `{"userId", "items": [{"productId", "quantity"}]}` |
| POST | `/items` | Adds an item, body `{"productId":4,"quantity":2}`; 201 with the item |
| PUT | `/items/{productId}` | Sets the quantity, body `{"quantity":3}` |
| DELETE | `/items/{productId}` | Removes one item; 204 |
| DELETE | `/items` | Empties the cart; 204 |

The cart holds product ids and quantities only. Prices and stock are read from
product-service at checkout.

## Orders and checkout

Orders live in order-service (host port 8085 in Compose). Through the gateway the base URL is
`http://localhost:8086/api/orders`. All endpoints need a CUSTOMER or ADMIN token.

| Method | Path | Who | Result |
| --- | --- | --- | --- |
| POST | `/checkout/{userId}` | CUSTOMER, ADMIN | Places an order from the user's cart; 201 with the order and a Location header |
| GET | `/{id}` | CUSTOMER, ADMIN | One order with its items; a customer gets 404 for an order that isn't theirs |
| GET | `/user/{userId}` | CUSTOMER, ADMIN | A user's orders, newest first; a customer only gets the ones they placed |
| GET | `/` | ADMIN | All orders, newest first |

The checkout body is optional: `{"paymentMethod":"CARD"}` (the default is `CARD`). Checkout:

1. Reads the cart from cart-service. An empty cart returns **400**.
2. Reads each item's price and stock from product-service. If any item asks for more than
   its stock (`backorder` makes no difference), is not for sale (`status` false), or no longer
   exists, checkout returns **409** with a `problems` list naming each item, and nothing is
   saved.
3. Saves the order and a `COMPLETED` payment (`/api/payments/order/{orderId}`) in one
   database transaction.
4. Clears the cart. If that call fails, the order still stands and the failure is logged.

The customer's email and name are copied from the token (`email` and `name` claims) so the
order confirmation can be emailed later without calling user-service. Each item keeps the
category and unit price at the time of purchase. The user's own token is forwarded to
cart-service and product-service, both found through Eureka. If either refuses the call its
status is passed back; if one cannot be reached, checkout returns 502.

Example response:

```json
{
  "id": 1, "userId": 1, "status": "PLACED", "total": 194.25,
  "customerEmail": "customer@certainlyinstock.local", "customerName": "Test Customer",
  "createdAt": "2026-12-07T21:47:36.838627Z",
  "items": [
    { "productId": 4, "category": "tops", "quantity": 2, "unitPrice": 22.0, "lineTotal": 44.0 },
    { "productId": 6, "category": "shoes", "quantity": 1, "unitPrice": 150.25, "lineTotal": 150.25 }
  ]
}
```

Checkout *checks* stock; product-service then lowers it when it receives the `OrderPlaced`
message (see Inventory).

**Order status.** A new order is `PLACED`. If product-service then finds it cannot cover every
item, it reports a `StockShortage` and the order becomes **`UNFULFILLED`**, with
`statusReason` naming each item, for example
`"Not enough stock: product 6 (ordered 3, available 1)"` (`statusReason` is null for `PLACED`).
In the same transaction its payment changes from `COMPLETED` to **`REFUNDED`** (payments are
simulated, so a refund is only a status change), and notification-service emails the customer
that the order could not be fulfilled. This only happens when two customers buy the last units
at the same moment, after checkout has already returned 201. So clients should read the order
again (`GET /api/orders/{id}`) instead of treating 201 as final.

Orders, order items and payments are stored in `order_db` (`customer_orders`, `order_items`,
`payments`). Hibernate creates the tables (`config-repo/order-service.properties`).

### Payments

Checkout creates each order's payment itself. The payments API, at
`http://localhost:8086/api/payments`, exposes those records and also allows creating payments
directly (the Gatling simulations do this). Payments are simulated: no money moves.

| Method | Path | Who | Result |
| --- | --- | --- | --- |
| GET | `/` | ADMIN | All payments |
| GET | `/{id}` | CUSTOMER, ADMIN | One payment; 404 if missing |
| GET | `/order/{orderId}` | CUSTOMER, ADMIN | The order's payments |
| POST | `/` | CUSTOMER, ADMIN | Creates a payment, body `{"orderId", "userId", "amount", "paymentMethod", "status"}`; 201 |
| PUT | `/{id}` | ADMIN | Updates a payment |
| DELETE | `/{id}` | ADMIN | Deletes a payment; 204 |
| GET | `/checkout-preview/{userId}` | CUSTOMER, ADMIN | The user's cart as order-service sees it (see Token propagation) |

Payment endpoints do not check that the payment belongs to the caller.

### OrderPlaced message (JMS)

After the order and payment are committed, order-service publishes an `OrderPlaced` message
to the Artemis **topic** `orders.placed`. Every subscriber gets its own copy through its own
durable subscription: notification-service (order confirmation email, below) and
product-service (stock decrement, see Inventory). Nothing is sent if checkout is rejected or the transaction rolls back.

The message is a JSON text message. Its type travels in the `_type` message property as the
logical name `OrderPlaced`, not a Java class name, so each consumer maps it to its own class:

```json
{
  "eventId": "06bbb95c-34a5-4164-b4fe-f03ae56d0400",
  "orderId": 2, "userId": 1,
  "customerEmail": "customer@certainlyinstock.local", "customerName": "Test Customer",
  "items": [ { "productId": 4, "category": "tops", "quantity": 1, "unitPrice": 22.00 } ],
  "total": 22.00,
  "placedAt": "2026-12-07T22:33:23.712500826Z"
}
```

`eventId` is unique per message, so a consumer can recognise a redelivery. If the broker is
down at the moment of publishing, the order still stands and order-service logs an error; that
message is lost (there is no outbox). order-service logs `Published OrderPlaced for order N`
on success.

A topic keeps messages only for existing subscriptions. Until a consumer has subscribed,
published messages are dropped. To watch messages by hand, start a temporary subscriber, then
check out:

```sh
docker compose exec artemis /var/lib/artemis-instance/bin/artemis consumer --destination topic://orders.placed --message-count 1 --user artemis --password artemis --verbose
```

order-service connects with `SPRING_ARTEMIS_BROKER_URL` (Docker: `tcp://artemis:61616`; locally
Boot's default `localhost:61616`) and the `artemis` / `artemis` dev credentials. Its tests use
an embedded broker, so they need no running Artemis.

## Order emails (notification-service)

notification-service (host port 8087) sends two kinds of HTML email:

| Kind | Sent for | Content |
| --- | --- | --- |
| `ORDER_CONFIRMATION` | `OrderPlaced` (`orders.placed`, subscription `notification-service`) | Order number, item table, total |
| `ORDER_UNFULFILLED` | `StockShortage` (`orders.stock-shortage`, subscription `notification-service.shortage`) | The items that were short, and that the payment was refunded |

In Compose the mail goes to **Mailpit**:
open `http://localhost:8025` to read it. Mailpit keeps mail in memory, so restarting it empties
the inbox. Nothing is sent to real addresses.

How a message is handled:

- It arrives on a shared **durable** subscription. While the service is down, Artemis keeps
  its messages (the Artemis console at `http://localhost:8161` shows them under the
  `notification-service` and `notification-service.shortage` queues) and delivers them when it
  comes back, so no email is lost.
- One email per order and kind: each outcome is saved in `notification_db` (`notifications`,
  one row per order and kind). A message for an order whose email of that kind is already
  `SENT` is ignored, so a duplicate or redelivered message never sends a second email.
- The two topics are consumed in parallel, so a shortage can be handled before a slow
  confirmation. A confirmation for an order whose "unfulfilled" email was already sent is saved
  as `SKIPPED` ("Order could not be fulfilled; the customer was already told"), so the customer
  never gets "confirmed" after "cancelled". If that email is still `FAILED` and being retried,
  the confirmation is sent anyway, so the customer is never left with neither email.
- If the mail server can't be reached, or anything else goes wrong while building or sending
  the email (a template error, for example), the row is saved as `FAILED` with the error and the
  message is rolled back. Artemis redelivers it every 2 s, up to 5 attempts in total, then moves
  it to the `DLQ` queue. A later attempt that succeeds turns the row into `SENT` and `attempts`
  shows how many tries it took.
- An order without an email address, or with one that isn't valid (for example `bob@`), is
  saved as `SKIPPED` and not retried, because retrying can't fix it.

Log lines to look for: `Emailed order N ORDER_CONFIRMATION to ... (attempt 1)` (or
`ORDER_UNFULFILLED`) and, on failure, `Attempt 1 to email order N ORDER_CONFIRMATION ... failed`.

Endpoints, through the gateway at `http://localhost:8086/api/notifications`:

| Method | Path | Who | Result |
| --- | --- | --- | --- |
| GET | `/` | ADMIN | All notifications, newest first |
| GET | `/order/{orderId}` | CUSTOMER, ADMIN | The order's emails, oldest first; 404 if there are none yet. A customer only sees emails sent to their own address |

Example (`/order/3`):

```json
[
  {
    "id": 1, "orderId": 3, "kind": "ORDER_CONFIRMATION",
    "eventId": "39795472-ce23-40e5-97a8-6e0750f01c9f",
    "recipient": "customer@certainlyinstock.local",
    "subject": "Your CertainlyInStock order #3 is confirmed",
    "status": "SENT", "attempts": 1, "lastError": null,
    "createdAt": "2026-12-07T23:25:38.403115Z", "sentAt": "2026-12-07T23:25:38.810756Z"
  }
]
```

Databases created before email kinds existed are upgraded by `db-init`
(`database/notification-upgrade.sql`): it adds the `kind` column and drops the old
one-row-per-order constraint, which Hibernate can't do itself.

To see a retry, stop Mailpit (`docker compose stop mailpit`), check out, and start it again
within about 8 seconds (`docker compose start mailpit`). To see the durable subscription, stop
notification-service, check out, then start it: the email arrives once it is back up.

Mail settings: `SPRING_MAIL_HOST` / `SPRING_MAIL_PORT` (Compose: `mailpit` / `1025`; locally
`localhost` / `1025`). The sender is `no-reply@certainlyinstock.local`. Without the `database`
profile the service uses in-memory H2. Its tests use an embedded broker and a mock mail sender.

### Tracing across JMS (Zipkin)

A checkout and everything its messages cause share **one trace** in Zipkin
(`http://localhost:9411`). Spring Boot instruments `JmsTemplate` and the `@JmsListener`
containers: the sender adds the trace context to the JMS message, and each listener continues
it. Nothing extra is configured. The only addition is the outgoing email: Spring's mail sender
isn't instrumented, so notification-service wraps each send in a `mail.send` observation. It
shows as a `mail send` span tagged with `mail.template` and `mail.host`; the recipient is
deliberately left out.

The gateway returns the trace id in the `X-Correlation-ID` response header. Paste it into
Zipkin's search, or fetch `http://localhost:9411/api/v2/trace/<id>`. A normal checkout
(messaging spans only; the trace also has the gateway, cart and product HTTP calls and
security spans, about 44 spans in total):

```
order-service: http post /api/orders/checkout/{userid}   [SERVER]
  order-service: orders.placed publish                    [PRODUCER]
    product-service: orders.placed process                [CONSUMER]
    notification-service: orders.placed process           [CONSUMER]
      notification-service: mail send                     mail.template=mail/order-confirmation
```

An order that loses the race for the last unit (see Inventory, "To see a shortage") adds the
reply flow to the same trace:

```
    product-service: orders.placed process                [CONSUMER]
      product-service: orders.stock-shortage publish      [PRODUCER]
        notification-service: orders.stock-shortage process [CONSUMER]
          notification-service: mail send                 mail.template=mail/order-unfulfilled
        order-service: orders.stock-shortage process      [CONSUMER]
```

The same trace id appears in every service's log lines, e.g.
`[notification-service,6b17631e…,…] Emailed order 15 ORDER_UNFULFILLED`. Database queries and
SMTP time inside the listeners are not broken down further. A consumer span's length includes
its database work.

### Troubleshooting messages and email

- **Checkout returned 201 but stock didn't change and no email arrived.** In the Artemis console,
  open Queues and look at `inventory` and `notification-service`: each should have 1 consumer and
  should not be paused. A stopped Orders-JMS Postman run can leave `inventory` paused; run its
  folder 6, or call `resume()` on the queue.
- **A message keeps failing.** After 5 attempts it moves to the `DLQ` queue; the service's log
  shows why each attempt failed. Once the cause is fixed, `retryMessages()` on the `DLQ` queue
  (Artemis console, Operations) sends the messages back to their original queues.
- **No email in Mailpit.** `GET /api/notifications/order/{orderId}` shows what happened:
  `FAILED` with `lastError` (usually Mailpit was down), or `SKIPPED` with the reason (no address,
  an invalid address, or the order was already reported as unfulfilled). Restarting Mailpit empties its inbox.
- **Messages sent before a service ever started are missing.** A topic keeps messages only for
  subscriptions that already exist, so on a brand-new broker each consumer must have started once.
  After that, its durable subscription keeps messages while it is down.
- **A checkout's trace is missing in Zipkin.** Spans arrive a few seconds after the request. Use
  the id from the gateway's `X-Correlation-ID` header, not one from a direct service call.

## Stress testing (Gatling)

The `gatling-tests` module holds Gatling simulations that run against the gateway of a running
stack (start it with Docker Compose first and wait for Eureka). Run them from this directory:

```sh
./mvnw -pl gatling-tests gatling:test -Dgatling.simulationClass=simulations.SystemStressTest
```

| Simulation | What it does | Options (`-D...`, defaults) |
| --- | --- | --- |
| `simulations.SystemStressTest` | The whole system: a customer journey (browse products, read the cart, checkout preview, create and read a payment), one user cycling cart writes, admin reads across users and payments, 401/403 checks on every protected service, and a few registrations and password resets | `users` 20, `duration` 30 s |
| `simulations.OrderServiceStressTest` | The payments API: customers create and read payments, admins list, create and delete them, plus 401/403 checks | `users` 10, `duration` 60 s |
| `simulations.ScalabilityTest` | Ramps customers up to `maxUsers`, each creating and reading payments | `maxUsers` 20, `rampSeconds` 10, `duration` 30 s |

Every simulation also accepts `gatewayUrl` (default `http://localhost:8086`), `tokenUrl` (the
Keycloak token endpoint) and `clientId` (`certainlyinstock-api`). Each run passes only if the
95th-percentile response time is under 3 s and more than 95% of requests succeed
(`ScalabilityTest`: 5 s and 90%). The HTML report is written to `gatling-tests/target/gatling/`.

Notes:

- The simulations log in as the test users. `SystemStressTest` fetches each user's token and
  `/me` id once and shares them across virtual users, so a long run can outlive the 5-minute
  token; keep `duration` under that.
- The auth smoke scenario registers a new customer per virtual user, so every run adds users
  to Keycloak and `user_db`.
- To watch the load in Zipkin, open `http://localhost:9411` during or after the run; each
  request is its own trace.
