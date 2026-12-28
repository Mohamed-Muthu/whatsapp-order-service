# Project A on AWS: the plan

On your computer, `compose.yaml` runs four containers. On AWS, each one is
replaced by a **managed service**: AWS installs it, patches it, backs it up and
restarts it, so we only look after our own code.

| On your computer (compose.yaml) | On AWS | Why this service |
|---|---|---|
| `app` container | **Amazon ECR** (stores the image) + **Amazon ECS on Fargate** (runs it) | Fargate runs containers without us managing servers. Same Docker image as on your computer. |
| `postgres` | **Amazon RDS for PostgreSQL 17** | Automatic backups, updates and restore to any minute. Same PostgreSQL, so Flyway and JPA work unchanged. |
| `redis` | **Amazon ElastiCache Serverless for Valkey** | Valkey is the open-source Redis copy that AWS recommends. It speaks the same protocol, so our Spring Redis code works unchanged. Serverless is the cheapest option for a small cache. |
| `kafka` | **Kafka on one small EC2 server of our own** (t4g.small, Milestone 19) | Amazon MSK is not available on the Free plan (paid plan only), so we run the same `apache/kafka` image we use locally. The server can be stopped and started, keeping its data. |
| Passwords in `compose.yaml` | **AWS Secrets Manager** | Secrets never sit in code or files; ECS hands them to the app as environment variables. |
| `http://localhost:8080` | **API Gateway HTTP API** (its own `https://....execute-api.ap-south-1.amazonaws.com` address) + **VPC link** + **Cloud Map** (Milestone 20) | Meta only sends webhooks to an HTTPS address. API Gateway gives one with a valid certificate without buying a domain, and costs per request instead of per hour. A load balancer would cost about $0.04 an hour more and still needs a domain for HTTPS. |
| `docker compose logs app` | **Amazon CloudWatch Logs** | The app's log, searchable, from every copy. |

## The network

We use the **default VPC** that every AWS account already has. A custom network with
private subnets needs a "NAT gateway" for the app to reach the internet (Meta's API),
and that alone costs about $40 a month, which would eat the credits. Instead,
**security groups** do the protecting:

```
Internet --HTTPS--> API Gateway --VPC link [order-link-sg]   (Milestone 20)
                         |  port 8080 only
                         v
                  app  [order-app-sg]
                    |       |       |
                    v       v       v
                  RDS    Valkey   Kafka  [order-data-sg: only order-app-sg may connect]
```

The database and cache have no public address at all ("not publicly accessible"),
and their security group only lets in the app. Nothing on the internet can reach them.
On a paid account with real traffic, moving them to private subnets is a good next step.

## How the app knows it is on AWS

The ECS task sets `SPRING_PROFILES_ACTIVE=aws`. That switches on
`application-aws.properties` and `ProductionSafetyCheck` (Milestone 16):

- every connection setting (`DB_URL`, `KAFKA_BOOTSTRAP_SERVERS`, `REDIS_HOST` ...) must be set, with no local default
- secrets must not be the local test values, and must be at least 12 characters
- Redis uses an encrypted connection (ElastiCache requires it)
- WhatsApp messages are really sent

## The steps (one milestone each)

| Milestone | Step | You can check it by |
|---|---|---|
| **16** | Image in **ECR** (this milestone) | `aws ecr describe-images` lists your image |
| 17 | *(not AWS)* Safer logins: change password, stay logged in | See [MILESTONES.md](MILESTONES.md) |
| 18 | **Security groups + Secrets Manager + RDS + ElastiCache** | `scripts\aws\status.ps1` shows everything "available" |
| 19 | **Kafka** on a small EC2 server (MSK is paid plan only) | `6-kafka-check.ps1` writes and reads a test message |
| 20 | **ECS on Fargate + API Gateway (HTTPS)** + start-all / stop-all | `8-app-check.ps1` says `CHECK RESULT: PASS` |
| 21 | Point **Meta's webhook** at AWS (test number) | `10-meta-check.ps1`: a real WhatsApp "Hi" gets the menu |
| 22 | *(app)* A cart on WhatsApp: list menu, add more, checkout | See [MILESTONES.md](MILESTONES.md) |
| 23 | Deploy updates automatically (GitHub Actions) | A push builds and deploys a new version |

## Costs on the Free plan ($100 credits, Mumbai, December 2026, approximate)

| Piece | Per hour | Per month if never switched off |
|---|---|---|
| RDS db.t4g.micro | about $0.021 | about $15 |
| RDS 20 GB disk (also while the database is stopped) | about $0.004 | about $2.70 |
| ElastiCache Serverless Valkey (minimum 100 MB) | about $0.009 | about $6.50 |
| Secrets Manager, 1 secret | | $0.40 |
| Security groups, default VPC | free | free |
| **Milestone 18 total** | **about $0.035** | **about $25** |
| Kafka server t4g.small (Milestone 19; t3.small fallback: $0.022) | about $0.011 | about $8 |
| Its public address (only while running) | $0.005 | about $3.60 |
| Its 8 GB disk (also while stopped) | about $0.001 | about $0.75 |
| **Milestone 19 adds** | **about $0.017 running, $0.001 stopped** | **about $12** |

| App on Fargate, 0.5 vCPU + 1 GB, x86 (Milestone 20) | about $0.026 | about $19 |
| Its public address (only while running) | $0.005 | about $3.60 |
| API Gateway | $1.05 per million requests | pennies |
| Cloud Map address book (a private DNS zone) | | about $0.50 |
| App log (7 days) and images in ECR | | a few cents |
| **Milestone 20 adds** | **about $0.031 running, nearly $0 stopped** | **about $23** |
| **Everything running** | **about $0.08** (t3.small Kafka: $0.09) | **about $60** |
| **Everything stopped** (`stop-all.ps1`) | **about $0.006** | **about $4.50** |

Running day and night, everything would use up $100 in under 2 months, and the Free plan
**closes the account** when the credits are gone (with 90 days to upgrade before the data is
deleted). Practising 3 hours costs about $0.25; $100 is about 1,200 running hours.

**So the rule is: when you stop practising, run `stop-all.ps1`.** `start-all.ps1` brings it all
back (about 10 minutes). What they do:

| Piece | stop-all | While stopped |
|---|---|---|
| App | set to 0 copies | Costs nothing. Comes back with the newest settings. |
| Kafka server | stopped | Pays only its disk; stays stopped until you start it; keeps its data. |
| Database | stopped | Pays only its disk. **AWS starts it again by itself after 7 days**, so run stop-all again then. |
| Cache | deleted | Can't be stopped. It holds only copies; start-all makes a new one and saves its new address. |
| Secret, firewalls, https address, VPC link, address book, images | kept | Together under $1 a month. |

Or delete everything with `delete-all.ps1`.

## Later, with your own domain

The `execute-api` address works for Meta and for an iPhone app, but it is long and changes if the
API is deleted and made again. With your own domain (about $10 to $15 a year), the steps are:
a free **ACM certificate** for e.g. `api.yourshop.com`, an API Gateway **custom domain name**
using it, and one DNS record (CNAME) at your domain seller. Nothing else changes: same app, same
scripts; only the address you give Meta and the iPhone app. Free domain services are not worth it
for this: they can be taken back, and some are blocked by Meta and app stores.

Watch the credits at https://settings.aws.com/billing (they update about once a day).
Prices change: check them with the AWS Pricing Calculator (calculator.aws) for your region.
