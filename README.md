# Cloud-Native Store — Project Setup

## Overview
A modular e-commerce system built with a microservices architecture for SFWE 410/510. The system demonstrates bounded-context decomposition, containerized deployment, inter-service communication, and (in later phases) security and messaging.

## User Types

| Role | Capabilities |
|---|---|
| **Customer** | Sign up / log in, browse and search the catalog, manage cart, checkout, view own order history and status |
| **Admin** | All customer capabilities, plus: create/update/delete products, manage stock levels, view all orders across customers |

Role is established at signup/login (Auth/Account Service) and carried in the JWT; each service authorizes requests based on that role (e.g., only Admins can hit the catalog's write endpoints or view all orders).

## Services

| Service | Responsibility |
|---|---|
| **Config Server** | Centralized configuration for all services; maintains `dev` and `prod` profiles |
| **Auth/Account Service** | Signup, login, session/JWT issuance, user profile management, role (Customer/Admin) |
| **Product Catalog & Inventory Service** | Product listing, search/filter, product details, stock levels, and catalog administration |
| **Cart Service** | Add/remove items, view cart (per-user or per-session) |
| **Payment/Order Service** | Checkout flow, order history, order status, payment processing |
| **Notification Service** | Sends order confirmation emails / subscription notifications |

## Architecture

```
                      ┌─────────────────┐
                      │  Config Server   │
                      │ (dev / prod)     │
                      └────────▲─────────┘
                               │
                     ┌─────────┴─────────┐
                     │      Gateway       │  (Phase 2+)
                     └─────────▲─────────┘
                               │
   ┌───────────┬───────────────┼───────────────┬─────────────┐
   │           │               │               │             │
┌──▼───┐   ┌───▼──────┐   ┌────▼─────┐   ┌─────▼──────┐  ┌───▼───────────┐
│ Auth │   │ Catalog  │   │  Cart    │   │  Payment/  │  │ Notification  │
│      │   │+Inventory│   │ Service  │   │  Order     │  │ Service       │
└──┬───┘   └────┬─────┘   └────┬─────┘   └─────┬──────┘  └───────▲───────┘
   │            │              │               │                 │
   │            │              │               └─── order event ─┘
   ▼            ▼              ▼               ▼            (Phase 3: JMS/queue)
 [DB]         [DB]           [DB]             [DB]
```

Each service has its own 3-layer stack: **Controller (REST) → Service → Repository → Entity (relational DB)**, and its own database — no shared database access between services.

## Phase 1 Deliverables Checklist
- [ ] 3-layer stack (entity, repository, service) for each microservice
- [ ] CRUD REST controllers per service
- [ ] Config server with `dev` and `prod` profiles
- [ ] Dockerfile per service + docker-compose for full-stack local run
- [ ] Postman workspace covering all service endpoints
- [ ] Video: theme, canonical model/bounded context, deployment sketch, prototype demo, Docker/profile demo
- [ ] README to deploy and run the system (this doc, expanded with real commands)
- [ ] Submit as `LastnameFirstname_Phase1_Component` (e.g. `PotterTravis_Phase1_Presentation.mp4`)

## Tech Stack
- **Language/Framework:** Java + Spring Boot (Spring Cloud Config now; Eureka + Gateway added in Phase 2)
- **Database:** PostgreSQL (one schema/instance per service) or H2 for local dev
- **Containerization:** Docker + Docker Compose
- **API Testing:** Postman
- **Messaging (Phase 3):** ActiveMQ Artemis (JMS topics `orders.placed` and `orders.stock-shortage`)
- **Email (dev):** Mailpit
- **Tracing (Phase 3):** Zipkin

## Prerequisites

Before running the application, make sure the following are installed:

- Docker Desktop
- Docker Compose
- Java 21
- Maven

Docker Desktop must be running before starting the application.

## Local Setup

1. Clone the repository:

   ```bash
   git clone https://github.com/travispotterAZ/CertainlyInStock_AnOnlineStorefront.git
   ```

2. Navigate to the repository root:

   ```bash
   cd CertainlyInStock_AnOnlineStorefront
   ```

3. Make sure Docker Desktop is running.

4. Build and start the application:

   ```bash
   docker compose -f parent/docker-compose.yml up --build -d --wait
   ```

5. Verify that the containers are running:

   ```bash
   docker compose -f parent/docker-compose.yml ps
   ```

6. When finished, stop the containers:

   ```bash
   docker compose -f parent/docker-compose.yml down
   ```

Full instructions (authentication, every endpoint, the JMS order flow, emails, tracing and the
Postman collections) are in [`parent/README.md`](parent/README.md).

## Deploy the HTTP API demo to EC2

On the instance, check out `deploy` and run the following from the repository root with Docker
Engine, Compose 2.24.4 or newer, AWS CLI, and OpenSSL. Substitute the instance's public IPv4 address.
Create `parent/.env.ec2` once and keep it for later deployments. The EC2 override pulls prebuilt
application images from Amazon ECR in `us-east-2`. It defaults to `v1` and pins the runnable
notification-service image by digest. To deploy another release, set `ECR_IMAGE_TAG` and the
full `ECR_NOTIFICATION_IMAGE` reference in `parent/.env.ec2`. The Git checkout supplies the
Compose files, Keycloak realm, database setup, and the configuration served by Config Server.

```sh
ec2_public_ip=203.0.113.10
(
  umask 077
  set -C
  cat > parent/.env.ec2 <<EOF
EC2_PUBLIC_IP=$ec2_public_ip
KEYCLOAK_ADMIN_PASSWORD=$(openssl rand -hex 24)
KEYCLOAK_CLIENT_SECRET=$(openssl rand -hex 32)
DEMO_ADMIN_PASSWORD=$(openssl rand -hex 24)
DEMO_CUSTOMER_PASSWORD=$(openssl rand -hex 24)
EOF
)
```

Authenticate Docker to the registry using AWS credentials with ECR pull permissions.
Use the same Docker user for login and Compose. [Amazon ECR private registry authentication](https://docs.aws.amazon.com/AmazonECR/latest/userguide/registry_auth.html)

```sh
aws ecr get-login-password --region us-east-2 |
  docker login --username AWS --password-stdin 994354357190.dkr.ecr.us-east-2.amazonaws.com

compose_ec2() {
  docker compose --env-file parent/.env.ec2 \
    -f parent/docker-compose.yml -f parent/docker-compose.ec2.yml "$@"
}

compose_ec2 pull
compose_ec2 up -d --no-build --wait api-gateway
compose_ec2 up -d --no-build --wait --remove-orphans
```

The first `up` gives Keycloak and the gateway time to start before Compose launches the rest
of the API stack. The EC2 override publishes only the API gateway on TCP `8086`. Your browser
or Postman connects to `http://EC2_PUBLIC_IP:8086` when the instance security group allows
inbound TCP `8086` from your client. HTTP sends credentials and tokens in plaintext, so use
the generated demo credentials for these requests.

Open `http://EC2_PUBLIC_IP:8086/certainlyinstock/product-service/products` in a browser to see
the catalog response. For the Postman collections, set `gatewayUrl` to
`http://EC2_PUBLIC_IP:8086`, `keycloakUrl` to `http://EC2_PUBLIC_IP:8086/keycloak`, and
`adminPassword` and `customerPassword` to the matching values in `parent/.env.ec2`. The gateway
forwards the Keycloak token request for this realm. Keycloak administration, Mailpit, and the
Artemis console stay on the instance's loopback interface.

Use the base Compose file for the React storefront on localhost. The browser's Keycloak
adapter requires a secure context for storefront login on an external address.

## Service Ports

| Service | Port |
| --- | --- |
| Config Server | 8080 |
| Auth Service | 8081 |
| User Service | 8082 |
| Product Service | 8083 |
| Cart Service | 8084 |
| Payment/Order Service | 8085 |
| API Gateway (single entry point) | 8086 |
| Notification Service | 8087 |
| Eureka | 8761 |
| Storefront | 3000 |
| Keycloak | 8180 |
| Mailpit (inbox UI / SMTP) | 8025 / 1025 |
| ActiveMQ Artemis (console / JMS) | 8161 / 61616 |
| Zipkin | 9411 |
| PostgreSQL | 5432 |

## Configuration Profiles

Spring Cloud Config provides centralized configuration for the
microservices.

Two environment profiles are maintained:

- `dev` - development configuration
- `prod` - production configuration

For example, the Cart Service configuration can be verified through
the Config Server:

    curl http://localhost:8080/cart-service/dev

    curl http://localhost:8080/cart-service/prod

## Repo Structure (suggested)
```
/config-server
/auth-service
/catalog-service        (includes inventory)
/cart-service
/payment-service
/notification-service
/postman
docker-compose.yml
README.md
```

## Looking Ahead
- **Phase 2:** Auth/Account becomes the identity provider issuing the bearer JWT (carrying the Customer/Admin role); Gateway fronts all services and handles auth + service discovery (Eureka/Consul); add a Gatling stress test.
- **Phase 3:** Notification Service consumes an "order placed" event off a queue (JMS) rather than being called synchronously — the natural home for the messaging requirement. Deploy to Heroku/AWS; add tracing (e.g., Zipkin/Jaeger) visualized against the stress test.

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
