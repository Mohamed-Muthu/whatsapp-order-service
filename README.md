# WhatsApp Order Management System

A multi-shop backend that lets customers order on WhatsApp. A customer says "Hi", browses the shop's
menu, fills a cart and checks out in the chat. The shop owner manages products and orders through a
REST API, and the customer gets a WhatsApp message when the order status changes.

**Java 21 · Spring Boot 4 · PostgreSQL · Kafka · Redis · Docker · AWS · GitHub Actions**

## Architecture

```mermaid
flowchart LR
    C[Customer on WhatsApp] <--> M[Meta Cloud API]
    M -->|signed webhook| G[API Gateway, HTTPS]
    O[Shop owner / admin] -->|REST + JWT| G
    G --> A[Spring Boot app<br/>ECS Fargate]
    A --> P[(PostgreSQL<br/>RDS)]
    A --> R[(Redis / Valkey<br/>ElastiCache)]
    A <-->|order-status-changed| K[[Kafka<br/>EC2]]
    A -->|menu, cart, status updates| M
```

## What it does

- **WhatsApp ordering:** menu list, cart with buttons, checkout, and typed orders such as `1 x2, 3 x1`.
- **Multi-shop:** each shop has its own WhatsApp number, products and orders. The shop comes from the
  login token, so an owner can never read another shop's data.
- **Secure logins:** 15-minute JWT access tokens, and refresh tokens that change on every use and are
  stored only as hashes.
- **Safe webhooks:** every message from Meta is checked with HMAC-SHA256 and saved once, so a repeated
  delivery never creates a second order.
- **Status updates through Kafka:** published after the database commit, retried 3 times, then moved to
  a dead-letter topic. A repeated event does not message the customer twice.
- **Redis:** caches menus and limits each customer to 20 messages a minute. If Redis is down, the app
  keeps working from PostgreSQL.
- **Automated delivery:** GitHub Actions runs all tests, then deploys to AWS using OIDC, with no stored
  AWS keys. ECS rolls back a version that keeps crashing.

## Run it locally

You need Docker, with about 4 GB of memory.

```bash
docker compose up -d --build
curl http://localhost:8080/api/health

# Log in as the sample owner (local test values from compose.yaml)
curl -X POST http://localhost:8080/api/auth/login -H "Content-Type: application/json" \
  -d '{"username":"owner","password":"owner-pass-123"}'

# Use the accessToken from the answer
curl -X POST http://localhost:8080/api/products -H "Authorization: Bearer <accessToken>" \
  -H "Content-Type: application/json" -d '{"name":"Coffee","price":40.00,"stock":25}'
```

WhatsApp replies are written to the log by default, so no Meta account is needed. On Windows,
`scripts/send-test-message.ps1` sends a signed test message.

## Main endpoints

| Endpoint | Purpose |
|---|---|
| `POST /api/auth/login`, `/refresh`, `/logout`, `/change-password` | Owner sessions |
| `GET`, `POST /api/products`, `PUT /api/products/{id}` | Manage the menu |
| `GET`, `POST /api/orders`, `PATCH /api/orders/{id}/status` | Manage orders |
| `POST /api/admin/shops`, `PUT /api/admin/shops/{id}/whatsapp` | Add a shop and link its number |
| `GET`, `POST /api/whatsapp/webhook` | Called by Meta |

## Tests

`./mvnw verify` runs 175 tests. The end-to-end ones use real PostgreSQL, Kafka and Redis through
Testcontainers, so Docker must be running.

## Known limits

- An event is lost if the app stops between saving a status and publishing it. A transactional outbox
  would close this gap.
- The AWS setup is started only when needed, to control cost, so there is no permanent live demo.

## More detail

- [AWS design and costs](docs/AWS-PLAN.md)
- [Milestone notes](docs/MILESTONES.md): how it was built, with the reason behind each decision
