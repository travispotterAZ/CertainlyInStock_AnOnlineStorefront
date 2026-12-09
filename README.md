# CertainlyInStock — An Online Storefront

An online storefront built as Spring Boot microservices for SFWE 410/510. Customers browse a
catalog, fill a cart and check out; orders are confirmed by email and stock is lowered
asynchronously over JMS. Every request enters through one API gateway, Keycloak handles login,
and Zipkin traces a checkout across every service it touches.

This page is the overview and quick start. The full backend guide (every endpoint, the JMS
flows, emails, tracing, troubleshooting) is [parent/README.md](parent/README.md).

## Architecture

```
            React storefront (Vite, :5173)        Postman / Gatling
                        │                                │
                        └──────────────┬─────────────────┘
                                       ▼
   Keycloak :8180  ◄── tokens ──  API gateway :8086  ──── looks up ───►  Eureka ×3 :8761-8763
                                       │
     ┌──────────────┬──────────────┬───┴──────────┬──────────────┬────────────────────┐
     ▼              ▼              ▼              ▼              ▼                    ▼
 auth-service  user-service  product-service  cart-service  order-service   notification-service
     :8081         :8082         :8083           :8084         :8085               :8087
                                   ▲                             │                    ▲
                                   │        OrderPlaced          │                    │
                                   └─────── (orders.placed) ◄────┘────────────────────┤
                                   │                                                  │
                                   └──► StockShortage (orders.stock-shortage) ──► order-service,
                                                                                  notification-service
                     ActiveMQ Artemis (JMS) :61616     Mailpit :8025     Zipkin :9411

   Config Server :8080 serves every service's settings (dev / prod profiles)
   PostgreSQL :5432 holds one database per service
```

- **Synchronous calls** (HTTP, found through Eureka, user's token forwarded): order-service →
  cart-service and product-service at checkout; cart-service → user-service to check cart
  ownership; auth-service → user-service on registration.
- **Asynchronous events** (JMS topics on Artemis, durable subscriptions): `OrderPlaced` after a
  checkout, consumed by product-service (lowers stock) and notification-service (emails the
  customer); `StockShortage` when two checkouts race for the last units, consumed by
  order-service (marks the order `UNFULFILLED` and refunds it) and notification-service.
- Each service follows **Controller → Service → Repository → Entity** and owns its own database;
  no service reads another's tables.

## Services

| Service | Responsibility |
| --- | --- |
| **configserver** | Spring Cloud Config (native `config-repo`), with `dev` and `prod` profiles |
| **eurekaserver** | Service registry, run as three replicating peers |
| **api-gateway** | Single entry point; routes by path to services found in Eureka |
| **auth-service** | Customer registration and password reset (Keycloak admin API) |
| **user-service** | Customer profiles; `/me` returns the caller's profile, creating it on first use |
| **product-service** | Catalog CRUD, stock levels, and the inventory consumer of `OrderPlaced` |
| **cart-service** | Per-user cart; a customer can only use their own cart |
| **order-service** | Checkout, orders, payments (simulated), checkout preview |
| **notification-service** | Order confirmation and "order unfulfilled" emails, sent from JMS events |
| **gatling-tests** | Gatling load and stress simulations run against the gateway |

Infrastructure containers: PostgreSQL, Keycloak, ActiveMQ Artemis, Mailpit (development email
inbox) and Zipkin.

## User roles

| Role | Can |
| --- | --- |
| **CUSTOMER** | Register, log in, browse products, manage their own cart, check out, read their own orders and order emails |
| **ADMIN** | Everything a customer can, plus create/update/delete products, set stock, and view all users, orders, payments and notifications |

Roles are Keycloak realm roles carried in the JWT. Every service validates the token itself
and enforces these rules; the gateway only routes. Details: [Who can call what](parent/README.md#who-can-call-what).

## Tech stack

- **Backend:** Java 21, Spring Boot 4, Spring Cloud (Config, Netflix Eureka, Gateway), Spring Security (OAuth2 resource server)
- **Frontend:** React, TypeScript, Vite, keycloak-js
- **Identity:** Keycloak (realm imported from `parent/keycloak/realm-export.json`)
- **Database:** PostgreSQL (H2 in tests)
- **Messaging:** ActiveMQ Artemis (JMS topics `orders.placed` and `orders.stock-shortage`)
- **Email (development):** Mailpit
- **Tracing:** Micrometer Tracing + Zipkin
- **Containers:** Docker and Docker Compose
- **API and load testing:** Postman/Newman, Gatling

## Quick start

Prerequisites: Docker Desktop (running). For the storefront, Node.js and npm. Java 21 and
Maven are only needed to build or test outside Docker (the repo includes the Maven wrapper).

```bash
git clone https://github.com/travispotterAZ/CertainlyInStock_AnOnlineStorefront.git
cd CertainlyInStock_AnOnlineStorefront
docker compose -f parent/docker-compose.yml up --build -d --wait
```

The first build takes several minutes. Everything is set up automatically: databases, the
product schema, eight demo products with stock, the Keycloak realm and its test users. Give
Eureka about **90 seconds** after startup before calling the gateway, or it answers 503.

Check it: `docker compose -f parent/docker-compose.yml ps` shows every container healthy
(`db-init` exits with code 0, which is expected), and `http://localhost:8086/actuator/health`
returns `UP`.

Start the storefront in a second terminal:

```bash
cd frontend
npm ci
npm run dev
```

Then open `http://localhost:5173`.

Stop everything with `docker compose -f parent/docker-compose.yml down` (database data is
kept in the `postgres-data` volume). After every `git pull`, keep `--build` so the containers
run the new code.

## URLs and logins

| What | URL | Login |
| --- | --- | --- |
| Storefront | `http://localhost:5173` | Register, or a test user below |
| API gateway (all API calls) | `http://localhost:8086` | Bearer token from Keycloak |
| Keycloak admin console | `http://localhost:8180` | `admin` / `admin` |
| Mailpit inbox | `http://localhost:8025` | none |
| Artemis console | `http://localhost:8161/console` | `artemis` / `artemis` |
| Zipkin | `http://localhost:9411` | none |
| Eureka dashboards | `http://localhost:8761`, `:8762`, `:8763` | none |
| Config Server | `http://localhost:8080/<service>/<profile>`, e.g. `/cart-service/dev` | none |

Test users: `customer@certainlyinstock.local` / `customer1234` (CUSTOMER) and
`admin@certainlyinstock.local` / `admin1234` (ADMIN, CUSTOMER). All credentials here are
development values only.

### Ports

| Container | Host port |
| --- | --- |
| configserver | 8080 |
| auth-service | 8081 |
| user-service | 8082 |
| product-service | 8083 |
| cart-service | 8084 |
| order-service | 8085 |
| api-gateway | 8086 |
| notification-service | 8087 |
| eureka1 / eureka2 / eureka3 | 8761 / 8762 / 8763 |
| keycloak | 8180 |
| mailpit (web / SMTP) | 8025 / 1025 |
| artemis (console / JMS) | 8161 / 61616 |
| zipkin | 9411 |
| PostgreSQL | 5432 |

## Configuration profiles

Config Server serves each service's settings from
`parent/configserver/src/main/resources/config-repo`. The `dev` and `prod` profiles differ
for user-service and cart-service; compare them with:

```bash
curl http://localhost:8080/cart-service/dev
curl http://localhost:8080/cart-service/prod
```

`config-repo` is packaged into the Config Server image, so rebuild it
(`docker compose -f parent/docker-compose.yml build configserver`) after changing those files.

## Testing

| What | How | Docs |
| --- | --- | --- |
| Unit and integration tests | `cd parent && ./mvnw test` (no Docker needed: H2, embedded broker, mocked tokens) | [parent/README.md](parent/README.md) |
| Auth and access rules | `npx newman run postman/CertainlyInStock-Auth.postman_collection.json` | [Postman](parent/README.md#postman) |
| Product CRUD | `postman/CertainlyInStock-Products.postman_collection.json` | [Postman](parent/README.md#postman) |
| Checkout, stock, emails, JMS flows | `npx newman run postman/CertainlyInStock-Orders-JMS.postman_collection.json` | [Postman](parent/README.md#postman) |
| Load and stress tests | `cd parent && ./mvnw -pl gatling-tests gatling:test -Dgatling.simulationClass=simulations.SystemStressTest` | [Stress testing](parent/README.md#stress-testing-gatling) |
| Live JMS demo script | Step-by-step, with Artemis, Mailpit and Zipkin open | [docs/testing-and-jms-demo.md](docs/testing-and-jms-demo.md) |

The Postman collections and Gatling run against the running Docker stack.

## Repository layout

```
README.md                      this file
docs/
  testing-and-jms-demo.md      demo script: start the stack, show the JMS flow and a consumer outage
  token-propagation.md         how the user's JWT travels between services
  plans/                       design and implementation plans kept as a record (auth, gateway, JMS)
frontend/                      React + TypeScript storefront (see frontend/README.md)
parent/                        Maven multi-module backend (see parent/README.md)
  docker-compose.yml           the whole stack
  pom.xml                      parent POM listing every module
  configserver/  eurekaserver/  api-gateway/
  auth-service/  user-service/  product-service/  cart-service/
  order-service/  notification-service/
  gatling-tests/               Gatling simulations
  database/                    SQL run by the db-init container on every start
  keycloak/realm-export.json   Keycloak realm, clients and test users
  artemis/broker.properties    redelivery and dead-letter settings
postman/                       Postman collections (Auth, Products, Orders-JMS)
```

## Documentation

- [parent/README.md](parent/README.md): running the backend with and without Docker, the
  gateway, authentication, every endpoint, the JMS flows, emails, tracing, Gatling and
  troubleshooting.
- [frontend/README.md](frontend/README.md): storefront setup, features and limitations.
- [docs/testing-and-jms-demo.md](docs/testing-and-jms-demo.md): a demo script for the JMS flow.
- [docs/token-propagation.md](docs/token-propagation.md): token propagation between services.
- [docs/plans/](docs/plans/): the plans the auth, gateway and JMS work followed. They record
  decisions made at the time; where they differ from the code, the code and the READMEs are current.
