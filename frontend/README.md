# CertainlyInStock – Storefront Frontend

## Overview

The CertainlyInStock frontend provides a web-based storefront that allows
customers to register, authenticate, browse products, manage their shopping
cart, and preview their order before checkout.

The frontend communicates with the backend microservices through the API
Gateway and integrates with Keycloak for authentication.

## Technologies

- React
- TypeScript
- Vite
- React Router
- Keycloak JS
- CSS

## Features

- Customer registration
- Secure login and logout through Keycloak
- Password reset
- Authenticated customer profile retrieval
- Product catalog with images and prices
- Add products to the shopping cart
- Update product quantities
- Remove individual cart items
- Clear the shopping cart
- Checkout preview with estimated order totals
- Responsive storefront layout

## Prerequisites

- Node.js (developed and tested with version 24.14.0)
- npm
- Docker Desktop and Docker Compose
- Running CertainlyInStock backend services

## 1. Start the Backend

From the `parent` directory, start the complete backend stack:

```sh
docker compose up --build -d
```

The backend automatically initializes the required databases,
applies the database schema, and populates the demonstration product
catalog if the catalog is empty. Existing products and inventory
quantities are preserved.

No manual database initialization or seeding is required.

Allow the backend services to initialize and register with Eureka before
using the frontend.

See `../parent/README.md` for complete backend setup instructions.

## 2. Configure the Frontend

Navigate to the `frontend` directory.

No setup is needed for local development: `npm run dev` loads `.env.development`,
which points at the local Docker stack. To use different values on your machine,
put them in `.env.development.local` (git-ignored), which overrides it.

The default environment configuration is:

```env
VITE_API_BASE_URL=/backend
VITE_KEYCLOAK_URL=http://localhost:8180
VITE_KEYCLOAK_REALM=certainlyinstock
VITE_KEYCLOAK_CLIENT_ID=certainlyinstock-web
```

The Vite development proxy forwards backend requests to the API Gateway
at `http://localhost:8086`.

## 3. Install Dependencies

```sh
npm ci
```

## 4. Start the Frontend

```sh
npm run dev
```

Open the storefront in a web browser:

http://localhost:5173

## 5. Using the Storefront

1. Select Register to create a customer account.
2. Log in using the registered credentials.
3. Navigate to Products to browse the catalog.
4. Add products to the shopping cart.
5. Navigate to Cart to review or modify selected products.
6. Select Proceed to Checkout to preview the order.
7. Log out when finished.

Customers can use the Forgot Password page to request a password reset.
For local development, password reset emails can be accessed through Mailpit:

http://localhost:8025

## 6. Application Architecture

The frontend communicates with backend application services through the
API Gateway.

- Auth Service: registration and password reset.
- User Service: authenticated customer profile retrieval.
- Product Service: product catalog retrieval.
- Cart Service: shopping cart management.
- Order Service: checkout preview.
- Keycloak: authentication and access token management.

Authenticated API requests include a bearer token. Cart ownership is
verified by the backend to prevent unauthorized access to another
customer's shopping cart.

## 7. Build and Validation

Create a production build:

```sh
npm run build
```

Run ESLint:

```sh
npm run lint
```

The generated production files are located in the `dist` directory.

## 8. Current Limitations

- The frontend currently supports checkout preview and estimated order
  totals. Order placement and simulated payment processing are available
  through the backend API but are not yet integrated into the storefront.
- The demonstration product catalog is automatically populated only
  when the existing catalog is empty.
- Production hosting requires appropriate API routing and Keycloak
  configuration. The Vite development proxy is intended for local
  development.

## 9. Stop the Application

Stop the frontend development server using Ctrl+C.

To stop the backend services while preserving the existing containers,
navigate to the `parent` directory and run:

```sh
docker compose stop
```

To restart the existing containers:

```sh
docker compose start
```

Database records are retained in the persistent PostgreSQL volume.

Removing the Keycloak container resets its accounts to the realm file
(registered customers are lost) while their User Service profiles remain in
PostgreSQL. In the `dev` profile a re-created account with the same email is
linked back to its existing profile on first login. Avoid removing containers
or database volumes unless a reset is intended.