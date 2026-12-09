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



# <u>Deploy</u>

## Run the HTTP API demo on a fresh EC2 instance

Build and push the application images from your computer. Then use the `deploy` branch on a bare Amazon Linux 2023 `x86_64` instance to pull those images and run the stack with one Eureka instance. The checkout supplies the Compose files and application configuration.

### 1. Sign in and publish `linux/amd64` images from your computer

Install AWS CLI v2.32.0 or later and have Docker running with Buildx available. Check out and update `deploy` in your local clone. Confirm the selected Region in **AWS Settings → View all projects → Overview → Additional Info → Region**. The commands below use `us-east-2`. Sign in to the project that will own the ECR repositories using an identity with ECR repository creation and image push permissions. [AWS CLI installation](https://docs.aws.amazon.com/cli/latest/userguide/getting-started-install.html) · [AWS CLI sign-in](https://docs.aws.amazon.com/cli/latest/userguide/cli-configure-sign-in.html)

```bash
aws --version
aws login --region us-east-2
aws sts get-caller-identity --region us-east-2
docker buildx version
git switch deploy
git pull --ff-only
```

In the same terminal, set a release tag and log Docker into the private ECR registry. Save the printed registry and tag for the EC2 setup. [Push images to a private ECR repository](https://docs.aws.amazon.com/AmazonECR/latest/userguide/docker-push-ecr-image.html)

```bash
region=us-east-2
project_id=$(aws sts get-caller-identity --region "$region" --query Account --output text)
registry="$project_id.dkr.ecr.$region.amazonaws.com"
image_tag=demo-v1
aws ecr get-login-password --region "$region" |
  docker login --username AWS --password-stdin "$registry"
printf 'Registry: %s\nTag: %s\n' "$registry" "$image_tag"
```

From the local repository root, use the gateway example below for each row in the table. Set `image` and `context` to the values in that row. Create the private repository once for each image. If the repository already exists, proceed to the build command. `--platform linux/amd64` targets the EC2 architecture even when you build on an ARM laptop. These flags publish a single runnable demo image per tag. [Docker Buildx build options](https://docs.docker.com/reference/cli/docker/buildx/build/)

| Image | Build context |
| --- | --- |
| `api-gateway` | `parent/api-gateway` |
| `configserver` | `parent/configserver` |
| `eurekaserver` | `parent/eurekaserver` |
| `auth-service` | `parent/auth-service` |
| `user-service` | `parent/user-service` |
| `product-service` | `parent/product-service` |
| `cart-service` | `parent/cart-service` |
| `order-service` | `parent/order-service` |
| `notification-service` | `parent/notification-service` |

```bash
image=api-gateway
context=parent/api-gateway
aws ecr create-repository --region "$region" --repository-name "certainlyinstock/$image"
docker buildx build --platform linux/amd64 --provenance=false --sbom=false \
  --tag "$registry/certainlyinstock/$image:$image_tag" --push "$context"
```

For an image you already built, inspect its platform first. If it prints `linux/amd64`, tag and push it in place of running the build command. Substitute your local image name and tag for `api-gateway:local`. If it prints `linux/arm64`, rebuild with Buildx as shown above.

```bash
local_image=api-gateway:local
docker image inspect --format '{{.Os}}/{{.Architecture}}' "$local_image"
docker tag "$local_image" "$registry/certainlyinstock/$image:$image_tag"
docker push "$registry/certainlyinstock/$image:$image_tag"
```

Compose pulls the infrastructure images, including PostgreSQL and Keycloak, from their public registries. The React frontend has its own optional `storefront` profile and is outside this HTTP API demo.

### 2. Configure the EC2 instance

In the EC2 console, select `us-east-2` and choose **Instances → Launch instances**. If the instance is already running, check the settings below before connecting.

- Select the standard **Amazon Linux 2023** AMI with the **64-bit (x86)** architecture and an x86 instance type such as `m7i-flex.large`.
- Under **Configure storage**, use an encrypted `gp3` root EBS volume of about 30 GiB for the OS, Docker images, and database files. Keep **Delete on termination** enabled for a disposable demo. An EC2 stop preserves the root volume and Docker data.
- Under **Network settings**, select a public subnet with a route to an internet gateway and enable **Auto-assign public IP**. Keep outbound access for package downloads, GitHub, ECR, and public container registries.
- Create or select an SSH key pair. If creating one for terminal SSH, download the `.pem` file and keep it on your computer.
- In the security group, add a **Custom TCP** rule for port `8086` from **My IP** for your browser or Postman. For terminal SSH, add an **SSH** rule on port `22` from **My IP**. For browser-based EC2 Instance Connect, add a port `22` rule with the AWS-managed source prefix list `com.amazonaws.us-east-2.ec2-instance-connect`. The console identity also needs `ec2-instance-connect:SendSSHPublicKey` and `ec2:DescribeInstances`. [EC2 Instance Connect prerequisites](https://docs.aws.amazon.com/AWSEC2/latest/UserGuide/ec2-instance-connect-tutorial.html)
- Give the instance ECR pull permissions. In IAM, create or reuse a role with **EC2** as its trusted service and attach `AmazonEC2ContainerRegistryPullOnly`. Select it under **Advanced details → IAM instance profile** when launching. For a running instance, use **Actions → Security → Modify IAM role**. If the ECR repositories belong to a different project, their repository policies must also grant your role pull access. [Attach an IAM role to EC2](https://docs.aws.amazon.com/AWSEC2/latest/UserGuide/attach-iam-role.html) · [ECR pull-only permissions](https://docs.aws.amazon.com/aws-managed-policy/latest/reference/AmazonEC2ContainerRegistryPullOnly.html)

### 3. Connect to EC2

For **terminal SSH**, copy the instance's public IPv4 address from the EC2 console. On your computer, substitute that address and your key path below.

```bash
chmod 400 ~/path/to/demo-key.pem
ssh -i ~/path/to/demo-key.pem ec2-user@203.0.113.10
```

For the **EC2 console terminal**, select the instance under **Instances → Connect → EC2 Instance Connect**, choose **Connect using a Public IP**, use `ec2-user` as the username, and choose **Connect**. [Connect using the EC2 console](https://docs.aws.amazon.com/AWSEC2/latest/UserGuide/ec2-instance-connect-methods.html#connect-linux-inst-eic-console)

### 4. Install Docker, Compose, and AWS CLI on EC2

On EC2, install Docker Engine and the tools used below. Sign out and reconnect using your chosen method so the `docker` group membership takes effect. [Docker on Amazon Linux 2023](https://docs.aws.amazon.com/serverless-application-model/latest/developerguide/install-docker.html)

```bash
sudo dnf install -y docker git openssl unzip
sudo systemctl enable --now docker
sudo usermod -aG docker ec2-user
exit
```

After reconnecting as `ec2-user`, install the Docker Compose plugin for this user. The EC2 override requires Compose `2.24.4` or later. [Install the Compose plugin manually](https://docs.docker.com/compose/install/linux/#install-the-plugin-manually)

```bash
mkdir -p "$HOME/.docker/cli-plugins"
curl -fL https://github.com/docker/compose/releases/download/v2.40.3/docker-compose-linux-x86_64 \
  -o "$HOME/.docker/cli-plugins/docker-compose"
chmod +x "$HOME/.docker/cli-plugins/docker-compose"
docker compose version
docker ps
aws --version
```

If the AWS CLI is missing, is version 1, or is older than `2.32.0` and you need browser sign-in, install or update CLI v2 on EC2. [AWS CLI installation](https://docs.aws.amazon.com/cli/latest/userguide/getting-started-install.html)

```bash
(
  set -e
  cd "$(mktemp -d)"
  curl -fL https://awscli.amazonaws.com/awscli-exe-linux-x86_64.zip -o awscliv2.zip
  unzip -q awscliv2.zip
  if [ -x /usr/local/bin/aws ]; then
    sudo ./aws/install --update
  else
    sudo ./aws/install
  fi
)
hash -r
aws --version
```

On EC2, run `aws sts get-caller-identity --region us-east-2` to confirm that the CLI can use the instance role. If you are using your own AWS identity for this SSH session, run the commands below, open the URL on your computer, and paste the authorization code into the SSH terminal. That identity needs ECR pull permissions. Your computer's AWS CLI sign-in and the EC2 shell use separate credentials. [AWS CLI sign-in on a remote host](https://docs.aws.amazon.com/cli/latest/reference/login/)

```bash
aws login --remote --region us-east-2
aws sts get-caller-identity --region us-east-2
```

### 5. Check out the repo and create the demo configuration

Run the following on EC2 as `ec2-user`. If you already cloned the repo into your home directory, enter it and run `git switch deploy` and `git pull --ff-only`. If GitHub prompts you for authentication, use a GitHub identity with read access. Keep the checkout and Compose commands under the same Linux user so Compose can read the config files and use that user's Docker login.

```bash
cd "$HOME"
git clone --branch deploy https://github.com/travispotterAZ/CertainlyInStock_AnOnlineStorefront.git
cd CertainlyInStock_AnOnlineStorefront
```

From the repository root, run the following once. Enter the instance's public IPv4 address and the registry and tag printed when you published the images. Compose uses the public address in the Keycloak issuer URL and the full notification image reference to select the image you published. Keep `parent/.env.ec2` for later deployments and edit the values if the IP address, registry, or tag changes. This Git-ignored file contains the generated demo credentials.

```bash
(
  set -eC
  umask 077
  read -r -p 'EC2 public IPv4 address: ' ec2_public_ip
  read -r -p 'ECR registry hostname: ' ecr_registry
  read -r -p 'ECR image tag: ' ecr_image_tag
  test -n "$ec2_public_ip" && test -n "$ecr_registry" && test -n "$ecr_image_tag" || exit 1
  keycloak_admin_password=$(openssl rand -hex 24)
  keycloak_client_secret=$(openssl rand -hex 32)
  demo_admin_password=$(openssl rand -hex 24)
  demo_customer_password=$(openssl rand -hex 24)
  cat > parent/.env.ec2 <<EOF
EC2_PUBLIC_IP=$ec2_public_ip
ECR_REGISTRY=$ecr_registry
ECR_IMAGE_TAG=$ecr_image_tag
ECR_NOTIFICATION_IMAGE=$ecr_registry/certainlyinstock/notification-service:$ecr_image_tag
KEYCLOAK_ADMIN_PASSWORD=$keycloak_admin_password
KEYCLOAK_CLIENT_SECRET=$keycloak_client_secret
DEMO_ADMIN_PASSWORD=$demo_admin_password
DEMO_CUSTOMER_PASSWORD=$demo_customer_password
EOF
)
```

### 6. Pull the images and start the containers

Run these commands from the repository root as `ec2-user`. They log Docker into ECR, pull the images, and start Keycloak and the gateway before bringing up the rest of the stack. Use the same Linux user for Docker login and Compose. [Amazon ECR private registry authentication](https://docs.aws.amazon.com/AmazonECR/latest/userguide/registry_auth.html)

```bash
compose_ec2() {
  docker compose --env-file parent/.env.ec2 \
    -f parent/docker-compose.yml -f parent/docker-compose.ec2.yml "$@"
}

registry=$(sed -n 's/^ECR_REGISTRY=//p' parent/.env.ec2)
compose_ec2 config --quiet &&
  (set -o pipefail
   aws ecr get-login-password --region us-east-2 |
     docker login --username AWS --password-stdin "$registry") &&
  compose_ec2 pull &&
  compose_ec2 up -d --no-build --wait api-gateway &&
  compose_ec2 up -d --no-build --wait --remove-orphans
```

Run `compose_ec2 ps` to see the service status, or `compose_ec2 logs --tail=100 api-gateway keycloak` if startup fails. If Docker reports `unknown flag: --env-file`, verify `docker compose version` in the same session. If it cannot read the Compose files or `.env.ec2`, verify that your checkout is under your home directory and that `ec2-user` can read those files.

### 7. Verify the gateway

On EC2, run `curl --fail http://127.0.0.1:8086/actuator/health`. From your computer, replace `203.0.113.10` with your instance's public IPv4 address and open `http://203.0.113.10:8086/certainlyinstock/product-service/products` in your browser or Postman. If the local health check succeeds but the public request times out, check the public IPv4 address and the security group's inbound rule for TCP `8086`.

For the Postman collections, set `gatewayUrl` to `http://203.0.113.10:8086` and `keycloakUrl` to `http://203.0.113.10:8086/keycloak`, substituting the same address. Use the generated demo passwords in `parent/.env.ec2` for authenticated requests. HTTP sends credentials and tokens in plaintext, so use demo credentials only.