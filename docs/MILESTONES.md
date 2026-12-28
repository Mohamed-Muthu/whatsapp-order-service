# Milestone notes: how this project was built, step by step

Milestone 1 goal: **a Spring Boot app that starts and answers one request.**
Nothing about orders yet. We first prove the foundation works.

## What you need on your computer

- **Java 21** (check with `java -version`). If missing, install "Temurin 21" from adoptium.net.
- **Docker Desktop** (from milestone 3), running in the background. Check with `docker ps`.
  From Milestone 14 it runs four containers (PostgreSQL, Kafka, Redis, the app), so give Docker Desktop at least 4 GB of memory.
- You do **not** need to install Maven. The `mvnw` script downloads the right Maven for you.

## Try it (3 steps)

Open a terminal in this folder, then:

1. Run the tests:
   - Mac/Linux: `./mvnw test`
   - Windows: `mvnw.cmd test`

   You should see `Tests run: 1, Failures: 0, Errors: 0` and `BUILD SUCCESS`.

2. Start the app:
   - Mac/Linux: `./mvnw spring-boot:run`
   - Windows: `mvnw.cmd spring-boot:run`

   Wait for the line `Started OrderServiceApplication`.

3. Open http://localhost:8080/api/health in your browser. You should see:

   ```json
   {"status":"UP","service":"order-service","timestamp":"2026-12-21T08:12:14Z"}
   ```

Stop the app with `Ctrl + C`.

## The files, and why each exists

| File | What it does |
|---|---|
| `pom.xml` | The build recipe: Java version, Spring Boot version, libraries. |
| `mvnw`, `mvnw.cmd`, `.mvn/` | Maven wrapper, so everyone builds with the same Maven version. |
| `src/main/java/.../OrderServiceApplication.java` | The `main` method that starts Spring Boot. |
| `src/main/java/.../health/HealthController.java` | Handles `GET /api/health`. |
| `src/main/java/.../health/HealthResponse.java` | The shape of the JSON it returns. |
| `src/main/resources/application.properties` | Settings such as the port (8080). |
| `src/test/java/.../health/HealthControllerTest.java` | An automated test for the endpoint. |

## Design decisions (the "why")

1. **Maven, not Gradle.** Both work. Maven uses a fixed XML format, so there is less to learn and most Spring tutorials use it.
2. **Spring Boot 4.2.1 with the `spring-boot-starter-parent`.** The parent picks matching versions of every Spring library, so we never fight version conflicts.
3. **Only the web starter for now.** We will add PostgreSQL, JPA, Kafka, Redis and JWT one at a time in later milestones. Adding them now would make the app fail to start until each is configured, and it would be hard to tell what broke.
4. **A health endpoint first.** It is the smallest proof that the server, routing and JSON all work. Later, AWS and Docker will also call it to check the app is alive.
5. **Packages by feature (`health/`, later `order/`).** Each feature keeps its controller, service and data together, which is easier to find than one big `controllers/` folder.
6. **A Java `record` for the response.** One line gives an immutable data class. Immutable objects are safer because nothing can change them by accident.
7. **`@WebMvcTest` for the test.** It loads only the web layer, so it runs in about a second. Fast tests mean you run them often.
8. **URLs start with `/api`.** This keeps API routes separate from anything else we serve later, like a dashboard page.

## Milestone 2: create and read orders

Goal: **create an order and read it back.** Orders are kept in memory for now,
so they disappear when the app stops. Milestone 3 fixes that with PostgreSQL.

### Try it

Start the app (`./mvnw spring-boot:run`), then in a second terminal:

These are for **Windows cmd** (Command Prompt). Each command is one line.
Inside the JSON, every `"` is written as `\"`.

```bat
:: Create an order -> 201 Created, Location: /api/orders/1
curl -i -X POST http://localhost:8080/api/orders -H "Content-Type: application/json" -d "{\"customerName\":\"Ravi\",\"customerPhone\":\"+919800000001\",\"items\":[{\"productName\":\"Linen shirt\",\"quantity\":2,\"unitPrice\":1499.00},{\"productName\":\"Belt\",\"quantity\":1,\"unitPrice\":599.50}]}"

:: Read it back -> 200 OK, "total":3597.50, "status":"NEW"
curl http://localhost:8080/api/orders/1

:: An id that does not exist -> 404 Not Found
curl -i http://localhost:8080/api/orders/99
```

The same commands also work on Mac/Linux.

### New files (in `order/`)

| File | What it does |
|---|---|
| `Order.java` | The order: id, customer, items, total, status, time. |
| `OrderItem.java` | One line: product, quantity, unit price. |
| `OrderStatus.java` | The allowed statuses: NEW, CONFIRMED, DELIVERED, CANCELLED. |
| `CreateOrderRequest.java` | What a client may send, with validation rules. |
| `OrderRepository.java` | Saves and finds orders (in memory for now). |
| `OrderService.java` | Business rules: build the order and calculate the total. |
| `OrderController.java` | The two HTTP endpoints. |
| `OrderNotFoundException.java` | Turns "no such order" into a 404. |
| `ClockConfig.java` | One shared clock, so tests can freeze time. |

### Design decisions (the "why")

1. **Three layers: controller, service, repository.** The controller handles HTTP, the service holds the rules, and the repository stores data. Later, WhatsApp messages will call the same service without HTTP, and PostgreSQL will replace the repository without touching the other two.
2. **A separate request class (`CreateOrderRequest`).** The client can only send customer and items. It cannot set the id, status, price total or time, so nobody can create an order that is already "DELIVERED" or has a fake total.
3. **The server calculates the total.** Never trust a total from the client, because anyone could send a lower one.
4. **`BigDecimal` for money, not `double`.** `double` cannot store values like 0.1 exactly, so sums drift (2998.0000000001). `BigDecimal` is exact.
5. **An `enum` for status.** Only real statuses can exist, so a typo can never be saved.
6. **Validation with `@Valid`.** An empty item list, a blank name or a zero quantity gets `400 Bad Request` before our code runs.
7. **Correct HTTP codes.** `201 Created` plus a `Location` header for a new order, `404` for a missing one. Apps (like the future iOS app) rely on these codes.
8. **In-memory store first.** It lets us test the API shape today without setting up a database. Because only `save` and `findById` are used, swapping in PostgreSQL is a small change.
9. **Injected `Clock`.** `Instant.now()` changes every run, which makes tests flaky. With a fixed clock, the test knows the exact time.
10. **Two kinds of tests.** `OrderServiceTest` is a plain JUnit test with no Spring, so it is very fast and checks the rules (total, status, 404). `OrderControllerTest` uses Mockito to fake the service and checks only HTTP: status codes, JSON and validation.

Test count now: **8 tests, all passing** (1 health, 3 service, 4 controller).

## Milestone 3: save orders in PostgreSQL

Goal: **orders survive a restart.** The in-memory map is replaced by a real
PostgreSQL database, running in Docker on your computer.

### Try it

1. Start the database: `docker compose up -d`
   (check it is running with `docker compose ps`, it should say `healthy`)
2. Run the tests: `mvnw test` (Windows cmd) or `./mvnw test` (Mac/Linux). You should see 9 tests pass.
   One of them starts its own throwaway PostgreSQL in Docker, so the first run
   takes a minute while Docker downloads the image.
3. Start the app: `mvnw spring-boot:run` (Windows cmd) or `./mvnw spring-boot:run`
4. Create an order with the `curl` command from Milestone 2.
5. Stop the app (`Ctrl + C`), start it again, then run
   `curl http://localhost:8080/api/orders/1`. **The order is still there.**
6. Optional: look inside the database:
   `docker compose exec postgres psql -U orders -d orders -c "select * from orders;"`

When you are finished: `docker compose down` stops the database but keeps the
data. `docker compose down -v` also deletes the data.

### What changed

| File | Change |
|---|---|
| `pom.xml` | Added JPA, the PostgreSQL driver and Testcontainers (for tests). |
| `compose.yaml` | New. Describes the PostgreSQL container. |
| `application.properties` | Database address, user and password, read from environment variables with local defaults. |
| `Order.java` | Now an `@Entity` class mapped to the `orders` table. |
| `OrderItem.java` | Now `@Embeddable`, stored in the `order_items` table. |
| `OrderRepository.java` | Now just an interface extending `JpaRepository`. Spring writes the code. |
| `OrderService.java` | Adds `@Transactional`. The database creates the id. |
| `OrderServiceTest.java` | Uses a Mockito mock of the repository. |
| `OrderRepositoryTest.java` | New. Saves and reloads an order in real PostgreSQL. |

### Design decisions (the "why")

1. **PostgreSQL in Docker, not installed directly.** One command starts the exact same version on any computer, and removing it leaves nothing behind. On AWS we will use the same PostgreSQL version (RDS).
2. **JPA with Spring Data.** We describe the tables with annotations on Java classes and get `save`, `findById` and more for free, instead of writing SQL by hand.
3. **Order is a class, not a record any more.** JPA must create an empty object and fill it in, which records do not allow. It still has no setters, so code cannot change fields freely.
4. **Table name `orders`.** `ORDER` is a reserved SQL word (`ORDER BY`), so a table called `order` causes errors.
5. **The database creates the id (`IDENTITY`).** When we run two copies of the app on AWS, they can never give out the same id.
6. **Items stored as `@Embeddable` in `order_items`.** An item only exists inside its order, so it does not need its own id or repository.
7. **Status stored as text (`EnumType.STRING`).** The row says `NEW`, not `0`, so it stays correct if we reorder the enum.
8. **`@Transactional` on the service.** An order and its items are saved together or not at all.
9. **Passwords from environment variables.** `${DB_PASSWORD:orders}` uses the local default now, but on AWS the real password comes from the environment and never sits in the code.
10. **`ddl-auto=update` for now.** Hibernate creates the tables for us, which keeps this step small. It can't safely rename or remove columns, so before production we switch to Flyway migrations.
11. **`open-in-view=false`.** The database connection closes when the service finishes, so the web layer can't run hidden extra queries.
12. **Testcontainers for the database test, Mockito for the service test.** The repository test uses a real PostgreSQL, not a fake one like H2, so "works in tests" means "works in production". The service test stays fast with a mock.

Test count now: **9 tests, all passing** (1 health, 3 service, 4 controller, 1 repository).

## Milestone 4: list orders and change their status

Goal: **the shop owner can see all orders and move them along**
(NEW, then CONFIRMED, then DELIVERED, or CANCELLED).

### The status rules

```
NEW ──> CONFIRMED ──> DELIVERED
 │          │
 └──────────┴──> CANCELLED
```

DELIVERED and CANCELLED are final. Any other move gets **409 Conflict**.

### Try it (Windows cmd, one line each)

Start the database (`docker compose up -d`) and the app (`mvnw spring-boot:run`), then:

```bat
:: Create two orders
curl -X POST http://localhost:8080/api/orders -H "Content-Type: application/json" -d "{\"customerName\":\"Ravi\",\"customerPhone\":\"+919800000001\",\"items\":[{\"productName\":\"Linen shirt\",\"quantity\":2,\"unitPrice\":1499.00}]}"
curl -X POST http://localhost:8080/api/orders -H "Content-Type: application/json" -d "{\"customerName\":\"Priya\",\"customerPhone\":\"+919800000002\",\"items\":[{\"productName\":\"Belt\",\"quantity\":1,\"unitPrice\":599.50}]}"

:: List orders, newest first (Priya first)
curl "http://localhost:8080/api/orders?page=0&size=20"

:: Confirm, then deliver order 1
curl -X PATCH http://localhost:8080/api/orders/1/status -H "Content-Type: application/json" -d "{\"status\":\"CONFIRMED\"}"
curl -X PATCH http://localhost:8080/api/orders/1/status -H "Content-Type: application/json" -d "{\"status\":\"DELIVERED\"}"

:: Try to cancel a delivered order -> 409 with a clear message
curl -X PATCH http://localhost:8080/api/orders/1/status -H "Content-Type: application/json" -d "{\"status\":\"CANCELLED\"}"
```

Notes for cmd:
- Put the list URL in `"quotes"`, because `&` means "run another command" in cmd.
- Order ids depend on what is already in your database. If you created orders in
  Milestone 3, use the ids that the create command prints.

The last command answers:
`{"detail":"Cannot change order status from DELIVERED to CANCELLED","status":409,"title":"Conflict"}`

### What changed

| File | Change |
|---|---|
| `OrderStatus.java` | Holds the rules: which status may follow which. |
| `Order.java` | New `changeStatus()` that checks the rules. Still no setters. |
| `UpdateStatusRequest.java` | New. The body `{"status":"CONFIRMED"}`. |
| `InvalidStatusChangeException.java` | New. Means "that move breaks the rules". |
| `OrderService.java` | New `list()` and `changeStatus()`. |
| `OrderController.java` | New `GET /api/orders` and `PATCH /api/orders/{id}/status`. |
| `common/PageResponse.java` | New. Our own JSON shape for a page of results. |
| `common/GlobalExceptionHandler.java` | New. Turns errors into clear JSON in one place. |
| `application.properties` | Batch loading of items, standard error format. |

### Design decisions (the "why")

1. **The rules live in `OrderStatus` and `Order`, not in the controller.** The REST API, WhatsApp and the iOS app will all change orders, and they must follow the same rules. If the rules lived in the controller, the WhatsApp code could skip them.
2. **No `setStatus()`.** The only way to change the status is `changeStatus()`, which checks the rules first. So the code can never put an order in an impossible state.
3. **`PATCH /orders/{id}/status`, not `PUT /orders/{id}`.** PUT means "replace the whole order". We only change one field, and the separate URL makes it clear that the status is the only thing that can change here.
4. **409 Conflict for a rule break.** The request itself is valid (so not 400). It just doesn't fit the order's current state, and 409 means exactly that.
5. **One error format everywhere (`ProblemDetail`).** Every error has `status`, `title` and `detail`, so the iOS app can show `detail` to the shop owner without special cases.
6. **Paging, max 100 per page.** A shop can have thousands of orders. The phone asks for 20 at a time, and nobody can ask for a million at once.
7. **The server fixes the sort order (newest first).** Every app shows the same order, and the id breaks ties when two orders arrive in the same instant.
8. **Our own `PageResponse`, not Spring's `Page`.** Spring's JSON has many extra fields and can change between versions. The iOS app needs a shape that stays stable.
9. **No `save()` in `changeStatus()`.** Inside `@Transactional`, JPA notices the changed field and writes it to the database when the method ends ("dirty checking").
10. **`default_batch_fetch_size`.** Without it, a page of 20 orders runs 1 query for the orders plus 20 queries for their items (the "N+1 problem"). With it, the items load in one extra query.
11. **A table-style test for the rules (`@ParameterizedTest`).** Each row of the diagram is one line, so the test is easy to read and to extend.

Test count now: **28 tests, all passing** (1 health, 9 controller, 6 service, 10 status rules, 2 repository).

## Milestone 5: Flyway database migrations

Goal: **every change to the database is a numbered SQL file** that runs the
same way on your laptop, in the tests and later on AWS.

Before: Hibernate guessed the tables from our Java classes (`ddl-auto=update`).
Now: Flyway runs our SQL files in order, and Hibernate only checks that they
match the Java classes (`ddl-auto=validate`).

### The migration files (`src/main/resources/db/migration`)

| File | What it does |
|---|---|
| `V1__create_orders.sql` | Creates `orders` and `order_items`, exactly as Hibernate made them. |
| `V2__index_order_items_order_id.sql` | Adds an index so an order's items are found fast. |

The name format matters: `V` + number + **two** underscores + description + `.sql`.

### Try it (Windows cmd)

1. Start the database as usual: `docker compose up -d`
2. Start the app: `mvnw spring-boot:run`. In the log you should see:
   - `Creating Schema History table ... with baseline`
   - `Migrating schema "public" to version "2 - index order items order id"`
3. Your old orders are still there: `curl http://localhost:8080/api/orders/1`
4. See what Flyway recorded:

```bat
docker compose exec postgres psql -U orders -d orders -c "select version, description, type, success from flyway_schema_history;"
```

You should see `1 | << Flyway Baseline >> | BASELINE` and `2 | index order items order id | SQL`.

5. Stop and start the app again. The log now says
   `Schema "public" is up to date. No migration necessary.` Each file runs only once.

To see a brand-new database built from the files alone: `docker compose down -v`
(this **deletes** your test orders), then `docker compose up -d` and start the
app. The log shows both V1 and V2 running.

### What changed

| File | Change |
|---|---|
| `pom.xml` | Added `spring-boot-starter-flyway` and `flyway-database-postgresql`. |
| `db/migration/V1__...sql`, `V2__...sql` | New. The database changes, as SQL. |
| `application.properties` | `ddl-auto=validate`, plus Flyway baseline settings. |
| `OrderRepositoryTest.java` | New test: Flyway ran V1 and V2 on the test database. |

### Design decisions (the "why")

1. **SQL files instead of Hibernate guessing.** `ddl-auto=update` can add a column but never renames or removes one, and it can't move data. On a real shop's database you need to know exactly what will run. With a SQL file, you can read it and review it before it runs.
2. **Numbered files that run once, in order.** Flyway writes each file it ran into `flyway_schema_history`. Your laptop, the tests and AWS all end up with the same tables, applied the same way.
3. **Never edit a file that has already run.** Flyway stores a checksum of each file. If you change V1 later, the app refuses to start with a "checksum mismatch" error. To change the tables, add V3, V4 and so on.
4. **`ddl-auto=validate`.** Hibernate no longer changes tables. It only checks them at startup. If a SQL file and a Java class disagree, the app stops at once with a clear error, instead of failing later on a customer's order.
5. **V1 copies what Hibernate made.** I read the real tables with `pg_dump` and wrote V1 to match them, so an old database and a new one end up identical.
6. **Baseline for your existing database.** Your database already has the tables from Milestones 3 and 4. `baseline-on-migrate` tells Flyway "V1 is already done here", so it only runs V2 and keeps your orders. On an empty database it runs V1 and V2. I tested both cases.
7. **V2 is a real improvement, not a demo.** PostgreSQL does not index foreign keys on its own, so without this index, loading one order's items scans the whole `order_items` table, and that gets slower as the shop grows.
8. **Tests use the same migrations.** The Testcontainers test now builds its database from V1 and V2, so a broken SQL file fails the tests before it ever reaches AWS.

Test count now: **29 tests, all passing** (1 new: Flyway ran V1 and V2).

## Milestone 6: run the app and the database in Docker

Goal: **one command starts the whole system**, the database and the app, exactly
the way it will run on AWS. You no longer need `mvnw spring-boot:run` to use it.

### Before you start

- **Stop the app if it is still running** from `mvnw spring-boot:run`
  (press `Ctrl + C` in that window). Otherwise port 8080 is busy and the app
  container fails with "port is already allocated".
- Make sure **Docker Desktop is running** (the whale icon in the taskbar).

### Try it (Windows cmd, in the project folder)

```bat
:: 1. Build the app image and start the database + app (first time: a few minutes)
docker compose up -d --build

:: 2. Both should say "Up"; postgres also says "(healthy)"
docker compose ps

:: 3. The app answers, now from inside Docker
curl http://localhost:8080/api/health

:: 4. Create and list orders, same commands as before
curl -X POST http://localhost:8080/api/orders -H "Content-Type: application/json" -d "{\"customerName\":\"Ravi\",\"customerPhone\":\"+919800000001\",\"items\":[{\"productName\":\"Linen shirt\",\"quantity\":2,\"unitPrice\":1499.00}]}"
curl "http://localhost:8080/api/orders?page=0&size=20"

:: 5. Read the app's log (Ctrl + C to stop reading; the app keeps running)
docker compose logs -f app

:: 6. Stop everything. Your orders are kept for next time.
docker compose down
```

Your orders from earlier milestones are still there, because the app uses the
same `pgdata` volume as before.

After you change Java code, run `docker compose up -d --build` again to rebuild
the image. While you are coding, it is often quicker to start only the database
with `docker compose up -d postgres` and run the app with `mvnw spring-boot:run`.

### If something goes wrong

| You see | What it means | Fix |
|---|---|---|
| `port is already allocated` (8080) | The app is still running from `mvnw`. | Press `Ctrl + C` in that window, then run step 1 again. |
| `port is already allocated` (5432) | Another PostgreSQL is running. | Stop it, or `docker compose down` first. |
| `Connection to localhost:5432 refused` | You ran `mvnw spring-boot:run` but the database is not running. | `docker compose up -d postgres` |
| `error during connect` / `pipe` errors | Docker Desktop is not running. | Start Docker Desktop and wait for it. |

### What changed

| File | Change |
|---|---|
| `Dockerfile` | New. How to build the app into an image. |
| `.dockerignore` | New. Files Docker should not copy (like `target/`). |
| `compose.yaml` | Adds the `app` service next to `postgres`. |

### Design decisions (the "why")

1. **Two-stage Dockerfile.** Stage 1 uses a full JDK and Maven to build the jar. Stage 2 keeps only a Java runtime and the jar. The final image is smaller and has no compiler or source code inside, so there is less to attack.
2. **Maven libraries are downloaded in their own step.** Docker caches each step. As long as `pom.xml` doesn't change, rebuilding after a code change skips the slow download.
3. **The build fixes Windows line endings in `mvnw`.** Windows can add CRLF line endings and remove the "executable" flag, which breaks the script inside Linux. One `sed` and one `chmod` make the build work from any computer.
4. **Tests are skipped inside the Docker build.** The database test needs Docker, which isn't available inside a Docker build. Run `mvnw test` on your computer before building. Later, a CI pipeline will run the tests automatically.
5. **The app runs as a normal user (`spring`), not root.** If someone ever broke into the app, they still could not take over the container.
6. **The app finds the database as `postgres`, not `localhost`.** Inside a container, `localhost` means the container itself. Compose gives each service a name on a private network. We set `DB_URL` as an environment variable, so the same image works on your laptop and on AWS without code changes. This is why Milestone 3 used `${DB_URL:...}`.
7. **`depends_on` with `service_healthy`.** The app starts only after PostgreSQL answers its health check, not just when its container exists. This avoids the "Connection refused" error at startup.
8. **`restart: unless-stopped`.** If the app crashes, Docker starts it again. I tested this by killing the app inside the container: it was back in a few seconds.
9. **`-XX:MaxRAMPercentage=75`.** Java sizes its memory to the container, not to your whole computer. On AWS, a container that uses more memory than it's allowed gets killed.

Test count: still **29 tests** (`mvnw test`). This milestone changed how the app is
packaged, not its Java code.

## Milestone 7: JWT login for shop owners

Goal: **only a logged-in shop owner can see or change orders.**
From now on, every `/api/orders` command needs a token. Only `/api/health`
and the login itself stay open.

> **Important:** the order commands from earlier milestones now answer
> **401 Unauthorized** unless you add the token header shown below.

### How it works

1. The owner sends username + password to `POST /api/auth/login`.
2. The server checks the password and answers with a **token** (a JWT), valid for 1 hour.
3. The app sends that token with every request: `Authorization: Bearer <token>`.
4. The server checks the token's signature and expiry. No token, a fake token
   or an expired token gets **401**.

The first owner is created automatically at startup:
username **`owner`**, password **`owner-pass-123`** (local only; set
`OWNER_USERNAME` and `OWNER_PASSWORD` to change them before the first start).

### Try it (Windows cmd)

```bat
:: 1. Rebuild and start (stop "mvnw spring-boot:run" first if it is running)
docker compose up -d --build

:: 2. Without a token -> 401
curl -i "http://localhost:8080/api/orders?page=0&size=20"

:: 3. Log in -> copy the long accessToken value from the answer (without the quotes)
curl -X POST http://localhost:8080/api/auth/login -H "Content-Type: application/json" -d "{\"username\":\"owner\",\"password\":\"owner-pass-123\"}"

:: 4. Save it in a variable (paste your token after the = sign, no spaces, no quotes)
set TOKEN=eyJraWQiOi...paste-the-whole-token-here

:: 5. Now the order commands work, with the token header added
curl "http://localhost:8080/api/orders?page=0&size=20" -H "Authorization: Bearer %TOKEN%"
curl -X POST http://localhost:8080/api/orders -H "Authorization: Bearer %TOKEN%" -H "Content-Type: application/json" -d "{\"customerName\":\"Priya\",\"customerPhone\":\"+919800000002\",\"items\":[{\"productName\":\"Belt\",\"quantity\":1,\"unitPrice\":599.50}]}"
curl -X PATCH http://localhost:8080/api/orders/1/status -H "Authorization: Bearer %TOKEN%" -H "Content-Type: application/json" -d "{\"status\":\"CONFIRMED\"}"

:: 6. A wrong password -> 401 "Invalid username or password"
curl -X POST http://localhost:8080/api/auth/login -H "Content-Type: application/json" -d "{\"username\":\"owner\",\"password\":\"wrong\"}"
```

Notes:
- `set TOKEN=...` only lasts while that cmd window is open. In a new window, log in again.
- After 1 hour the token expires and you get 401 again. Log in again (step 3 and 4).
- Curious what is inside a token? Paste it at jwt.io. You will see `sub: owner`,
  `ownerId` and `exp`, but **not** the password, and you can't change it
  without breaking the signature.
- Your existing orders are kept. Flyway adds the new `shop_owners` table as V3.

### What changed

| File | Change |
|---|---|
| `pom.xml` | Added Spring Security with the OAuth2 Resource Server (JWT) support, plus its test helpers. |
| `db/migration/V3__create_shop_owners.sql` | New table for owners, with a password **hash**. |
| `auth/SecurityConfig.java` | The rules: what is open, what needs a token, how tokens are signed and checked. |
| `auth/ShopOwner.java`, `ShopOwnerRepository.java` | The owner entity and its repository. |
| `auth/BootstrapOwnerRunner.java` | Creates the first owner at startup if none exists. |
| `auth/AuthController.java`, `AuthService.java` | `POST /api/auth/login`: checks the password. |
| `auth/TokenService.java` | Makes the signed JWT. |
| `auth/JwtProperties.java` | The `app.jwt.*` settings; stops the app if the secret is too short. |
| `application.properties`, `compose.yaml` | `JWT_SECRET`, `OWNER_USERNAME`, `OWNER_PASSWORD` settings. |
| `GlobalExceptionHandler.java` | Wrong login becomes a clear 401. |

### Design decisions (the "why")

1. **Tokens (JWT), not login sessions.** With sessions, the server must remember who is logged in, which breaks when AWS runs two copies of the app. A token carries the proof itself, so any copy can check it. Mobile apps like iOS also handle tokens more easily than cookies.
2. **Spring's built-in JWT support (OAuth2 Resource Server), not a hand-written filter.** Checking tokens has many security details, like the signature, expiry and allowed algorithm. Spring's tested code handles them. We only write the login endpoint that issues tokens.
3. **HS256 with one secret key.** The same app makes and checks the tokens, so one shared secret is the simplest safe choice. If other services need to check tokens later, we can switch to a public/private key pair (RS256).
4. **The secret comes from an environment variable and must be at least 32 characters.** Anyone with the secret can make valid tokens. The app refuses to start with a short secret, and on AWS the real secret will live in a secret store, not in the code.
5. **Passwords are stored as BCrypt hashes.** A hash can check a password but can't be turned back into it. BCrypt is slow on purpose, which makes guessing millions of passwords impractical. The `{bcrypt}` prefix lets us move to a stronger method later.
6. **The same error for a wrong username and a wrong password.** If they differed, an attacker could find out which usernames exist. We even check a dummy hash for unknown users, so both cases take the same time.
7. **The first owner comes from settings, not a SQL file.** A password must never be in a migration file, because those are kept forever in git. The runner hashes it at startup, and only when no owner exists, so a restart never overwrites anything.
8. **Tokens expire after 1 hour.** A stolen token stops working soon. Later we can add "refresh tokens" so the app stays logged in without asking for the password every hour.
9. **No CSRF protection, stateless sessions.** CSRF attacks rely on the browser sending cookies automatically. Our token goes in a header that a malicious site can't add, so CSRF protection is not needed.
10. **Health and login stay open.** AWS needs the health check without a token, and you can't have a token before you log in.
11. **Tests at every level.** Unit tests cover the token (expired and tampered tokens are rejected) and the password check. Web tests use `.with(jwt())` to fake a logged-in owner. One full test (`AuthFlowTest`) starts the whole app with a real PostgreSQL, logs in and uses the token, exactly like the iOS app will.

Test count now: **47 tests, all passing** (18 new).

## Milestone 8: shops (multi-tenant)

Goal: **one backend serves many shops, and each owner sees only their own
shop's orders.** This is what lets you sell the system to many SMEs.

### What it means in practice

- There is a new `shops` table. Every owner and every order has a `shop_id`.
- When an owner logs in, the token now also says **which shop** they belong to (`shopId`).
- Every order request uses that shop. An order of another shop answers
  **404 Not Found**, exactly as if it did not exist.
- Your existing orders and the `owner` login were moved into a shop called
  **"My Shop"** automatically by Flyway (V4). Nothing was lost.

### Try it (Windows cmd)

```bat
:: 1. Rebuild and start
docker compose up -d --build

:: 2. Your OLD token (from Milestone 7) no longer works -> 401 "Please log in again"
curl "http://localhost:8080/api/orders" -H "Authorization: Bearer %TOKEN%"

:: 3. Log in again and save the new token
curl -X POST http://localhost:8080/api/auth/login -H "Content-Type: application/json" -d "{\"username\":\"owner\",\"password\":\"owner-pass-123\"}"
set TOKEN=paste-the-new-accessToken-here

:: 4. Your orders are all still there
curl "http://localhost:8080/api/orders?page=0&size=20" -H "Authorization: Bearer %TOKEN%"

:: 5. See the new shop and how orders point to it
docker compose exec postgres psql -U orders -d orders -c "select * from shops;" -c "select id, shop_id, customer_name from orders;"
```

Paste the new token at jwt.io and you will see `"shopId": 1` inside.

There is no way yet to create a second shop from the API; that is Milestone 9.
The automated test `AuthFlowTest.ownersOnlySeeTheirOwnShopsOrders` already
creates two shops and proves that shop B can't read, change or list shop A's orders.

### What changed

| File | Change |
|---|---|
| `db/migration/V4__create_shops.sql` | New `shops` table, `shop_id` on owners and orders, moves old data into "My Shop". |
| `shop/Shop.java`, `ShopRepository.java` | New shop entity and repository. |
| `shop/CurrentShop.java` | Reads the shop id from the login token. |
| `auth/ShopOwner.java` | Has a `shopId`. |
| `auth/TokenService.java` | Puts `shopId` into the token. |
| `auth/BootstrapOwnerRunner.java` | Creates the first shop **and** its owner (`OWNER_SHOP_NAME`, default "My Shop"). |
| `order/Order.java` | Has a `shopId` (not shown in the JSON). |
| `order/OrderRepository.java` | `findByIdAndShopId` and `findAllByShopId`, so every query is limited to one shop. |
| `order/OrderService.java`, `OrderController.java` | Every method takes the shop from the token. |

### Design decisions (the "why")

1. **One database with a `shop_id` column ("shared schema").** The other options are one database per shop or one schema per shop. Those isolate data more strongly, but they're much harder to run and to migrate with Flyway. For hundreds of small shops, a `shop_id` column is the common, simple choice.
2. **The shop comes only from the token.** It is never read from the URL or the body, because a client could change those to another shop's number. The token is signed by the server, so the shop inside it can't be faked.
3. **The shop is part of every query (`findByIdAndShopId`).** The database itself never returns another shop's rows. We don't load an order first and check its shop afterwards, because one forgotten check would leak data.
4. **Another shop's order answers 404, not 403.** A 403 would confirm that order number exists. With 404, shop B learns nothing about shop A.
5. **Old tokens get a clear 401 "please log in again".** Tokens from Milestone 7 have no shop. Rather than guessing, the app asks the owner to log in again, and the iOS app can handle that answer automatically.
6. **The migration moves old data safely, in steps.** It adds `shop_id` as optional first, fills it with "My Shop", and only then makes it required. If it were required straight away, the existing orders would block the change.
7. **The migration only creates "My Shop" when old data exists.** On a brand-new database it does nothing, and the app creates the first shop at startup from `OWNER_SHOP_NAME`.
8. **A new index on `(shop_id, created_at, id)`.** Every order list now filters by shop and sorts newest first. This index matches that exact query, so it stays fast as the number of shops grows.
9. **`shopId` is a plain number, not a linked `Shop` object.** We only need the number to filter, and loading the whole shop with every order would be extra work. The database still checks that the shop exists (foreign key).
10. **A test with two real shops.** The most important rule of this milestone is checked end to end: log in as two owners, and shop B can't read, change or list shop A's order.

Test count now: **51 tests, all passing**.

## Milestone 9: admin login and onboarding a new shop

Goal: **you (the platform admin) can add a new shop and its first owner in one
call**, for example when Sample Boutique signs up. Shop owners can't do this.

### Two kinds of users now

| | Admin (you) | Shop owner |
|---|---|---|
| Logs in at | `POST /api/admin/login` | `POST /api/auth/login` |
| Token role (`scope`) | `admin` | `owner` + `shopId` |
| Can use | `/api/admin/...` | `/api/orders/...` (own shop only) |
| Can't use | any shop's orders | admin endpoints |

The first admin is created at startup: username **`admin`**, password
**`admin-pass-123`** (local only; on AWS set `ADMIN_USERNAME` and a strong `ADMIN_PASSWORD`).

### Try it (Windows cmd)

```bat
:: 1. Rebuild and start
docker compose up -d --build

:: 2. Log in as admin and save the token
curl -X POST http://localhost:8080/api/admin/login -H "Content-Type: application/json" -d "{\"username\":\"admin\",\"password\":\"admin-pass-123\"}"
set ADMIN=paste-the-admin-accessToken-here

:: 3. Onboard Sample Boutique: a new shop and its first owner -> 201 Created
curl -X POST http://localhost:8080/api/admin/shops -H "Authorization: Bearer %ADMIN%" -H "Content-Type: application/json" -d "{\"shopName\":\"Sample Boutique\",\"ownerUsername\":\"sample.boutique\",\"ownerPassword\":\"boutique-pass-123\"}"

:: 4. See all shops
curl http://localhost:8080/api/admin/shops -H "Authorization: Bearer %ADMIN%"

:: 5. The new owner logs in and sees an empty order list (their own shop)
curl -X POST http://localhost:8080/api/auth/login -H "Content-Type: application/json" -d "{\"username\":\"sample.boutique\",\"password\":\"boutique-pass-123\"}"
set BOUTIQUE=paste-the-owner-accessToken-here
curl "http://localhost:8080/api/orders" -H "Authorization: Bearer %BOUTIQUE%"

:: 6. Roles don't mix -> both answer 403 Forbidden
curl -i http://localhost:8080/api/admin/shops -H "Authorization: Bearer %BOUTIQUE%"
curl -i http://localhost:8080/api/orders -H "Authorization: Bearer %ADMIN%"
```

Notes:
- Running step 3 twice answers **409** "Username 'sample.boutique' is already taken".
- An owner token from Milestone 8 now gets **403**, because it has no role. Log in again.
- Usernames: 3 to 50 characters, lowercase letters, digits, `.`, `-` and `_`.
  Passwords: at least 8 characters. Anything else answers 400.
- In real life, give the owner a strong password and send it to them privately
  (not in a WhatsApp group). A "change my password" endpoint comes later.

### What changed

| File | Change |
|---|---|
| `db/migration/V5__create_platform_admins.sql` | New table for admins. |
| `admin/PlatformAdmin.java`, `PlatformAdminRepository.java` | The admin entity. |
| `admin/BootstrapAdminRunner.java` | Creates the first admin at startup. |
| `admin/AdminAuthService.java` | Admin login. |
| `admin/AdminShopService.java` | Creates a shop + owner together; lists shops. |
| `admin/AdminController.java` | `/api/admin/login`, `POST` and `GET /api/admin/shops`. |
| `admin/CreateShopRequest.java` | Validation rules for a new shop and owner. |
| `auth/TokenService.java` | Every token now has a role (`scope`): `owner` or `admin`. |
| `auth/SecurityConfig.java` | Rules per role, and "deny by default". |
| `application.properties`, `compose.yaml` | `ADMIN_USERNAME`, `ADMIN_PASSWORD`. |

### Design decisions (the "why")

1. **Admins get their own table.** An admin doesn't belong to any shop, but `shop_owners.shop_id` is required. Mixing them would mean an optional `shop_id`, and every order query would have to handle "no shop". Two tables keep each one simple and strict.
2. **A separate admin login (`/api/admin/login`).** An owner's password can never open the admin area, even with the same username, because each login checks only its own table.
3. **Roles in the token's `scope` claim.** Spring Security reads `scope` automatically and turns `admin` into the permission `SCOPE_admin`. So we can write `hasAuthority("SCOPE_admin")` without any custom code.
4. **Rules by URL in one place.** `/api/admin/**` needs `admin` and `/api/orders/**` needs `owner`. You can read all the access rules in `SecurityConfig` instead of hunting through every controller.
5. **Deny by default.** Any path without a rule is refused. If we add an endpoint and forget its rule, it stays closed instead of accidentally open.
6. **Admins can't read orders.** An admin's job is onboarding, not reading customers' names and phone numbers. Keeping each person to the least access they need limits the damage if an admin password ever leaks.
7. **Shop and owner are created in one transaction.** If the owner fails (for example the username is taken), the shop is rolled back too, so there's never a shop nobody can log in to. The test checks this: a failed request leaves no extra shop behind.
8. **Usernames are unique across all shops.** Login only asks for a username, not a shop, so two shops can't both have an "owner". We check before saving and the database's unique rule catches the rare case where two requests arrive at the same moment. Either way, the answer is a clear 409.
9. **The response never contains the password.** You already know it, and passwords should never travel back over the API or end up in logs.
10. **401 and 403 mean different things.** 401 means "we don't know who you are", so log in. 403 means "we know who you are, but you're not allowed". The iOS app can react correctly to each.

Test count now: **63 tests, all passing** (12 new, including a full onboarding test).

## Milestone 10: products, and orders that use the shop's own prices

Goal: **each shop has its own product list (name, price, stock), and an order
only says which products and how many.** The server fills in the name and the
price and takes the items out of stock.

Also new: **400 errors now say exactly which field is wrong.**

> **Important:** the order body has changed. Old commands with `productName` and
> `unitPrice` now answer 400 "Unknown field 'productName'". Use `productId` instead.

### Try it (Windows cmd)

```bat
:: 1. Rebuild and start, then log in as the owner
docker compose up -d --build
curl -X POST http://localhost:8080/api/auth/login -H "Content-Type: application/json" -d "{\"username\":\"owner\",\"password\":\"owner-pass-123\"}"
set TOKEN=paste-the-accessToken-here

:: 2. Add two products. Note the "id" each one answers with.
curl -X POST http://localhost:8080/api/products -H "Authorization: Bearer %TOKEN%" -H "Content-Type: application/json" -d "{\"name\":\"Linen shirt\",\"price\":1499.00,\"stock\":5}"
curl -X POST http://localhost:8080/api/products -H "Authorization: Bearer %TOKEN%" -H "Content-Type: application/json" -d "{\"name\":\"Belt\",\"price\":599.50,\"stock\":2}"

:: 3. See your products (sorted by name)
curl http://localhost:8080/api/products -H "Authorization: Bearer %TOKEN%"

:: 4. Order 2 shirts and 1 belt: only ids and quantities (use YOUR ids from step 2)
curl -X POST http://localhost:8080/api/orders -H "Authorization: Bearer %TOKEN%" -H "Content-Type: application/json" -d "{\"customerName\":\"Priya\",\"customerPhone\":\"+919800000002\",\"items\":[{\"productId\":1,\"quantity\":2},{\"productId\":2,\"quantity\":1}]}"

:: 5. More belts than are left -> 409 "Only 1 left of 'Belt'"
curl -X POST http://localhost:8080/api/orders -H "Authorization: Bearer %TOKEN%" -H "Content-Type: application/json" -d "{\"customerName\":\"Arun\",\"customerPhone\":\"+919800000003\",\"items\":[{\"productId\":2,\"quantity\":5}]}"

:: 6. Change a product: PUT sends ALL fields (name, price, stock, and optionally active)
curl -X PUT http://localhost:8080/api/products/1 -H "Authorization: Bearer %TOKEN%" -H "Content-Type: application/json" -d "{\"name\":\"Linen shirt\",\"price\":1799.00,\"stock\":10}"

:: 7. Stop selling something without deleting it
curl -X PUT http://localhost:8080/api/products/2 -H "Authorization: Bearer %TOKEN%" -H "Content-Type: application/json" -d "{\"name\":\"Belt\",\"price\":599.50,\"stock\":1,\"active\":false}"
```

Cancelling an order (`PATCH .../status` with `CANCELLED`) puts its items back in stock.
Orders made before this milestone still show their old name and price, with `"productId": null`.

### Clearer error messages

| You send | Before | Now |
|---|---|---|
| `"ownerUserName"` (typo) | `Invalid request content.` | `Unknown field 'ownerUserName'. Check the spelling (field names are case-sensitive)` |
| no `ownerUsername`, short password | `Invalid request content.` | `ownerUsername: must not be blank; ownerPassword: size must be between 8 and 72` plus an `errors` list per field |
| `"price":"cheap"` | `Failed to read request` | `Invalid value 'cheap' for field 'price'` |

### What changed

| File | Change |
|---|---|
| `db/migration/V6__create_products.sql` | New `products` table; `product_id` on order items. |
| `product/Product.java` | Name, price, stock, active; `takeFromStock` and `returnToStock` rules. |
| `product/ProductService.java`, `ProductController.java` | `POST`, `GET`, `GET /{id}`, `PUT /{id}` under `/api/products`. |
| `order/CreateOrderRequest.java` | Items are now `productId` + `quantity` only. |
| `order/OrderItem.java` | Remembers `productId`, and copies name and price. |
| `order/OrderService.java` | Looks up products, takes stock; cancelling returns stock. |
| `common/GlobalExceptionHandler.java` | Field-by-field 400 messages; 404/409 for products. |
| `application.properties` | Unknown JSON fields are now an error. |
| `auth/SecurityConfig.java` | `/api/products/**` needs the `owner` role. |

### Design decisions (the "why")

1. **The client sends only product id + quantity.** If the client could send the price, anyone could order a 1499 shirt for 1 rupee. The server takes the price from the shop's own catalogue.
2. **The order copies the name and price (a "snapshot").** When the shop changes a price tomorrow, yesterday's order still shows what the customer really paid. Invoices and reports stay correct.
3. **Products are never deleted, only made inactive.** Old orders point to their products. An inactive product disappears from new orders but keeps history intact.
4. **Stock is checked and taken in the same transaction as the order.** If any line fails (one product is out of stock), nothing is taken and no order is saved.
5. **Optimistic locking (`@Version`) protects the last item.** If two customers buy the last belt at the same moment, the second update notices the product changed and fails with 409 "please try again". The test runs this race with two real requests at once: exactly one wins, and stock never goes below zero. The database also has a `stock >= 0` rule as a final safety net.
6. **Optimistic rather than "locking the row".** Clashes are rare in a small shop. Optimistic locking costs nothing when there's no clash, and it never makes other customers wait.
7. **Cancelling gives the stock back.** Otherwise every cancelled order would quietly "lose" items, and the shop would show things as sold out that are really on the shelf.
8. **Products belong to a shop like orders do.** Every product query includes the shop. Shop B can't see shop A's product or use its id in an order (404).
9. **Product names are unique per shop.** Two "Belt" products in one shop would confuse the owner and the WhatsApp menu. Two different shops can both sell a "Belt", of course.
10. **Unknown JSON fields are an error.** Before, a typo like `ownerUserName` was silently ignored and you only saw "must not be blank" for the real field. Now the error names the typo.
11. **Every 400 names the field.** A person (or the iOS app) can fix the request without guessing.

Test count now: **84 tests, all passing** (21 new, including the last-item race).

## Milestone 11: receive WhatsApp messages and reply with the menu

Goal: **a customer sends any message to a shop's WhatsApp number, and gets the
shop's product list back.** This is the first real connection to WhatsApp.

### How it works

```
Customer --WhatsApp--> Meta --POST /api/whatsapp/webhook (signed)--> our app
                                                                   |
Customer <--WhatsApp-- Meta <--POST graph.facebook.com/.../messages-+  (the menu)
```

1. Meta sends us the message, **signed** with the app secret (`X-Hub-Signature-256`).
2. We check the signature. A wrong or missing signature gets **401**, and nothing is saved.
3. Meta's `phone_number_id` tells us **which shop** the message is for.
4. We save the message **once**: if Meta sends it again, it is ignored.
5. We reply with the shop's active, in-stock products, A to Z.

By default the reply is **only written to the log** (`WHATSAPP_SEND_ENABLED=false`),
so you can test everything on your computer without a Meta account.

### Try it on your computer (Windows cmd)

```bat
:: 1. Rebuild and start
docker compose up -d --build

:: 2. As admin, link shop 1 to a (test) WhatsApp number id
curl -X POST http://localhost:8080/api/admin/login -H "Content-Type: application/json" -d "{\"username\":\"admin\",\"password\":\"admin-pass-123\"}"
set ADMIN=paste-the-admin-accessToken-here
curl -X PUT http://localhost:8080/api/admin/shops/1/whatsapp -H "Authorization: Bearer %ADMIN%" -H "Content-Type: application/json" -d "{\"phoneNumberId\":\"1234567890\"}"

:: 3. Pretend to be Meta: send a signed customer message
powershell -ExecutionPolicy Bypass -File scripts\send-test-message.ps1 -Text "Hi"

:: 4. See the menu the customer would get
docker compose logs app --tail 10

:: 5. A fake message without the right signature -> 401
curl -i -X POST http://localhost:8080/api/whatsapp/webhook -H "Content-Type: application/json" -H "X-Hub-Signature-256: sha256=00" -d "{}"

:: 6. All received messages
docker compose exec postgres psql -U orders -d orders -c "select shop_id, from_phone, text, replied, received_at from whatsapp_messages;"
```

In step 4 you should see:

```
[WhatsApp dry run] to 919800000001:
Welcome to My Shop! Here is what we have today:

1. Belt - Rs. 599.50
2. Linen shirt - Rs. 1,499.00
```

(If you have no products yet, add some first, as in Milestone 10.)

### Connecting to real WhatsApp (optional, when you are ready)

Meta needs a public **https** address, which your laptop doesn't have. For a
test you can use a tunnel tool such as ngrok or Cloudflare Tunnel, which gives
your `localhost:8080` a temporary public https address. On AWS (a later
milestone) the app gets its own permanent address.

1. In the Meta developer dashboard, create an app and add the **WhatsApp** product.
   Meta gives you a free **test number**. You can add up to 5 of your own phone numbers as test recipients.
2. From **WhatsApp > API Setup**, copy the **Phone number ID** and a **temporary access token**.
   From **App settings > Basic**, copy the **App secret**.
3. In `compose.yaml`, set `WHATSAPP_APP_SECRET`, `WHATSAPP_ACCESS_TOKEN`, a
   `WHATSAPP_VERIFY_TOKEN` you make up, and `WHATSAPP_SEND_ENABLED: "true"`.
   Then run `docker compose up -d --build`.
4. Link your shop to the **real** Phone number ID (step 2 above, with the real id).
5. In **WhatsApp > Configuration**, enter the callback URL
   `https://<your-tunnel-address>/api/whatsapp/webhook` and your verify token,
   press **Verify and save**, and subscribe to the **messages** field.
6. Send "Hi" from your phone to the test number. You get the menu back.

Never put the real app secret or access token in git. On AWS they will live in a secret store.

### What changed

| File | Change |
|---|---|
| `db/migration/V7__whatsapp.sql` | WhatsApp number id on shops; new `whatsapp_messages` table. |
| `whatsapp/WhatsAppWebhookController.java` | `GET` handshake and `POST` messages at `/api/whatsapp/webhook`. |
| `whatsapp/WebhookSignatureVerifier.java` | Checks Meta's HMAC-SHA256 signature. |
| `whatsapp/WhatsAppMessageService.java` | Finds the shop, saves the message once, replies. |
| `whatsapp/MenuBuilder.java` | Writes the product list as a WhatsApp text. |
| `whatsapp/WhatsAppClient.java` | Sends the reply through Meta's Graph API (or logs it in dry-run mode). |
| `admin/AdminController.java` | `PUT /api/admin/shops/{id}/whatsapp` links a number to a shop. |
| `scripts/send-test-message.ps1` | Windows script that pretends to be Meta. |
| `pom.xml` | Added `spring-boot-starter-restclient` (to call Meta). |
| `compose.yaml`, `application.properties` | `WHATSAPP_*` settings. |

### Design decisions (the "why")

1. **The webhook is open, but every message must be signed.** Meta can't log in with our tokens, so the URL has to be reachable without one. Instead, Meta signs each message with the app secret. Without the secret, nobody can fake a message, and changing even one character breaks the signature.
2. **The signature is checked on the raw bytes.** It is computed over the exact bytes Meta sent. If we turned the JSON into Java objects first and back again, spaces or field order could change and valid messages would fail.
3. **The comparison takes the same time for every wrong guess** (`MessageDigest.isEqual`). Otherwise an attacker could time our answers to guess the signature byte by byte.
4. **No secret configured means everything is refused.** If `WHATSAPP_APP_SECRET` is missing, the webhook answers 503 instead of accepting unsigned messages.
5. **The shop is found by Meta's `phone_number_id`.** Each shop gets its own WhatsApp number, and Meta tells us which number was messaged. That keeps WhatsApp multi-shop, just like the API.
6. **Each message is saved once, using Meta's own message id.** Meta can deliver the same message more than once. Checking the id, backed by a unique rule in the database, means the customer never gets the menu twice.
7. **We always answer Meta with 200, even if our reply failed.** If we answered with an error, Meta would resend the message for days. The message is stored with `replied = false`, so we can see and retry failures later.
8. **Meta's JSON is read as a tree (`JsonNode`), not fixed Java classes.** Meta sends many fields we don't use and adds new ones. Reading only the fields we need means a new Meta field can never break our app.
9. **Dry-run mode by default.** You can build and test the whole flow on your laptop without a Meta account, a phone or internet. Real sending is one setting away.
10. **Only active, in-stock products are shown.** A customer should never be offered something they can't buy.
11. **Free text is OK here because of Meta's 24-hour rule.** Meta allows free-form messages within 24 hours after the customer last wrote, and we reply right away. Messages we start ourselves (like "your order has shipped" a day later) will need Meta-approved templates.
12. **For now we reply while Meta waits.** That is fine at this size. Later, Kafka will let us answer Meta immediately and send the reply in the background.

Test count now: **101 tests, all passing** (17 new: signature checks, menu text,
and a full webhook flow with real, fake, tampered and duplicate messages).

## Milestone 12: customers order on WhatsApp

Goal: **a customer replies to the menu with something like `2 x2, 1 x1`, and a
real order is created for that shop.** They get a confirmation with the order
number and total, and the owner sees it in `GET /api/orders` marked `"source":"WHATSAPP"`.

### A conversation

```
Customer: Hi
Shop:     Welcome to My Shop! Here is what we have today:
          1. Belt - Rs. 599.50
          2. Linen shirt - Rs. 1,499.00
          To order, reply with the item number and quantity, for example: 1 x2, 2 x1
Customer: 2 x2, 1 x1
Shop:     Thank you, Ravi! Your order #1 is placed:
          2 x Linen shirt = Rs. 2,998.00
          1 x Belt = Rs. 599.50
          Total: Rs. 3,597.50
          The shop will confirm your order soon.
Customer: 1 x5
Shop:     Sorry, we could not place your order: Only 1 left of 'Belt'. ...
```

Accepted ways to write an order: `1 x2`, `1x2`, `1 x 2`, `1*2`, `1 × 2`, just `3`
(= one), several items separated by commas or on separate lines. Anything else
(like "Hi" or "how much is 1?") gets the menu.

### Try it (Windows cmd)

Same setup as Milestone 11 (products added, shop 1 linked to number `1234567890`), then:

```bat
docker compose up -d --build

powershell -ExecutionPolicy Bypass -File scripts\send-test-message.ps1 -Text "Hi"
powershell -ExecutionPolicy Bypass -File scripts\send-test-message.ps1 -Text "2 x2, 1 x1"
docker compose logs app --tail 15

:: The owner sees the WhatsApp order
curl "http://localhost:8080/api/orders?page=0&size=5" -H "Authorization: Bearer %TOKEN%"
```

Try also `-Text "1 x50"` (not enough stock) and `-Text "9"` (no item 9), and use
`-Name "Priya" -From "919800000002"` to be a different customer.

### What changed

| File | Change |
|---|---|
| `db/migration/V8__whatsapp_ordering.sql` | `source` on orders; new `whatsapp_conversations` table. |
| `order/OrderSource.java`, `Order.java` | Orders remember if they came from `API` or `WHATSAPP`. |
| `order/OrderService.java` | `create(..., source)`: WhatsApp uses the same order rules. |
| `whatsapp/OrderMessageParser.java` | Reads `1 x2, 2 x1` from the customer's text. |
| `whatsapp/WhatsAppConversation.java` | The last menu each customer saw (product ids in order). |
| `whatsapp/WhatsAppMessageService.java` | Menu or order, then the right reply. |
| `whatsapp/MenuBuilder.java` | Menu, confirmation and "sorry" texts. |
| `scripts/send-test-message.ps1` | New `-Name` option (the customer's WhatsApp name). |

### Design decisions (the "why")

1. **We remember the exact menu each customer saw.** If the shop adds "Bag" after the customer got the menu, "1" would otherwise suddenly mean Bag instead of Belt. We store the product ids in menu order, so "1" always means what that customer saw as 1.
2. **A menu is valid for 24 hours.** After that, prices or stock may have changed a lot, so an order from an old menu gets a fresh menu instead. That also matches Meta's 24-hour reply window.
3. **WhatsApp orders go through the same `OrderService` as the app.** Prices come from the catalogue, stock is checked and taken, and products must belong to the shop. There is one set of rules, so WhatsApp can't skip any of them.
4. **A strict parser that never guesses.** If any part of the text isn't clearly "number x quantity", it isn't an order, and the customer gets the menu. Ordering the wrong thing is worse than asking again.
5. **Limits: item 1-999, quantity 1-99.** This stops typos like `1 x2000` from creating huge orders.
6. **The message is saved before the order is placed.** If Meta sends the same message twice, the second copy is recognised by its id and ignored, so the customer is never charged twice.
7. **Each step commits on its own (no single big transaction).** A failed order (out of stock) must not undo saving the customer's message. And we don't keep a database connection open while waiting for Meta's API.
8. **Every failure gets a clear, friendly reason.** "Only 1 left of 'Belt'", "there is no item 9 on the menu" and so on. The customer knows what to fix, and the shop doesn't lose the sale.
9. **The customer's name comes from their WhatsApp profile**, and the phone number from Meta. The customer doesn't have to type them.
10. **`source` on every order.** The owner can see how many orders WhatsApp brings in. It's also the start of shop reports.

Test count now: **127 tests, all passing** (26 new: the parser, plus full WhatsApp
conversations with ordering, out of stock, wrong numbers and no menu yet).

## Milestone 13: WhatsApp updates when the order status changes (Kafka)

Goal: **when the owner confirms, delivers or cancels a WhatsApp order, the
customer automatically gets a WhatsApp message**, and the owner's app never
waits for WhatsApp.

### How it works

```
Owner's app --PATCH status--> OrderService --saves--> PostgreSQL
                                   |
                                   | (only after the save succeeded)
                                   v
                      Kafka topic "order-status-changed"
                                   |
                                   v
             OrderStatusNotifier (listener) --> WhatsApp message to the customer
```

1. The owner changes the status. The app saves it and answers the owner **at once**.
2. After the save, an event like `{"orderId":1,"newStatus":"CONFIRMED",...}` is written to Kafka.
3. A separate listener reads it and messages the customer:
   - **customer wrote in the last 24 hours** -> a normal text: "Good news, Priya! My Shop has confirmed your order #1."
   - **longer ago** -> Meta only allows an approved **template** (see below).
4. It records what it sent, so a repeated event never sends a second message.
5. If sending fails, it retries 3 times (2 seconds apart). If it still fails,
   the event is parked in `order-status-changed.DLT` (the "dead letter topic") to look at later.

Only orders that came **from WhatsApp** get messages. Orders typed into the owner's app have no WhatsApp customer.

### Try it (Windows cmd)

```bat
:: 1. Rebuild and start. Kafka is new, so the first start downloads it.
docker compose up -d --build
docker compose ps

:: 2. A customer orders on WhatsApp (as in Milestone 12)
powershell -ExecutionPolicy Bypass -File scripts\send-test-message.ps1 -Text "Hi" -Name "Priya"
powershell -ExecutionPolicy Bypass -File scripts\send-test-message.ps1 -Text "1 x2" -Name "Priya"

:: 3. The owner finds the order id and confirms it (log in first, set TOKEN)
curl "http://localhost:8080/api/orders?page=0&size=1" -H "Authorization: Bearer %TOKEN%"
curl -X PATCH http://localhost:8080/api/orders/1/status -H "Authorization: Bearer %TOKEN%" -H "Content-Type: application/json" -d "{\"status\":\"CONFIRMED\"}"

:: 4. See the message the customer gets
docker compose logs app --tail 10

:: 5. See the event inside Kafka (Ctrl + C to stop)
docker compose exec kafka /opt/kafka/bin/kafka-console-consumer.sh --bootstrap-server kafka:9092 --topic order-status-changed --from-beginning

:: 6. What was sent, and how
docker compose exec postgres psql -U orders -d orders -c "select order_id, status, channel, sent_at from order_notifications;"
```

In step 4 you should see:

```
Published: order 1 is now CONFIRMED
[WhatsApp dry run] to 919800000001:
Good news, Priya! My Shop has confirmed your order #1.
```

Use your real order id in step 3. If you run the app with `mvnw spring-boot:run`
instead, start the database **and** Kafka first: `docker compose up -d postgres kafka`.

### The template (only needed for real WhatsApp)

For updates more than 24 hours after the customer's last message, create a template in
Meta's **WhatsApp Manager > Message templates**:

- Name: `order_status_update`, category **Utility**, language **English**
- Body: `Hi {{1}}, your order #{{2}} is now {{3}}. Thank you for shopping with us!`

Meta reviews it, usually within a day. The app fills in `{{1}}` = name, `{{2}}` = order
number, `{{3}}` = confirmed / delivered / cancelled. To use another name, set `WHATSAPP_STATUS_TEMPLATE`.

### What changed

| File | Change |
|---|---|
| `compose.yaml` | New `kafka` service; the app waits for it. |
| `pom.xml` | `spring-boot-starter-kafka`; Testcontainers Kafka and Awaitility for tests. |
| `order/OrderStatusChangedEvent.java` | The event: which order, old and new status, customer. |
| `order/OrderService.java` | Announces every status change. |
| `notification/OrderEventPublisher.java` | Sends the event to Kafka **after** the save. |
| `notification/KafkaTopics.java` | The topics, retries and dead letter topic. |
| `notification/OrderStatusNotifier.java` | The listener: text or template, sent once. |
| `notification/OrderNotification.java` + `V9__order_notifications.sql` | Record of what was sent. |
| `whatsapp/WhatsAppClient.java` | New `sendTemplate`. |

### Design decisions (the "why")

1. **Kafka between "status changed" and "send WhatsApp".** The owner's request only saves and announces. Meta's API can be slow or down without slowing the owner's app. In the live test the owner's request took under 0.1 seconds.
2. **Publish only after the database commit** (`@TransactionalEventListener(AFTER_COMMIT)`). If saving fails, nothing is announced, so a customer is never told "confirmed" about something that didn't happen.
3. **The order id is the Kafka key.** All events of one order go to the same partition and are read in order, so "delivered" can never arrive before "confirmed".
4. **Kafka delivers "at least once", so the listener must cope with repeats.** The `order_notifications` table has a unique (order, status) rule. A repeated event is recognised and skipped. The test sends the same event twice and checks there is only one message.
5. **Retries, then a dead letter topic.** A short Meta outage is handled by retrying. An event that keeps failing is moved aside so it doesn't block every event behind it, and you can inspect it later.
6. **The 24-hour rule decides text or template.** Meta only allows free text within 24 hours of the customer's last message. After that, only a pre-approved template works, so the app checks the time of the customer's last message.
7. **The event carries everything the listener needs** (name, phone, shop, status). The listener doesn't need to load the order again, and it would still work if it moved to a separate service one day.
8. **Plain JSON text in Kafka.** Any tool or language can read the topic, as you can see with `kafka-console-consumer`.
9. **The listener group remembers its place.** After a restart, Kafka continues from the last event the listener finished, so updates made while the app was down are still sent.
10. **A known gap: the "outbox".** If the app crashes in the split second between saving and publishing, that one event is lost. The standard fix is a "transactional outbox": write the event into a PostgreSQL table in the same transaction, then publish it from there. We can add it later if needed.

Test count now: **133 tests, all passing** (6 new end-to-end tests with a real Kafka:
text updates, the template after 24 hours, duplicate events, owner-app orders, and retries ending in the dead letter topic).

## Milestone 14: a Redis cache for the WhatsApp menu

Goal: **when a customer says "Hi", answer with the menu without asking PostgreSQL
every time**, and never show an old menu after the owner changes something.

### How it works

```
"Hi" --> ShopMenuService.forShop(shop)
            |
            |-- in Redis ("menus::1")?  yes --> use it (no database at all)
            |
            '-- no --> read PostgreSQL --> store in Redis for 1 hour --> use it

Owner adds/edits a product, or an item sells out / comes back
            --> after the save: remove "menus::1" from Redis
            --> the next "Hi" reads the new menu from PostgreSQL
```

### Try it (Windows cmd)

```bat
:: 1. Rebuild and start. Redis is new, so the first start downloads it.
docker compose up -d --build
docker compose ps

:: 2. Say "Hi" twice
powershell -ExecutionPolicy Bypass -File scripts\send-test-message.ps1 -Text "Hi" -Name "Priya"
powershell -ExecutionPolicy Bypass -File scripts\send-test-message.ps1 -Text "Hi" -Name "Priya"
docker compose logs app --tail 30
```

You see **one** "Menu for shop 1 read from the database" line, not two. The second "Hi"
came from Redis. Look inside Redis:

```bat
docker compose exec redis redis-cli keys *
docker compose exec redis redis-cli get menus::1
docker compose exec redis redis-cli ttl menus::1
```

You see the menu as JSON, like `{"items":[{"productId":2,"name":"Belt","price":599.50}, ...]}`,
and about 3600 seconds left (1 hour).

```bat
:: 3. The owner changes a price (log in first, set TOKEN; use your product id)
curl -X PUT http://localhost:8080/api/products/2 -H "Authorization: Bearer %TOKEN%" -H "Content-Type: application/json" -d "{\"name\":\"Belt\",\"price\":649,\"stock\":3}"
docker compose exec redis redis-cli exists menus::1
powershell -ExecutionPolicy Bypass -File scripts\send-test-message.ps1 -Text "Hi" -Name "Priya"
docker compose logs app --tail 15
```

`exists` prints `0` (the cached menu was removed), and the next "Hi" shows the new price.

```bat
:: 4. Redis goes down: WhatsApp still works
docker compose stop redis
powershell -ExecutionPolicy Bypass -File scripts\send-test-message.ps1 -Text "Hi" -Name "Priya"
docker compose logs app --tail 15
docker compose start redis
```

You see a warning `Cache 'menus' failed to get entry`, and then the menu reply as usual.

If you run the app with `mvnw spring-boot:run`, start the others first:
`docker compose up -d postgres kafka redis`.

### What changed

| File | Change |
|---|---|
| `compose.yaml` | New `redis` service; the app waits for it. |
| `pom.xml` | `spring-boot-starter-cache` and `spring-boot-starter-data-redis`. |
| `application.properties` | Redis host and port, and short timeouts (500 ms). |
| `menu/Menu.java`, `menu/MenuItem.java` | The menu as small records (what goes into Redis). |
| `menu/ShopMenuService.java` | `@Cacheable`: reads the menu from Redis, else from PostgreSQL. |
| `menu/MenuChangedEvent.java`, `menu/MenuCacheEvictor.java` | "The menu changed": removes it from Redis after the save. |
| `menu/MenuCacheConfig.java` | Turns caching on: 1 hour limit, JSON, keep working if Redis is down. |
| `product/ProductService.java` | Adding or editing a product clears the menu. |
| `order/OrderService.java` | Selling the last item, or cancelling back into stock, clears the menu. |
| `whatsapp/WhatsAppMessageService.java`, `MenuBuilder.java` | Use the cached menu. |

### Design decisions (the "why")

1. **Cache the menu, not everything.** A menu is read on every "Hi" and changes
   rarely. Orders change all the time and must always be exact, so they are not cached.
2. **Redis instead of a Java map inside the app.** On AWS we will run 2 or more copies of
   the app. With Redis they all share one cache, and clearing it once clears it for all.
   A map inside each app could not be cleared from another copy.
3. **Clear the cache when the menu changes ("evict"), with a 1-hour limit as a safety net.**
   Clearing on change means customers see a new price straight away. The 1-hour limit
   means that even if a clear is ever missed (for example, Redis was down at that moment),
   an old menu disappears by itself.
4. **Clear only when the menu really changes.** The menu shows names and prices, not stock
   counts. Selling 1 of 10 belts changes nothing the customer sees, so the cache stays.
   Only "sold out" and "back in stock" clear it. For a busy shop that matters.
5. **Clear after the commit**, the same idea as Milestone 13. If we cleared before the save,
   another "Hi" could put the old menu back in between.
6. **Redis is optional; PostgreSQL is the truth.** If Redis is down, the error is logged
   and the menu is read from PostgreSQL. Short timeouts (500 ms) make sure a broken Redis
   only slows a reply a little and never blocks it. No Redis volume: a cache can always be rebuilt.
7. **Prices are never taken from the cache when ordering.** The order still reads every
   product from PostgreSQL (Milestone 10). Even a slightly old menu can't charge a wrong price.
8. **Store small records as JSON.** `Menu` has only id, name and price, not the whole
   `Product`. It's readable with `redis-cli`, and database details stay out of the cache.
9. **Wait for Redis to finish each write ("immediate writes").** Spring Data Redis normally
   writes to the cache in the background. A test caught a problem with that: an old menu
   could be stored *after* we had cleared it. Now every write finishes before we go on.

Test count now: **140 tests, all passing** (7 new: the second read comes from Redis, edits
clear the cache, sold out / back in stock, a small sale keeps the cache, Redis down still
works, and unit tests for when the menu events are sent).

## Milestone 15: rate limiting WhatsApp messages (Redis)

Goal: **a customer (or an attacker) who sends many messages a minute can't make us
send many replies.** Every reply costs time and, on real WhatsApp, can cost money.

### How it works

Each message from a customer adds 1 to a counter in Redis:

```
key:   ratelimit:wa:{shop}:{customer phone}:{minute number}
value: messages from this customer to this shop in this minute
```

- Up to the limit (default **20 a minute**): handled as usual.
- The first message over the limit: one polite reply, "You are sending messages very quickly. Please wait a minute..."
- Further messages that minute: **saved, but no order and no reply.**
- Next minute: a new key, the count starts from 0 again.

Meta always gets "200 OK", even for blocked messages. Otherwise Meta would send them again and again.

### Try it (Windows cmd)

The limit of 20 is hard to reach by hand, so start the app with a limit of **3** for this test:

```bat
:: 1. Rebuild and start with a limit of 3
set WHATSAPP_MAX_MESSAGES_PER_MINUTE=3
docker compose up -d --build

:: 2. Send 6 messages quickly (one line)
for /L %i in (1,1,6) do powershell -ExecutionPolicy Bypass -File scripts\send-test-message.ps1 -Text "Hi %i" -Name "Priya"

:: 3. Look at the replies
docker compose logs app --tail 40
```

You see 3 menus, then one "You are sending messages very quickly", then two
"Not answering message ... over the limit" lines. Look inside Redis and the database:

```bat
docker compose exec redis redis-cli keys ratelimit*
docker compose exec postgres psql -U orders -d orders -c "select text, replied from whatsapp_messages order by id;"
```

Messages 5 and 6 are saved with `replied = f`. Wait for the next minute, send "Hi"
again, and you get the menu.

To go back to the normal limit of 20: `set WHATSAPP_MAX_MESSAGES_PER_MINUTE=` then `docker compose up -d`
(or simply open a new cmd window).

If the 6 messages happen to cross into a new minute, the count restarts. Just run step 2 again.

### What changed

| File | Change |
|---|---|
| `whatsapp/CustomerRateLimiter.java` | New: counts messages per customer per minute in Redis. ALLOW / WARN / BLOCK. |
| `whatsapp/WhatsAppMessageService.java` | Asks the limiter after the duplicate check; warns once or stays silent. |
| `whatsapp/MenuBuilder.java` | The "please slow down" text. |
| `application.properties`, `compose.yaml` | `WHATSAPP_MAX_MESSAGES_PER_MINUTE` (default 20). |

### Design decisions (the "why")

1. **Limit per customer (phone number), not per internet address.** Every webhook call
   comes from Meta's servers, so the internet address is always Meta. The phone number
   is the person who is actually sending.
2. **Per shop as well.** A customer who writes to two shops gets a separate count at each,
   so one shop's busy customer never blocks them at another shop.
3. **Counting in Redis, not in the app's memory.** With 2 or more copies of the app on AWS,
   messages from one customer can land on different copies. Redis gives one shared count.
   `INCR` adds 1 and returns the new number in one step, so two messages at the same
   moment are both counted correctly.
4. **"Fixed window" of one minute.** It is the simplest rule to understand and check: the
   minute number is part of the key. Old keys remove themselves after 2 minutes, so
   Redis never fills up. (Its known weakness: someone could send 20 at 10:00:59 and 20 at
   10:01:00. For our goal, stopping spam, that's fine.)
5. **Warn once, then stay silent.** A real customer learns why they got no answer. A spammer
   gets only one extra reply per minute, not one for every message.
6. **Duplicates are checked first.** If Meta re-sends the same message, it doesn't count
   against the customer.
7. **Blocked messages are still saved.** The owner can still see everything the customer
   wrote. We only skip the reply and the order.
8. **If Redis is down, allow.** The limit protects us, but real customers matter more.
   A few extra replies while Redis is down is better than answering nobody.
9. **The limit is a setting**, so it can be changed per environment without changing code.

Test count now: **143 tests, all passing** (3 new: the limiter's rules, Redis down means allow,
and end to end: 8 quick messages give 5 menus, 1 warning and then silence, while another
customer is not affected).

## Milestone 16: AWS step 1, the app image in Amazon ECR

Goal: **get the app ready for AWS and upload its Docker image to Amazon ECR**
(AWS's private store for Docker images). Nothing runs on AWS yet; that is the next
milestones. The full plan, with which AWS service replaces each container, is in
[docs/AWS-PLAN.md](AWS-PLAN.md). Please read its "Costs" part.

### Part A: what changed in the app (try it on your computer)

1. **An "aws" profile.** On AWS we set `SPRING_PROFILES_ACTIVE=aws`. Then
   `application-aws.properties` is used as well: no local defaults for the database,
   Kafka and Redis, an encrypted Redis connection, and real WhatsApp sending.
2. **A safety check.** With the "aws" profile, the app **refuses to start** if a secret
   still has a local test value (like `owner-pass-123`) or is shorter than 12 characters.
3. **Graceful shutdown.** When the app is stopped (for example, AWS replaces it with a
   new version), it first finishes requests that are already running, for up to 20 seconds.

See the safety check stop the app (Windows cmd):

```bat
docker compose up -d --build
docker compose run --rm -e SPRING_PROFILES_ACTIVE=aws -e REDIS_SSL=false app
```

It stops with:

```
Not safe to start on AWS: JWT_SECRET still has the local test value; OWNER_PASSWORD still has the local test value; ...
```

That is the point: these values are written in our code, so they must never protect a real system.

See graceful shutdown:

```bat
docker compose stop app
docker compose logs app --tail 5
```

You see `Commencing graceful shutdown` and then `Graceful shutdown complete`.

### Part B: upload the image to ECR (needs an AWS account)

**Once, to prepare:**

1. **AWS account.** If you don't have one: aws.amazon.com > Create an AWS Account.
2. **Don't use the "root" login for daily work.** In the AWS console, open **IAM Identity Center**
   (or IAM) and create a user for yourself with administrator rights. Turn on MFA (a code on your phone).
3. **Budget alert.** Billing > Budgets > Create budget > a monthly amount you're comfortable with,
   with an e-mail alert. Do this before anything else costs money.
4. **AWS CLI v2.** Install it from the AWS website ("Install or update the AWS CLI", Windows installer),
   open a new cmd window and check:

```bat
aws --version
```

5. **Log the CLI in, as a named profile.** (Updated in Milestone 18.)

```bat
aws login --profile shop
set AWS_PROFILE=shop
aws sts get-caller-identity
```

The last command shows your account number. If it is your shop account, you're ready.
Run `set AWS_PROFILE=shop` again in every new cmd window: the script stops without it.

**Upload (every new version):**

```bat
scripts\push-to-ecr.cmd v1
```

It shows the profile and account and asks you to type `yes`. The script uses the Mumbai region (`ap-south-1`), close to Indian shops. For another region,
first run for example `set AWS_REGION=eu-west-1`. It:

1. finds your AWS account,
2. creates the `order-service` repository the first time (versions can't be overwritten,
   every image is scanned for known security problems, and only the newest 10 are kept),
3. logs Docker in to ECR,
4. builds the image for `linux/amd64`, the processor type of the AWS servers,
5. uploads it.

Check it's there:

```bat
aws ecr describe-images --repository-name order-service --region ap-south-1
```

You can also see it in the AWS console: **Elastic Container Registry > Repositories > order-service**,
including the security scan result.

For the next version use a new name: `scripts\push-to-ecr.cmd v2`.

### What changed

| File | Change |
|---|---|
| `src/main/resources/application-aws.properties` | New: settings used only on AWS. |
| `config/ProductionSafetyCheck.java` | New: refuses to start on AWS with test secrets. |
| `application.properties` | Graceful shutdown (20 seconds). |
| `scripts/push-to-ecr.cmd` | New: build and upload the image to ECR. |
| `scripts/ecr-lifecycle-policy.json` | New: keep only the newest 10 images. |
| `docs/AWS-PLAN.md` | New: which AWS service replaces each container, the steps, and costs. |

### Design decisions (the "why")

1. **Managed AWS services instead of running our own containers for the database, cache and Kafka.**
   AWS does the backups, updates and restarts. A small team should spend its time on the shop
   features, not on looking after servers.
2. **One image for everywhere.** The image on AWS is built from the same Dockerfile as on your
   computer. Only the settings differ (environment variables + the "aws" profile). What you
   tested locally is what runs on AWS.
3. **A Spring profile for AWS** instead of a second copy of every setting. `application-aws.properties`
   only lists what is different, and removes the local defaults so a forgotten setting stops the
   app at once instead of connecting to the wrong place.
4. **Refuse to start rather than run unsafely.** The local test secrets are in our code, which
   other people can read. A clear error at startup is much better than an app on the internet
   that anyone could log in to.
5. **Version names can never be reused ("immutable tags").** `v1` always means the same image.
   If something goes wrong with `v2`, going back to `v1` gives exactly what ran before.
6. **Scan on upload.** ECR checks the image for known security problems in Java and Ubuntu packages.
7. **Keep only 10 images.** Old images are deleted automatically, so storage costs stay tiny.
8. **Build for `linux/amd64`.** The AWS servers we'll use have Intel/AMD processors. Naming it
   explicitly means the image works there even if you later build on a different computer
   (for example a Mac with an Apple chip).
9. **Graceful shutdown.** AWS replaces the app's copies one by one during an update. Without it,
   an owner confirming an order at that moment could get an error.
10. **Mumbai region.** Shops and customers are in India, so a nearby region answers faster.

Test count now: **146 tests, all passing** (3 new for the safety check). I also checked it in
Docker: the "aws" profile with test secrets stops the app, the same profile with real-looking
values starts it, and stopping it shows the graceful shutdown. I could not run the ECR upload
myself, because it needs your AWS account. If any step of the script fails, send me its output.

## Milestone 17: safer logins for shop owners

Goal: **owners can change their password, and stay logged in without typing it every hour**,
while a stolen token is useless quickly.

### How it works: two tokens

| | Access token | Refresh token |
|---|---|---|
| What it is | The signed JWT from Milestone 7 | A long random string |
| Lives | **15 minutes** (was 1 hour) | **30 days** |
| Sent | On every request (`Authorization: Bearer ...`) | Only to `/api/auth/refresh` |
| Stored by us | Nowhere (the signature proves it) | Only its SHA-256 hash, in `refresh_tokens` |

```
Login (password) --> access token + refresh token
     ... 15 minutes later the access token runs out ...
POST /api/auth/refresh (refresh token) --> NEW access token + NEW refresh token
                                           (the old refresh token is now dead)
```

The iPhone app does this quietly, so the owner only types the password again after 30 days
without using the app, after logging out, or after a password change.

New endpoints:

| Request | Body | Answer |
|---|---|---|
| `POST /api/auth/refresh` | `{"refreshToken":"..."}` | New tokens, or 401 "Your session has ended. Please log in again." |
| `POST /api/auth/logout` | `{"refreshToken":"..."}` | 204: this device is logged out |
| `POST /api/auth/change-password` (needs the access token) | `{"currentPassword":"...","newPassword":"..."}` | New tokens for this device; every other device is logged out |

New password rules: 12 to 72 characters, different from the current one, and not containing the username.

### Try it (Windows cmd)

```bat
:: 1. Rebuild and start
docker compose up -d --build

:: 2. Log in: note the new "refreshToken" and "expiresIn":900 (15 minutes)
curl -X POST http://localhost:8080/api/auth/login -H "Content-Type: application/json" -d "{\"username\":\"owner\",\"password\":\"owner-pass-123\"}"
```

Copy the two tokens from the answer into variables (paste your own values, no quotes):

```bat
set TOKEN=eyJ...the accessToken...
set REFRESH=the refreshToken
```

```bat
:: 3. Get new tokens WITHOUT the password
curl -X POST http://localhost:8080/api/auth/refresh -H "Content-Type: application/json" -d "{\"refreshToken\":\"%REFRESH%\"}"

:: 4. Use the same refresh token AGAIN: refused, it works only once
curl -X POST http://localhost:8080/api/auth/refresh -H "Content-Type: application/json" -d "{\"refreshToken\":\"%REFRESH%\"}"
```

Step 4 answers 401. Because an already-used token came back, the app assumes it was copied and
**ends all of this owner's sessions**, so the tokens from step 3 stop working too. Log in again
(step 2) and set `TOKEN` and `REFRESH` again before step 5.

```bat
:: 5. Change the password (wrong current password first: 400)
curl -X POST http://localhost:8080/api/auth/change-password -H "Authorization: Bearer %TOKEN%" -H "Content-Type: application/json" -d "{\"currentPassword\":\"nope\",\"newPassword\":\"my-new-strong-pass\"}"
curl -X POST http://localhost:8080/api/auth/change-password -H "Authorization: Bearer %TOKEN%" -H "Content-Type: application/json" -d "{\"currentPassword\":\"owner-pass-123\",\"newPassword\":\"my-new-strong-pass\"}"

:: 6. The old password and the old refresh token no longer work; the new password does
curl -X POST http://localhost:8080/api/auth/login -H "Content-Type: application/json" -d "{\"username\":\"owner\",\"password\":\"owner-pass-123\"}"
curl -X POST http://localhost:8080/api/auth/refresh -H "Content-Type: application/json" -d "{\"refreshToken\":\"%REFRESH%\"}"
curl -X POST http://localhost:8080/api/auth/login -H "Content-Type: application/json" -d "{\"username\":\"owner\",\"password\":\"my-new-strong-pass\"}"

:: 7. What the database keeps: only hashes, and why each token ended
docker compose exec postgres psql -U orders -d orders -c "select id, owner_id, left(token_hash,12), revoke_reason from refresh_tokens order by id;"
```

You see the reasons `USED` and `PASSWORD_CHANGED` (and `LOGOUT` after a logout), but never a real token.

**Note:** the owner password is now `my-new-strong-pass`. Changing `OWNER_PASSWORD` in
`compose.yaml` won't undo that, because the first owner is only created when there is none.
To start fresh with `owner-pass-123`: `docker compose down -v`, then `docker compose up -d`.

### What changed

| File | Change |
|---|---|
| `V10__refresh_tokens.sql` | New table: hash, owner, expiry, when and why it ended. |
| `auth/RefreshToken.java`, `RefreshTokenRepository.java` | The table in Java; "end all sessions of an owner" in one UPDATE. |
| `auth/RefreshTokenService.java` | Makes, checks, rotates and ends refresh tokens; detects a reused token. |
| `auth/AuthService.java`, `AuthController.java` | `refresh`, `logout`, `change-password`. |
| `auth/LoginResponse.java` | Adds `refreshToken` and `refreshExpiresIn` (owners only). |
| `auth/ShopOwner.java` | `changePassword`. |
| `auth/SecurityConfig.java` | Refresh and logout are open (the refresh token is the proof); change-password needs an owner. |
| `application.properties` | Access tokens 15 minutes; refresh tokens 30 days. |
| `common/GlobalExceptionHandler.java` | 401 for ended sessions, 400 for password mistakes. |

### Design decisions (the "why")

1. **Two tokens instead of one long one.** The access token is checked by its signature alone,
   with no database lookup, so it is fast, but it can't be cancelled before it runs out.
   Keeping it at 15 minutes limits the damage if one leaks. The refresh token lives longer
   but is checked in the database on every use, so it *can* be cancelled at any moment.
2. **Store only a hash of each refresh token.** Like passwords: a stolen copy of the table can't log anyone in.
3. **SHA-256, not BCrypt, for that hash.** BCrypt is slow on purpose, because people choose
   guessable passwords. Our tokens are 256 random bits, impossible to guess, and a fast hash
   lets us find a token by its hash.
4. **Each refresh token works once ("rotation").** Every refresh gives a new one and ends the old one.
5. **A used token that comes back means a copy exists, so end all sessions.** We can't tell
   whether the real owner or a thief sent it, so we log everyone out. The real owner just logs in
   again; the thief is out. A token that ended because of logout or a password change only gets
   "please log in again", so a normal logout never logs out your other devices.
6. **Lock the token row while using it** (`SELECT ... FOR UPDATE`). If the same token arrives twice
   at the same moment, the second waits and then sees it is used, instead of both getting new tokens.
7. **Changing the password needs the current password**, so someone holding an unlocked phone
   can't lock the owner out. It ends every *other* session, and the device that changed it gets
   fresh tokens, so the owner isn't thrown out there.
8. **400, not 401, for a wrong current password.** For the app, 401 means "you're logged out, show the
   login screen". A typo in the current password must not log the owner out.
9. **Admins get no refresh token.** Admin accounts can create shops, so they log in each time;
   one less long-lived secret to protect.
10. **Known gap:** after a password change, an access token that was already issued still works
    until its 15 minutes end. Closing that would mean a database check on every request; 15 minutes
    is the usual trade-off.

Test count now: **162 tests, all passing** (16 new: rotation, reuse ends all sessions, logout ends one
session, password change ends the others, password rules, 400 vs 401, admin without refresh token,
and unit tests for the token service). Also checked live in Docker.

## Milestone 18: on AWS, the database, the cache and the secrets

Goal: **create the PostgreSQL database (RDS), the Valkey cache (ElastiCache) and one secret
with all passwords (Secrets Manager) in your AWS account**, using as few credits as possible.
The app itself comes to AWS in Milestone 20, so it can't connect to them yet. In this milestone
we check that each piece is created and "available", and then **delete everything again**.

### Before you start: the cost

| While it exists | About |
|---|---|
| per hour | $0.035 |
| one 3-hour practice session | $0.10 |
| a whole month, never deleted | $25 |

Your $100 credits must last until June 2027 and also pay for Milestones 19 to 21, so
**always run `delete-all.ps1` at the end of a session**. The details are in [docs/AWS-PLAN.md](AWS-PLAN.md).

### What gets created

```
default VPC (already in your account, free)
  order-app-sg   firewall for the app (Milestone 20)
  order-data-sg  firewall for the database and cache: only order-app-sg may connect
  order-db       RDS PostgreSQL 17, db.t4g.micro, 20 GB, encrypted, no public address
  order-cache    ElastiCache Serverless Valkey, limited to 1 GB
  order-service/app   one secret: database password, JWT secret, owner and admin passwords, addresses
```

### Try it (Windows cmd)

Each step is a small PowerShell script in `scripts\aws`. Open them in Notepad to read what they do:
each one is commented line by line. They are safe to run twice: they skip what already exists.

**Step 0: choose your shop account in this window (every time you open a new cmd window)**

Your computer may also have keys for another, older AWS account (the "default" profile).
So every script **stops** unless you choose the profile of your new shop account first:

```bat
set AWS_PROFILE=shop
aws sts get-caller-identity
```

Check: the 12-digit `Account` number is your **new** shop account (the one in the AWS console,
top right). If it says you're not logged in, run `aws login --profile shop` and try again.
`set` only lasts for this window, so do this again in every new window.

Each script that changes something shows the profile, account and region, and asks
`Is this your NEW shop account? Type yes to go on`. Look at the account number, then type `yes`.
All scripts use Mumbai (`ap-south-1`) unless you `set AWS_REGION=...`.

**Step 1: firewalls (free, a few seconds)**

```bat
powershell -ExecutionPolicy Bypass -File scripts\aws\1-network.ps1
```

Check: green `OK` lines, ending with `port 5432 open for order-app-sg only` and `port 6379 ...`.

**Step 2: the secret (a few seconds)**

```bat
powershell -ExecutionPolicy Bypass -File scripts\aws\2-secret.ps1
```

Check: `OK: created with: DB_USERNAME, DB_PASSWORD, JWT_SECRET, ...`. AWS made strong random passwords.
To see them (for example the owner password, needed in Milestone 20):

```bat
aws secretsmanager get-secret-value --secret-id order-service/app --query SecretString --output text
```

**This one prints real passwords.** Use it only when you need a password yourself, never copy its
output to anyone (Claude included), and close the window afterwards.

**Step 3: the database (about 10 minutes, the window waits quietly)**

```bat
powershell -ExecutionPolicy Bypass -File scripts\aws\3-database.ps1
```

Check: `OK: ready at order-db....rds.amazonaws.com` and `OK: DB_URL saved`. In the AWS console you
can also see it under **Aurora and RDS > Databases > order-db**, status "Available".

**Step 4: the cache (a few minutes)**

```bat
powershell -ExecutionPolicy Bypass -File scripts\aws\4-cache.ps1
```

Check: `OK: ready at order-cache-....serverless.aps1.cache.amazonaws.com:6379`.

**Step 5: look at everything, with the cost per hour**

```bat
powershell -ExecutionPolicy Bypass -File scripts\aws\status.ps1
```

Check: two security groups, the secret now with `DB_URL, REDIS_HOST, REDIS_PORT` at the end,
database `available`, cache `available`, and about `$0.035 an hour`.

**Step 6: delete everything (about 10 minutes)**

```bat
powershell -ExecutionPolicy Bypass -File scripts\aws\delete-all.ps1
```

It shows the account and asks you to **type the 12-digit account number** (not just "yes"),
so you can't delete in the wrong account by accident. Then run `status.ps1` again: every line says `not there`, and the cost is `$0.000 an hour`.

If any step prints red text or `STOPPED`, stop there and copy the whole window's text to Claude.
That text never contains passwords: the scripts hand secrets to AWS in a temporary file, not on
the command line, and hide any secret value in an error message (`***`). On the new Free plan,
AWS sometimes refuses a size or feature; AWS's reason in that text tells us what to change.

**Only want a break of a few days?** Stop the database instead of deleting it. You then pay only
for its disk (about $0.004 an hour), but AWS **starts it again by itself after 7 days**:

```bat
aws rds stop-db-instance --db-instance-identifier order-db
aws rds start-db-instance --db-instance-identifier order-db
```

The cache can't be stopped. Delete it with
`aws elasticache delete-serverless-cache --serverless-cache-name order-cache`, and make it again with step 4.

### What changed

| File | Change |
|---|---|
| `scripts/aws/common.ps1` | Shared helpers: stops without `AWS_PROFILE`, shows the account and asks before changes, region, names, the secret. |
| `scripts/aws/1-network.ps1` ... `4-cache.ps1` | The four creation steps. |
| `scripts/aws/status.ps1` | What exists now, and its cost per hour. |
| `scripts/aws/delete-all.ps1` | Deletes everything (asks first). |
| `docs/AWS-PLAN.md` | The Free plan facts, the cost table, the default VPC, and Kafka without MSK. |

No Java code changed: the "aws" profile from Milestone 16 already reads every value from
environment variables, and the secret uses exactly those names.

### Design decisions (the "why")

1. **The default VPC plus security groups, not a new private network.** Private subnets need a
   NAT gateway for the app to reach Meta's API, which costs about $40 a month, more than everything
   else together. The database and cache still have **no public address**, and their firewall only
   lets in the app.
2. **Firewall by group, not by address.** `order-data-sg` allows "anything in `order-app-sg`", not an
   IP address. App copies on AWS get new addresses every time they start, and the rule still fits.
3. **One secret with every setting, named like the environment variables.** In Milestone 20, ECS
   copies each value into the app's environment. One secret costs $0.40 a month instead of one per value.
4. **AWS makes the passwords.** Nobody types or sees them while creating, and they never go into
   a file or the code. The scripts pass secrets to AWS through a temporary file that is deleted
   straight away, never on the command line. That keeps passwords out of error messages (which you
   may share when asking for help) and out of the list of running programs. It also avoids Windows
   PowerShell breaking JSON quotes on a command line.
5. **The smallest database: db.t4g.micro, single zone, 1 day of backups.** Enough for a first shop.
   A second zone (Multi-AZ) doubles the price; we can switch it on later with one setting, without
   losing data.
6. **PostgreSQL 17, the same major version as `compose.yaml`.** What the tests ran against on your
   computer is what runs on AWS.
7. **Encrypted everywhere.** The database disk is encrypted, `DB_URL` has `sslmode=require`, and the
   cache only accepts encrypted connections (that's why the "aws" profile sets `REDIS_SSL=true`).
8. **Serverless Valkey with limits.** It's the cheapest cache for a small amount of data, and the
   1 GB and 1000-units-a-second limits make a runaway bill impossible.
9. **The scripts refuse to guess the account.** Without `AWS_PROFILE` they stop, and before any
   change they show which account they're about to change. A computer with keys for two AWS
   accounts could otherwise create or delete things in the wrong one. Deleting needs the account
   number typed, because it can't be undone.
10. **Scripts that can be re-run, and a delete script.** Building takes about 15 minutes and costs
   cents, so we don't leave things running "just in case".
11. **Kafka without MSK.** MSK is paid-plan only, so Milestone 19 runs the same Kafka image as
    `compose.yaml` in a small container.

**How I checked it:** I can't reach your AWS account, so I ran every script against a pretend
`aws` command that answers like AWS does. That checked the order of steps, re-running, the secret
being updated, the right values going to each command, and delete-all. The real AWS run is yours.
Test count is unchanged: **162 tests, all passing**.

## Milestone 19: Kafka on AWS

Goal: **run Kafka in your AWS account**, ready for the app in Milestone 20, at the lowest cost,
and with a **stop and start** path so you don't have to delete it between sessions.

Amazon's own Kafka service (MSK) is not on the Free plan. So we run the same `apache/kafka`
image as `compose.yaml` on one small server (EC2) of our own.

### What gets created

```
order-kafka        EC2 server t4g.small (2 vCPU ARM, 2 GB), Amazon Linux 2023, 8 GB encrypted disk
                   in order-data-sg: only the app may connect, on port 9092
                   Docker + apache/kafka:4.1.1, data kept on the server's disk
order-kafka-role   permission for AWS Systems Manager to run the check commands (no SSH key, no open port)
port 9092 rule     added to order-data-sg (for the app only)
KAFKA_BOOTSTRAP_SERVERS   added to the secret, e.g. 172.31.5.10:9092
```

### Cost

| | Per hour |
|---|---|
| Kafka server running, t4g.small (server + public address + disk) | about $0.017 |
| Kafka server running, t3.small (only if AWS had no t4g.small) | about $0.028 |
| Kafka server **stopped** (disk only) | about $0.001 |

A whole month running day and night would be about $12 (t4g.small) or $20 (t3.small); stopped, about $0.75.
`status.ps1` shows which type you got.

If `kafka-start.ps1` says AWS has no free server of that type in its zone: your data is safe on the
disk, but a stopped server can't move to another zone. Try again in 30 to 60 minutes.

### Do the database and cache need to be running?

**No.** Kafka only needs the firewalls (step 1) and the secret (step 2). The database can be
stopped and the cache deleted while you do this milestone.

### Try it (Windows cmd)

**Step 0 (every new window):**

```bat
set AWS_PROFILE=shop
aws sts get-caller-identity
```

Check: your new shop account number. If you unzipped a new copy, unzip it over the old folder;
everything you created already stays as it is.

**Step 5: the Kafka server (about 2 minutes)**

```bat
powershell -ExecutionPolicy Bypass -File scripts\aws\5-kafka.ps1
```

Check: green `OK` lines, `running, private address 172.31....` and `KAFKA_BOOTSTRAP_SERVERS saved`.
Sometimes AWS has no t4g.small free in a zone for a while. The script then prints AWS's reason in
yellow and tries the next zone (the database's zone first). If no zone has a t4g.small, it tries
**t3.small** (Intel, same 2 vCPU and 2 GB, about $0.011 an hour more) in each zone. Those yellow
lines are normal. It's safe to run the script again after any
stop: it reuses the firewall rule, role and instance profile that already exist.
The server then installs Docker and Kafka by itself, which takes about **3 more minutes**.

**Step 6: test Kafka (wait 3 minutes after step 5)**

```bat
powershell -ExecutionPolicy Bypass -File scripts\aws\6-kafka-check.ps1
```

Check: the last lines are

```
== 5. Reading back everything in setup-check:
hello from milestone 19, 2026-12-24 07:56:55 UTC, check 612530766
...
CHECK RESULT: PASS
   OK: Kafka works: the message written just now was read back.
```

The check first waits up to 2 minutes for Kafka to answer, writes one new message with the time
and a random number, and only says OK if **that** message comes back. Lines with `WARN` while Kafka
starts are normal.

- `NOT READY YET`: Kafka is still installing or starting. Wait 3 minutes and run it again.
- `FAILED`, or `NOT READY` after 10 minutes: it then shows the container's state (including how
  often it restarted) and Kafka's last log lines. Copy the whole window to Claude; it holds no passwords.

**Stop and start (to save credits between sessions):**

```bat
powershell -ExecutionPolicy Bypass -File scripts\aws\kafka-stop.ps1
powershell -ExecutionPolicy Bypass -File scripts\aws\kafka-start.ps1
```

Try it: stop, start, then run step 6 again. You see the "hello" lines from **before** the stop too:
they were kept. What stopping means:

- **Kept:** the disk, so all topics and unread events, and the private address (the secret stays right).
- **While stopped:** nothing is lost, but nothing can be sent. From Milestone 20 on, if the app runs
  while Kafka is stopped, WhatsApp status updates made in that time are not sent. The order changes
  themselves are still saved.
- Unlike the database, a stopped server **stays stopped** until you start it.

**Everything at once:**

```bat
powershell -ExecutionPolicy Bypass -File scripts\aws\status.ps1
```

shows the Kafka server too, with its state and the cost per hour. `delete-all.ps1` now also deletes
the Kafka server (with its data) and its role.

### What changed

| File | Change |
|---|---|
| `scripts/aws/5-kafka.ps1` | New: firewall rule, role, the server (tries each zone if one has no capacity), the address in the secret. |
| `scripts/aws/kafka-userdata.sh` | New: what the server runs on its first start (Docker + Kafka). |
| `scripts/aws/6-kafka-check.ps1`, `kafka-check.sh` | New: waits for Kafka, writes a new message and passes only if it reads that message back (through Systems Manager). |
| `scripts/aws/kafka-stop.ps1`, `kafka-start.ps1` | New: stop and start, keeping the data. |
| `scripts/aws/1-network.ps1` | Also opens 9092 (for new setups; 5-kafka adds it to existing ones). |
| `scripts/aws/status.ps1`, `delete-all.ps1` | Include the Kafka server and its role. |
| `scripts/aws/common.ps1` + every script | Any unexpected error now stops the script with a short "STOPPED" message. |
| `docs/AWS-PLAN.md` | Kafka on EC2, costs, and what can be stopped. |

### Design decisions (the "why")

1. **A server (EC2), not a container service (Fargate), for Kafka.** Kafka must keep its data, and
   its address must not change. An EC2 server keeps both its disk and its private address through
   stop and start. A Fargate container loses its disk and gets a new address every time.
2. **The same image as on your computer.** `apache/kafka:4.1.1` with almost the same settings as
   `compose.yaml`, so nothing new to learn and the app needs no change.
3. **t4g.small (ARM) first, t3.small (Intel) as a fallback.** Both are on AWS's Free plan list (the
   script asks AWS to confirm for your account). The ARM one costs half as much; 2 GB is enough for
   Kafka with 512 MB of Java memory. The Kafka image is built for both, so nothing else changes.
   "Standard" CPU credits: if Kafka ever used a lot of CPU for a long time, it gets slowed down
   instead of AWS charging extra.
4. **Only the app can reach it.** It sits in `order-data-sg` like the database: port 9092, only from
   `order-app-sg`. No port is open to the internet, not even SSH.
5. **A public address only for downloads.** Without one, the server can't download Docker and Kafka
   (a NAT gateway would cost about $40 a month). Having an address doesn't open anything: the
   firewall still lets nothing in.
6. **Checks through Systems Manager instead of SSH.** No key to lose, no port 22 to open. AWS runs the
   commands for us and shows the output.
7. **Data on the server's disk, survives stop and start.** Events waiting to be sent are kept, which
   is the point of Kafka. Kafka deletes events older than 7 days, so the disk never fills.
8. **One Kafka, no copies.** Real systems run 3 Kafka servers so one can fail. For one shop that
   would triple the cost; if this server fails, only status messages wait. A good upgrade later.
9. **Not encrypted inside the network (plaintext on 9092).** Only the app can reach Kafka, inside
   AWS's network, and the events hold order status and customer name and phone, no passwords.
   Turning on TLS is a possible later step.
10. **Scripts stop on any unexpected error.** Windows PowerShell normally continues with the next
    line after some errors; every script now stops instead, so a half-finished step can't go on.

**How I checked it:** the Kafka settings and the check commands ran against a real Kafka container
here: the test message was written and read, and it was still there after a restart. The scripts
ran against the strict pretend `aws` (exact arguments checked, including the server request).
The real AWS run is yours. Test count is unchanged: **162 tests, all passing**.

## Milestone 20: the app on AWS, with an https address

Goal: **the app runs on AWS** and answers at an **https** address that Meta can call in Milestone 21,
with no domain to buy, and **one command to start everything and one to stop everything**.

```
Internet --https--> API Gateway --VPC link--> app on ECS Fargate --> database, cache, Kafka
          https://abc123.execute-api.ap-south-1.amazonaws.com
```

### Why no domain is needed

HTTPS needs a certificate for a name. **API Gateway** gives every API its own name,
`https://<id>.execute-api.ap-south-1.amazonaws.com`, with a valid certificate from AWS. Meta and
an iPhone accept it. A load balancer can't do that: its own name gets no certificate, so it
needs a domain. (With your own domain later, see `docs/AWS-PLAN.md`: nothing else changes.)

### What gets created (by `7-app.ps1`, once)

| Name | What it is | Cost |
|---|---|---|
| `order-app` (ECS service on Fargate) | 1 copy of the app: 0.5 vCPU, 1 GB, Intel/AMD (x86) | about $0.031 an hour running (with its public address), $0 at 0 copies |
| `order-api` + `order-link` (API Gateway) | the https address, and its door into our network | $1.05 per million requests |
| `order.internal` (Cloud Map) | private address book: the app writes its address there when it starts | about $0.50 a month |
| `order-app-exec-role` (IAM) | lets ECS pull the image, write the log and read **only** our secret | free |
| `order-link-sg` + a port 8080 rule on `order-app-sg` | only API Gateway may call the app | free |
| `/ecs/order-app` (CloudWatch Logs) | the app's log, kept 7 days | cents |

### Cost

| | Per hour |
|---|---|
| **Everything running** (app, database, cache, Kafka t4g.small) | **about $0.08** (about $2 a day) |
| Same with Kafka on t3.small | about $0.09 |
| **Everything stopped** (`stop-all.ps1`) | **about $0.006** (about $0.14 a day) |

A 3-hour practice session costs about $0.25. `status.ps1` shows the cost of what exists right now.

### Try it (Windows cmd)

**Every new window:**

```bat
set AWS_PROFILE=shop
aws sts get-caller-identity
```

Check: your new shop account number. Unzip this milestone over your old folder; everything you
already created on AWS stays.

**Step 0: upload the app's image (Milestone 16's script, first time only; Docker Desktop running)**

```bat
scripts\push-to-ecr.cmd v1
```

Check: it ends with `Done. Your image is: ...order-service:v1`. It takes 5 to 10 minutes the
first time. Each version name can be used only once: for a new version later, use `v2`, `v3`...

Docker may print `WARNING! Your password will be stored unencrypted in ...order-ecr-login...`. That is
expected: ECR's login is too long for the Windows password store ("The stub received bad data"), so
the script logs in with a temporary Docker settings folder and deletes it right after the upload,
also if the upload fails. Your normal Docker settings are not changed. If it stopped before, just
run the same command again: it reuses the repository that was already created.

**Step A: start the database, cache and Kafka (about 10 minutes)**

```bat
powershell -ExecutionPolicy Bypass -File scripts\aws\start-all.ps1
```

Check: green `OK` lines for the Kafka server, database and cache, and then
`The app is not set up yet. Next: ... 7-app.ps1` (that is right the first time).

**Step 7: the app and its https address (about 5 to 10 minutes the first time)**

```bat
powershell -ExecutionPolicy Bypass -File scripts\aws\7-app.ps1
```

Check: green `OK` lines, `https address: https://....execute-api.ap-south-1.amazonaws.com`, then

```
== Waiting until the app runs (usually 2 to 4 minutes)...
   tasks running: 0 of 1, new version: IN_PROGRESS
   tasks running: 1 of 1, new version: COMPLETED
   OK: the app runs (order-service:v1)
```

If the app can't start, it says `FAILED` and shows what ECS says, why the app stopped, and the app's
last log lines. Copy the whole window to Claude; it holds no passwords.

**Step 8: test it through the https address**

```bat
powershell -ExecutionPolicy Bypass -File scripts\aws\8-app-check.ps1
```

Check: every line is `OK` and it ends with

```
CHECK RESULT: PASS
   OK: the app works at https://....execute-api.ap-south-1.amazonaws.com
   Meta's webhook address (Milestone 21): https://.../api/whatsapp/webhook
```

It checks health, the owner login (password from the secret, never shown), the orders list with a
token (so the database works) and without one (must be refused), and Meta's webhook test with the
right and a wrong token. It says PASS only if **all** of them pass. Try the address in your browser
too: `https://<your address>/api/health` shows `"status":"UP"`.

**Step B: stop everything when you are done (always!)**

```bat
powershell -ExecutionPolicy Bypass -File scripts\aws\stop-all.ps1
powershell -ExecutionPolicy Bypass -File scripts\aws\status.ps1
```

Check: `app stopped (0 copies)`, then status shows the Kafka server `stopped`, the database
`stopping` or `stopped`, no cache, and `about $0.006 an hour`.

**Next time:** `start-all.ps1` starts everything, the app included (about 10 minutes), then
`8-app-check.ps1`. **A new version of the app:** `push-to-ecr.cmd v2`, then `7-app.ps1 v2`.
The old version keeps answering until the new one runs.

**If AWS has no room in a zone.** `start-all.ps1` starts the **database first**. If AWS has no
database server of its size free in its zone (`InsufficientDBInstanceCapacity`), it stops before
starting anything else. If the database starts but the Kafka server can't, it stops the database
again, so nothing is left using credits. Either way your data is safe: try again in 30 to 60 minutes.
Fargate picks any zone that has room by itself.

**If the database still can't start after waiting:**

```bat
powershell -ExecutionPolicy Bypass -File scripts\aws\db-rescue.ps1
```

A stopped database is tied to its zone, and AWS allows only one change while it is stopped: its
size. So the script tries, in this order, and stops at the first one that works:

1. start it as it is;
2. switch to the other Free plan size (`db.t4g.micro` or `db.t3.micro`, which is Intel and costs a
   little more), same zone and same disk, then start it;
3. only if both fail, and you type `yes`: make a **copy in another zone** (`order-db-2`) from AWS's
   automatic backup, with all data up to when the database was stopped. Then `DB_URL` in the secret
   points to the copy, and every script uses the copy from then on (`status.ps1` shows it).

The old database is **never deleted unless you type** `delete order-db` at the end. If you keep it,
`status.ps1` lists it as `OLD`. Remember that AWS restarts it by itself after 7 days, and that
`delete-all.ps1` deletes it too. Then run `start-all.ps1` again.

### What changed

| File | Change |
|---|---|
| `scripts/push-to-ecr.cmd` | Logs in with a temporary Docker settings folder (fixes "The stub received bad data" on Windows); a rerun reuses the repository. |
| `scripts/aws/7-app.ps1` | New: log, role, firewall, address book, ECS service, https address; waits until the app runs. |
| `scripts/aws/8-app-check.ps1` | New: the strict test through the https address. |
| `scripts/aws/start-all.ps1`, `stop-all.ps1` | New: everything on, everything off, in the right order (database first; a failed start stops what it started). |
| `scripts/aws/db-rescue.ps1` | New: when the database can't start for lack of room: other size, or a copy in another zone. |
| `scripts/aws/common.ps1` | Start, stop and wait helpers shared by all scripts; the app's names. |
| `scripts/aws/4-cache.ps1`, `kafka-start.ps1`, `kafka-stop.ps1` | Use those shared helpers (same behaviour). |
| `scripts/aws/status.ps1`, `delete-all.ps1` | Include the app, https address, address book, log and images. |
| `scripts/aws/test/fake-aws.py` | Pretends ECS, API Gateway, Cloud Map, logs, ECR and IAM roles too. |
| `docs/AWS-PLAN.md` | API Gateway instead of a load balancer, all costs, your own domain later. |

### Design decisions (the "why")

1. **API Gateway instead of a load balancer.** It gives a free https address with a valid certificate,
   so no domain is needed, and it costs per request (pennies for us) instead of about $0.04 an hour
   for a load balancer plus its addresses. It also has a **speed limit** (20 requests a second): a
   stranger hammering the address gets "429" instead of using up your credits.
2. **Fargate, not a server of our own.** The app keeps nothing on disk (the database does that), so
   unlike Kafka it can run anywhere and start fresh each time. Fargate means no server to update,
   and 0 copies costs nothing, which makes "stop everything" one setting.
3. **A private address book (Cloud Map) between them.** Each new app copy gets a new private
   address. ECS writes it into the address book; API Gateway looks it up on each request. That
   way API Gateway always finds the app without a load balancer.
4. **Only API Gateway can call the app.** `order-app-sg` lets in port 8080 only from
   `order-link-sg`. The app's public address is only for downloading its image and calling Meta.
   A NAT gateway would avoid that address but costs about $40 a month.
5. **Secrets go straight from Secrets Manager into the app.** The task definition lists only the
   names of the 15 settings and where they are; ECS reads the values when the app starts. The
   role may read exactly one secret. That is also why `start-all` restarts the app last: the new
   cache address must be in the secret first.
6. **x86, half a processor, 1 GB.** `push-to-ecr.cmd` builds for x86 (`linux/amd64`), which is what
   your PC builds quickly. ARM would be about 40% cheaper, but building for ARM on Windows is slow;
   a later upgrade. Java uses up to 75% of the 1 GB.
7. **Safe updates.** A new version starts while the old one still runs (100% / 200%). If the new
   one keeps crashing, the "circuit breaker" stops trying and goes back to the old version.
8. **Strict checks.** `7-app.ps1` waits until ECS reports the new version running, and
   `8-app-check.ps1` says PASS only if all six checks pass; otherwise both show why.
9. **No health check inside the container.** It would need `curl` added to the image (bigger, more
   to attack). Instead, `8-app-check.ps1` checks the app from the outside, like Meta would.

**How I checked it:** the app ran here with the **AWS profile** and exactly the 15 settings the task
definition gives it (local database, Redis and Kafka), and `8-app-check.ps1` passed against it; with a
wrong password and token in the secret it failed on exactly those checks; with the app down it failed.
All scripts ran against the strict pretend `aws`: first setup, a second run, a new version, a bad
version name, an app that won't start, stop-all, start-all (also with no database capacity),
status and delete-all. The real AWS run is yours. No Java code changed: **162 tests, all passing**.

One thing I could not confirm in advance: AWS's Free plan list names ECS but doesn't name Fargate
separately. If AWS refuses Fargate on your account, `7-app.ps1` stops with AWS's reason, nothing
costly is left running, and we run the app on a small server like Kafka instead.

## Milestone 21: real WhatsApp messages, through AWS

Goal: you send **"Hi" on WhatsApp from your own phone**, Meta passes it to the app on AWS, and
the app sends its **menu back to your phone**. Ordering works as before: reply `1 x2, 3`.

```
your phone --WhatsApp--> Meta --https (signed)--> API Gateway --> app on AWS
your phone <--WhatsApp-- Meta <--Graph API (token)-------------- app on AWS
```

We use **Meta's free test number** (it can message up to 5 numbers you add yourself). Your own
shop number comes later.

### What changed

| File | Change |
|---|---|
| `legal/PrivacyController.java` (+ test) | New page `/privacy`: Meta needs a privacy policy address to put the app "Live". |
| `auth/SecurityConfig.java` | `/privacy` is open to everyone (like the health check). |
| `scripts/aws/9-meta-setup.ps1` | New: asks for Meta's 5 values (the 2 secret ones typed **hidden**), checks them with Meta, saves them in the AWS secret, restarts the app, links your shop, offers 3 sample products. |
| `scripts/aws/10-meta-check.ps1` | New: checks token, webhook and subscription with Meta, then waits for your real "Hi". |
| `scripts/aws/common.ps1`, `8-app-check.ps1` | Shared https helpers (same behaviour). |
| `scripts/aws/test/fake-meta.py`, `send-hi.py` | A pretend Meta, used to test the scripts with the real app. |

Tests: **164, all passing** (2 new for `/privacy`).

### Before you start (Windows cmd, every new window)

```bat
set AWS_PROFILE=shop
powershell -ExecutionPolicy Bypass -File scripts\aws\start-all.ps1
```

**Put version v2 live** (it has the `/privacy` page). This is also how every future update goes:

```bat
scripts\push-to-ecr.cmd v2
powershell -ExecutionPolicy Bypass -File scripts\aws\7-app.ps1 v2
```

Check: `OK: the app runs (order-service:v2)`, and `https://<your address>/privacy` opens in your browser.

### Part A: in Meta's dashboard (your app "Order Service App")

Open https://developers.facebook.com/apps, then **Order Service App**, then **Use cases**, and click
**Customise** next to "Connect with customers through WhatsApp". Meta moves its buttons around
now and then. If a name below is different, look for the closest one.

1. **API Setup** (in the left menu, under Quickstart):
   - **From:** pick Meta's **test number**. If it asks for a WhatsApp Business account, let it create one.
   - Under the number you see the **Phone number ID** and the **WhatsApp Business Account ID**.
     They are not secret: keep the page open, the script asks for them.
   - **To:** click *Manage phone number list*, add **your own WhatsApp number**, and type the code
     WhatsApp sends you. Only numbers on this list can talk to the test number.
2. **Access token.** We recommend a token that **does not expire**:
   - Go to https://business.facebook.com/settings, then **Users**, then **System users**, then **Add**.
     Name it `order-service` and give it the **Admin** role.
   - **Assign assets:** *Apps*: Order Service App with full control. *WhatsApp accounts*: yours, with full control.
   - **Generate token:** app Order Service App, expiry **Never**, and the permissions
     `whatsapp_business_messaging` and `whatsapp_business_management`. Leave the window open with
     the token showing, so you can copy it in step B.
   - The quick alternative is **Generate access token** in API Setup. It **expires within a day**, and
     you then run step B again with a new one.
3. **App secret:** **App settings**, then **Basic**, then **App secret**, then **Show** (Meta asks
   for your Facebook password). The **App ID** is on the same page.

**Never paste the token or the app secret into a chat, an email or a screenshot.** They go only into
the script in step B, where your typing is hidden. If one ever leaks, make a new one in Meta's
dashboard and run step B again.

### Part B: give the values to the app (about 4 minutes)

```bat
powershell -ExecutionPolicy Bypass -File scripts\aws\9-meta-setup.ps1
```

It asks for the App ID, Phone number ID and WhatsApp Business Account ID first. Then it asks for the
**token** and the **app secret**: paste each with a **right-click**, then press Enter. **You see nothing
while you paste. That is on purpose.**

Check: `token works for number +1 555...`, `app secret is right for app 'Order Service App'`, `the app
runs with Meta's values`, `shop 'My Shop' answers messages...`, and then the **Callback URL** and
**Privacy policy URL**. The **verify token** is now in your clipboard. If the menu is empty, it offers to
add Tea, Coffee and Samosa: type `yes`.

### Part C: point Meta at the app

Back in the dashboard (**Use cases**, then **Customise**, then **Configuration**):

1. **Webhook:** FIRST paste the **Verify token** with **Ctrl+V** (step B left it on the clipboard,
   and copying anything else would replace it). THEN copy the **Callback URL** from step B's window
   and paste it. Click **Verify and save**. Meta calls the app at that moment, and the app answers only if the
   token matches (check 5 of `8-app-check.ps1` tests exactly this).
2. **Webhook fields:** find **messages** and switch **Subscribe** on.
3. **App settings**, then **Basic**, then **Privacy policy URL**: paste the privacy address from
   step B and save. If Meta also asks for a *data deletion* address, use the same one.
4. **Live:** switch **App mode** from *In development* to **Live** (at the top of the dashboard, or under
   *Publish*). **Without this, Meta does not send real messages to the app**, only its test button.

### Part D: the real test

```bat
powershell -ExecutionPolicy Bypass -File scripts\aws\10-meta-check.ps1
```

It first checks Meta's side: the token works, the webhook points to **our** address, it is active and
sends `messages`, and the business account sends its messages to this app (the script switches that on
if it is missing). Then it says: *send Hi from your phone*. Press Enter and send **Hi** on WhatsApp to
the test number it shows.

Check: on your **phone**, the menu arrives, and in the window:

```
   app log: ... Sent WhatsApp reply to 91...
CHECK RESULT: PASS
   OK: a real WhatsApp message reached the app on AWS, and the menu was sent back. Look at your phone!
```

Then reply `1 x2` on your phone: you get an order confirmation, and the order is in the database
(`GET /api/orders` as the owner). (Since Milestone 22, `1 x2` puts the items in a cart, and you tap
**Checkout** to place the order.)

If it says `FAIL`, it says why: an expired token, a webhook address that is not ours, `messages` not
subscribed, a wrong app secret, the shop not linked, or no message at all. "No message at all" usually
means the app is still *In development*, or your number is not on the *To* list.

**When you are done:** `stop-all.ps1`, as always. Meta keeps the webhook. If someone writes while the
app is stopped, Meta tries again for up to 7 days, so they get their menu after your next `start-all`.

### Design decisions (the "why")

1. **Secrets are typed hidden, straight into AWS.** `Read-Host -AsSecureString` shows nothing on
   screen. The values go into Secrets Manager through a temporary file, like every other password
   since Milestone 18. They never reach a chat, a file in the project, or the window's text.
2. **Checked with Meta before saving.** The script asks Meta whether the token and the phone number ID
   work, and whether the app secret belongs to the App ID (Meta accepts "App ID|app secret" only if
   it matches). A typo stops it there, before anything is saved.
3. **A token that doesn't expire (system user).** A temporary token stops working after about a day,
   and then replies silently fail. A system user token is Meta's way for servers. It is limited to the
   two WhatsApp permissions.
4. **The app restarts to read the new values.** ECS hands the secret to the app only when it starts, so
   the script starts a new copy (the old one keeps answering until then).
5. **Our own privacy page.** Meta needs one for Live mode. Serving it from the app means no extra
   website. It says what we store (number, name, messages, orders) and why.
6. **The real test is a real message.** `10-meta-check.ps1` passes only when the app's log shows the
   reply was **sent**. It looks for the app's own log lines ("Sent WhatsApp reply", "Rejected ...
   signature", "no shop is linked", ...) and turns each one into a plain reason.
7. **No new code for receiving messages.** The webhook, the signature check, the menu and the orders
   have worked since Milestone 11 and were tested with Meta's message format. This milestone only
   connects them.

**How I checked it:** the real app ran here with its AWS settings and a pretend Meta that answers like
Meta's Graph API. `9-meta-setup.ps1` saved the values, linked the shop and added the 3 products.
`10-meta-check.ps1` switched on the missing subscription, and a signed "Hi" got the real menu back
(Coffee, Samosa, Tea), so it said PASS. A wrong signature, an expired token, a webhook address that
isn't ours, a reply that failed and no message at all each gave FAIL with the right reason. Meta's real
dashboard is yours to click through.

## Milestone 22: a cart on WhatsApp

Customers no longer have to type numbers. **Hi** brings the menu as a list with a **View menu**
button. Each tap puts one of that item in a **cart**, and every answer shows the cart with three
buttons: **Add more**, **Checkout** and **Clear cart**. The cart is kept in the database, so it is
still there after the app restarts or a new version is deployed.

What a customer sees:

```
Hi                  ->  "Welcome to My Shop! Tap View menu ..."      [View menu]
(taps 1. Coffee)    ->  "Added 1 x Coffee.  Your cart: ... Total"   [Add more] [Checkout] [Clear cart]
(taps Add more)     ->  the menu again
2 x3  (typed)       ->  "Added 3 x Tea.  Your cart: ..."            [Add more] [Checkout] [Clear cart]
(taps Checkout)     ->  "Thank you! Your order #1 is placed: ... The shop will confirm your order soon."
```

### What `1 x2` does now

Typing still works, and it means the same items as before. The difference: it **adds them to the
cart** instead of placing the order at once, so the customer can add more and then tap **Checkout**.
Typing `1 x2` twice gives 4 of item 1. The words **cart**, **checkout** and **clear** also work as
typed messages, for phones or WhatsApp versions that don't show buttons.

### Try it (Windows cmd)

Every new window first:

```bat
set AWS_PROFILE=shop
```

1. Start everything and put the new version on AWS (about 10 minutes, about $0.08 an hour while on):

   ```bat
   powershell -ExecutionPolicy Bypass -File scripts\aws\start-all.ps1
   scripts\push-to-ecr.cmd v3
   powershell -ExecutionPolicy Bypass -File scripts\aws\7-app.ps1 v3
   ```

   `7-app.ps1 v3` adds the cart table to the database by itself (Flyway, migration V11) when v3 starts.

2. Check it:

   ```bat
   powershell -ExecutionPolicy Bypass -File scripts\aws\8-app-check.ps1
   ```

   Check: `== Testing https://abc123.execute-api.ap-south-1.amazonaws.com (version v3)` and at
   the end `CHECK RESULT: PASS`. If it says `version v2`, ECS was still switching: wait a minute and
   run it again.

3. On your phone, send **Hi** to the test number. Check each of these:
   - The menu arrives with a **View menu** button. Tap it, then tap an item: you get "Added 1 x ..."
     and three buttons.
   - **Add more** shows the menu again. Type `2 x3`: the cart now has both items and the right total.
   - **Stop and start the app** (optional, to see the cart survive): run `stop-all.ps1`, then
     `start-all.ps1`, then type `cart`. Your cart is still there.
   - **Checkout** places the order and empties the cart. Tapping **Checkout** again says "Your cart is
     empty", so an old button never makes a second order.
   - **Clear cart** empties it and shows the menu.

4. As the owner, `GET /api/orders` shows the new order, exactly like a typed order before.

**If the cache fails to start** (`FAILED: AWS could not create the cache`): the script now stops at
once, prints AWS's own reason under `AWS says:`, and deletes the failed cache (it costs nothing).
Copy the window's text to Claude. Running `start-all.ps1` again makes a new cache: it no longer says
"cache already there" for a failed one. Until then the database and Kafka server may be running, so
run `stop-all.ps1` if you are stopping for now.

If AWS's reason is *"You do not have permissions to create a VPC endpoint"*, the script also asks AWS
(with `--dry-run`, which creates nothing) whether your login may create one. "NOT allowed" means a
rerun would fail the same way, so the script stops. Only reasons from **this** try are shown; if AWS
hasn't written one yet after a minute, it says so instead of showing an old one.

### If the serverless cache keeps failing: a small "node" cache

There are two kinds of ElastiCache, and both work with the app unchanged (Valkey, encrypted):

| | serverless (default) | node |
|---|---|---|
| What it is | AWS sizes it for you | one small server, `cache.t4g.micro` (0.5 GB) |
| Cost in Mumbai | from about $0.009 an hour | $0.016 an hour (about $0.007 more) |
| How the app reaches it | through a "VPC endpoint" AWS makes for it | its network card sits in our own subnets |
| Ready after | about 5 minutes | about 5 to 15 minutes |

The node kind needs no VPC endpoint, which is what the serverless one failed on. Switch once:

```bat
powershell -ExecutionPolicy Bypass -File scripts\aws\4-cache.ps1 node
powershell -ExecutionPolicy Bypass -File scripts\aws\start-all.ps1
```

Check: `4-cache.ps1 node` ends with `OK: node cache ready at master.order-cache...`, and `start-all`
says `cache already there (node, available)` and then starts the rest. The choice is remembered
(`CACHE_TYPE` in the secret), so every later `start-all` makes a node cache, and `stop-all` deletes it
like before. If AWS has no room for `cache.t4g.micro`, the script tries `cache.t3.micro`
($0.0168 an hour). To go back: `stop-all.ps1`, then `4-cache.ps1 serverless`.

### What changed

- `db/migration/V11__whatsapp_carts.sql`: a new table `whatsapp_cart_items`, one row per shop,
  customer and product, with the quantity (1 to 99).
- `whatsapp/CartService.java` and `CartItemRepository.java`: add to the cart, read it, check out,
  clear it.
- `whatsapp/WhatsAppReply.java`: a reply is now plain text, buttons, or a list.
- `whatsapp/WhatsAppClient.java`: sends buttons and lists in Meta's "interactive" message format.
- `whatsapp/WhatsAppMessageService.java`: understands taps (Meta sends the id of the tapped row or
  button) and the words cart, checkout and clear; typed numbers go into the cart.
- `whatsapp/MenuBuilder.java`: the menu list, the cart text and the buttons.
- `scripts/aws/8-app-check.ps1`: shows which version is running.
- `scripts/aws/common.ps1`: a cache that fails to start is reported with AWS's reason and replaced
  on the next run (before, the script waited for it forever). A second kind of cache, "node"
  (`4-cache.ps1 node`), for when the serverless one can't be made; status, start-all, stop-all,
  7-app and delete-all handle both.
- `.gitattributes` (new) and `.gitignore`: see "Git on Windows" below.

### Design decisions (the "why")

1. **The cart lives in the database, not in the app's memory.** Your starter app `whatsapp-orders`
   kept carts in memory, so a restart or a new version emptied every cart. ECS restarts the app on
   every deploy, and we may later run two copies. A table in Postgres is the one place all copies
   share, and it survives restarts. (Redis would also work, but carts are real data the shop may
   want to see, and the database already has the products and orders they point to.)
2. **One row per product, and "add" is a single SQL statement.** `INSERT ... ON CONFLICT DO UPDATE`
   adds 1 to an item that is already in the cart, or creates the row. Two quick taps can't make two
   rows for the same item, because the database itself checks (the `UNIQUE` rule).
3. **Checkout locks the cart first.** If a customer taps **Checkout** twice quickly (or on two
   phones), both messages reach the app at almost the same moment. Checkout reads the cart with
   `SELECT ... FOR UPDATE`, which makes the second one wait; by then the cart is empty, so there is
   only one order. A test sends two checkouts at the same moment to prove it.
4. **Prices come from today's menu, at checkout.** The cart stores only product and quantity. If the
   owner changes a price, the customer pays today's price, shown in the cart before they tap Checkout.
   An item the owner deleted is removed from the cart with a message, instead of failing the order.
5. **If the order can't be placed, the cart is kept.** For example "Only 2 left of Tea": the customer
   sees the reason and their cart, and can change it. Nothing is lost.
6. **A list for up to 10 items, text for more.** WhatsApp lists allow at most 10 rows, a title of 24
   letters and a price line of 72. A shop with more than 10 products gets the numbered text menu, and
   typing `3 x2` still works. Long names are shortened with "…" so Meta never rejects the message.
7. **Typed numbers still work.** Some customers prefer typing, and older WhatsApp versions may not show
   buttons. Keeping the parser means nothing they learned stops working.

### Git on Windows (`.gitattributes`)

The warnings `LF will be replaced by CRLF` are Git on Windows changing line endings when it saves
files. For Java files that is harmless, but `mvnw` and the `Dockerfile` run on **Linux** (inside
Docker and on AWS), and a CRLF there breaks them ("bad interpreter"). The new `.gitattributes` tells
Git, on every computer, to keep LF for everything, and CRLF only for Windows scripts (`.cmd`,
`.ps1`). `.gitignore` now also leaves out `.env` files, where local passwords might be kept.

If you already made your repository from the Milestone 21 folder, after copying in the new files run
this once, then commit:

```bat
git add --renormalize .
```

**Tests:** 175 (11 new: the cart, the lists and buttons, the database cart across a restart, two
checkouts at once). **How I checked it:** the real app ran here with a pretend Meta server: Hi gave
the list, a tap and `2 x3` filled the cart, the app was stopped and started, `cart` still showed both
items, Checkout placed order #1, and a second Checkout said the cart was empty.

## Milestone 23: GitHub Actions tests every push and puts it on AWS

From now on you don't run `push-to-ecr.cmd` and `7-app.ps1` by hand. You **push to GitHub**, and
GitHub:

1. runs **all the tests** (the same as `mvnw test`, with real PostgreSQL, Kafka and Redis), on every
   push and every pull request;
2. if they pass and it was a push to **main**: builds the image, uploads it to ECR as
   `git-<commit>` (for example `git-a72d11e`), and switches the app to it.

What happens in step 2 depends on AWS:

| AWS is... | GitHub does | Cost |
|---|---|---|
| **stopped** (after `stop-all`) | switches the version only, starts nothing | nothing |
| **running** (after `start-all`) | starts the new version, waits until it's healthy, checks `/api/health` | nothing extra |

So a push never starts the database, Kafka or the cache. Your next `start-all.ps1` simply runs the
newest version.

### New files

- `.github/workflows/ci.yml`: the workflow (what GitHub runs, and when).
- `scripts/ci/deploy.sh`: the deploy steps, run by GitHub on Linux.
- `scripts/aws/11-github.ps1`: lets GitHub deploy, once (an IAM role, see below).
- `status.ps1` shows the role; `delete-all.ps1` deletes it.

### Try it (Windows cmd, in your git folder)

1. Unzip the zip over `your git folder`, then:

   ```bat
   set AWS_PROFILE=shop
   powershell -ExecutionPolicy Bypass -File scripts\aws\11-github.ps1
   ```

   It reads your repository from git (`Mohamed-Muthu/whatsapp-order-service`), asks "yes", looks up
   your GitHub account's ID number (public, no login needed), shows exactly what AWS will trust:

   ```
      OK: only its main branch may deploy:
         repo:Mohamed-Muthu/whatsapp-order-service:ref:refs/heads/main
         repo:Mohamed-Muthu@12345678/whatsapp-order-service@*:ref:refs/heads/main
   ```

   and ends with the role to give GitHub:

   ```
   2. New repository variable.  Name: AWS_ROLE_ARN   Value:
      arn:aws:iam::<your 12-digit account>:role/order-github-deploy
   ```

2. In GitHub: your repository, **Settings**, **Secrets and variables**, **Actions**, tab **Variables**,
   **New repository variable**. Name `AWS_ROLE_ARN`, value the line from step 1. (A *variable*, not a
   secret: it's not a password, and it only works for your repository's main branch.)

3. Push this milestone:

   ```bat
   git add -A
   git commit -m "Milestone 23: GitHub Actions"
   git push
   ```

   Open the **Actions** tab of your repository. Check: **test-and-deploy** runs. **test** turns green
   after about 5 to 8 minutes, then **deploy**. AWS is stopped, so its summary says
   *"AWS is stopped, so nothing was started (no cost). Your next start-all.ps1 runs git-xxxxxxx."*

4. See it live: start AWS, which now runs that version:

   ```bat
   powershell -ExecutionPolicy Bypass -File scripts\aws\start-all.ps1
   powershell -ExecutionPolicy Bypass -File scripts\aws\8-app-check.ps1
   ```

   Check: `Testing https://abc123... (version git-xxxxxxx)` with the same letters as in GitHub,
   and `CHECK RESULT: PASS`.

5. Deploy while it runs: in the **Actions** tab, **test-and-deploy**, **Run workflow**, branch main.
   Check: **deploy** ends with *"git-xxxxxxx is live at https://..."*. Send **Hi** on WhatsApp: it
   still works. (The same commit is not built again, because the image is already in ECR; ECS still
   starts a fresh copy and checks it.)

6. `stop-all.ps1` when you are done, as always.

If a step is red, click it: the last lines say why. A failed test keeps its report under
**Artifacts**, `test-reports`. You can still deploy by hand with `push-to-ecr.cmd` and `7-app.ps1`;
the next push to main replaces that version again.

### Design decisions (the "why")

1. **No AWS keys in GitHub (OIDC).** For each run GitHub signs a short note: *"repository
   Mohamed-Muthu/whatsapp-order-service, branch main"*. AWS checks the signature and lends the run
   the role `order-github-deploy` for at most an hour. There is no stored key that could leak, expire
   or need changing. This is what GitHub and AWS both recommend.
   GitHub writes that note in two forms. Repositories made after 15 July 2026 (yours, from
   24 December) use the form with **ID numbers**: `repo:Mohamed-Muthu@<account ID>/whatsapp-order-service@<repository ID>`.
   IDs never change, so if a name were ever renamed or reused by someone else, AWS would still only
   trust *your* account. The script trusts both forms. Your repository is private, so GitHub shows its
   repository ID only to you; the script pins your **account ID** and leaves the repository ID as `*`,
   which is still safe: only your account can make a repository under it. To pin that too, the first
   deploy run prints it in its summary; then run `11-github.ps1 -RepoId <that number>` once.
2. **The role can do very little.** Upload images to *our* ECR repository, register a new app
   version, switch *our* service, read the https address. It cannot read the secret, start the
   database, Kafka or the cache, or touch anything else. And only the **main branch of your
   repository** can use it: a pull request, another branch or another repository is refused by AWS.
3. **Tests first, then deploy.** The deploy job `needs: test`, so a version with a failing test never
   reaches AWS. Pull requests only test.
4. **A push never starts paid things.** If the app is stopped (0 copies), only the version is switched,
   which costs nothing. You decide when AWS runs, with `start-all` and `stop-all`, like before.
5. **One version name per commit** (`git-a72d11e`). You can see exactly which code is live
   (`8-app-check` and `status.ps1` show it), and ECR refuses to overwrite a tag, so a version can't
   change after it was tested.
6. **Copy the running setup, change only the image.** `deploy.sh` takes the app's current settings
   (size, secret names, logs, all made by `7-app.ps1`) and swaps only the image. So there is one
   place where the setup is defined, and GitHub can't drift from it.
7. **A broken version is caught twice.** ECS's circuit breaker goes back to the old version if the new
   one keeps crashing, and then `/api/health` must answer UP through the https address. Either way the
   run turns **red**, so you see it, and the old version keeps serving.
8. **One deploy at a time.** Two quick pushes queue up instead of switching versions in parallel.
9. **A README change doesn't deploy.** Changes only to `.md` files or `docs/` skip the workflow.

**Cost:** GitHub Actions is free for public repositories, and private ones get a monthly allowance of
free minutes (2,000 on GitHub Free); one run takes about 10 minutes. ECR keeps the newest 10 images
(about $0.20 a month).

**How I checked it:** the workflow passed `actionlint` (a checker for GitHub workflows).
`deploy.sh` ran here against the pretend AWS with each case: app running (version switched, healthy,
health check UP), app stopped (switched, nothing started), the same commit again (not rebuilt), a
version that crashes (red), health never UP (red), app not set up (image only). `11-github.ps1` made
the provider and role, and a second run updated them; with a pretend GitHub it trusted the right
names for a private repository, a private one with `-RepoId`, and a public one, and stopped with a
clear message for an unknown account. GitHub's own run is the first real test: that
is step 3.

## Next

The backend plan is complete: orders, logins, Kafka, Redis, WhatsApp with a cart, AWS, and automatic
deploys. Possible next steps: the iOS app for shop owners (it uses the same `/api` with the owner's
login), or moving WhatsApp from Meta's test number to your shop's real number.
