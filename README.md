# account-ledger — a Scala 3 hexagonal architecture demo

A small but complete **ports-and-adapters** (hexagonal) application, written to be copied as a
starting pattern. It models an account ledger and deliberately exercises the parts you'll reuse:
a pure functional core (cats, **no** cats-effect), an **async write / sync read** split, ephemeral
RocksDB behind a driven port, Micrometer metrics, structured JSON logging, a plain-Scala event bus,
HOCON configuration, and **two** inbound adapters (Pekko HTTP + a programmatic runner) sharing one
wired core.

> Effect model: the domain is pure cats; the application layer is "normal Scala" over
> `scala.concurrent.Future`. Writes return `FutureEither[A] = EitherT[Future, AppError, A]`; reads
> return plain `Either[AppError, A]`.

---

## Architecture

```
                 inbound (driving) adapters                outbound (driven) adapters
            ┌───────────────────────────────┐         ┌──────────────────────────────────┐
  HTTP ───▶ │ adapter.in.http.AccountRoutes  │         │ adapter.out.persistence (RocksDB) │ ◀── ephemeral temp dir
  CLI  ───▶ │ adapter.in.cli.Programmatic…   │         │ adapter.out.events (in-mem bus)   │
            └───────────────┬───────────────┘         └────────────────┬─────────────────┘
                            │  port.in.AccountService                  │ port.out.{AccountRepository, EventPublisher}
                            ▼                                          ▲
            ┌───────────────────────────────────────────────────────────────────────────┐
            │                          domain (PURE — cats only)                          │
            │  model · error.AppError · validation (Validated/NEC) · service.AccountSvc…  │
            └───────────────────────────────────────────────────────────────────────────┘

  cross-cutting decorators over the ports (composed in wiring.AppModule):
     core AccountServiceImpl
       └▶ MeteredAccountService   (inbound metrics: ledger.command/query.duration)
            └▶ LoggingAccountService (structured logs + MDC correlationId)
     RocksDbAccountRepository
       └▶ MeteredAccountRepository (outbound metrics: ledger.repo.*)
```

The **domain core depends on nothing outbound** — no Pekko, RocksDB, Micrometer, pureconfig, or
SLF4J. Cross-cutting concerns are layered as decorators that implement the same port, so the core is
oblivious to them and they don't tangle with each other. Because every external concern sits behind
a port, you can swap storage, transport, or metrics by writing a new adapter without touching the core.

### Package layout

```
domain/                     PURE core (cats only)
  model/                    AccountId (opaque), Money (opaque), Account, AccountEvent (enum)
  error/AppError.scala      one error ADT (enum) crossing every port, with .code and .message
  validation/               Validated/NonEmptyChain rules (accumulating)
  port/in/AccountService     driving port (async writes + sync reads)
  port/out/                 AccountRepository, EventPublisher (driven ports)
  service/AccountServiceImpl orchestrates ports; EitherT for-comp writes, Either reads
app/
  FutureEither.scala        type FutureEither[A] = EitherT[Future, AppError, A] + helpers
  Dispatchers.scala         async EC + DEDICATED bounded blocking EC for RocksDB
adapter/
  out/persistence/          RocksDbResource, AccountCodec, RocksDbAccountRepository
  out/events/               InMemoryEventBus (plain Scala pub/sub)
  in/http/                  JsonProtocol, AccountRoutes, HttpServer (Pekko HTTP)
  in/cli/                   ProgrammaticRunner
observability/
  logging/                  Logging (by-name slf4j), MdcPropagatingExecutionContext, LoggingAccountService
  metrics/                  RegistryFactory, MetricsBinders, Metered{Account,Repository} decorators
config/AppConfig.scala      typed HOCON via pureconfig (derives ConfigReader)
infra/Version.scala         facade over generated BuildInfo
wiring/AppModule.scala      composition root + resource lifecycle
Main.scala                  entrypoint: starts HTTP + runs the demo; shutdown hook
```

### Key design decisions

- **Async write / sync read.** Writes (`openAccount`/`deposit`/`withdraw`) return
  `FutureEither[Account]` and compose with an `EitherT` for-comprehension that short-circuits on the
  first `Left`; events are emitted **only after** a durable write. Reads (`getBalance`/`getHistory`)
  are synchronous `Either` — the caller blocks intentionally.
- **Blocking is quarantined.** RocksDB JNI writes run on a dedicated, fixed-size, bounded
  `ThreadPoolExecutor` (`CallerRunsPolicy`), injected **positionally** so nothing can accidentally
  schedule blocking work on the async EC. Both ECs are wrapped so the SLF4J `correlationId` survives
  thread hops.
- **Observability is first-class.** logback + `logstash-logback-encoder` emit JSON (non-blocking
  `AsyncAppender`); each request mints/echoes `X-Correlation-Id`; Micrometer records command/query
  and repo latency with a pluggable registry (`simple` or Prometheus); `/health`, `/version`,
  `/info` are exposed. Ledger **amounts are never logged**.
- **No magic.** Manual `AppModule` composition root (no DI framework), typed HOCON via pureconfig,
  version from sbt-buildinfo.

---

## Pros

- **Clean boundaries** — the pure domain has zero outbound dependencies; adapters are swappable in
  isolation. The ports make a move to a different store/transport a local change, not a rewrite.
- **The async/sync contract lives in the types** (`FutureEither` vs `Either`), so misuse is a
  compile error rather than a runtime surprise.
- **Functional core** — accumulating `Validated`/`NonEmptyChain` validation, `EitherT` composition,
  effects pushed to the edges; the core is trivially unit-testable with no infrastructure.
- **Blocking safety by construction** — JNI I/O can't starve the async dispatcher or HTTP threads.
- **Cross-cutting concerns compose** — metrics and logging are decorators; add/remove/reorder them
  at the composition root without touching business logic.
- **Transport-agnostic core** — the same wired service backs both HTTP and a programmatic runner.
- **Well tested** — domain validation, service-in-isolation (ScalaMock), metrics (SimpleMeterRegistry),
  event bus, RocksDB round-trip, and the logging-level policy (23 tests).
- **Operable** — structured logs, correlation IDs, Prometheus scrape, health/version endpoints, and
  a clean shutdown that releases the pool, closes RocksDB, and wipes the temp dir.

## Cons & limitations

This is a **teaching/starter** pattern, optimized for clarity, not throughput. Know these before
building on it:

- **Single node, embedded, ephemeral.** One JVM, one embedded RocksDB instance, temp dir wiped on
  shutdown. No replication, HA, or horizontal scale out of the box.
- **Concurrent same-account writes are not fully atomic.** The service does a sync `find()` then an
  async `save()`; the per-account stripe lock only serializes the repository's history append, not
  the service-level read-modify-write. Two concurrent writes to the *same* account can lose a balance
  update and let the stored balance diverge from the event history. It is correct under
  **single-writer-per-account**; for real concurrent writes add optimistic versioning (CAS on a
  version), per-account serialization at the service layer, or derive balance from history
  (`Account.replay`) instead of storing it.
- **History is one growing blob per account.** `save()` reads → decodes → appends → re-encodes →
  rewrites the whole history list, so writes are **O(n)** in events-per-account with unbounded value
  growth and write amplification; history reads are O(n) too. This is the dominant performance
  bottleneck — fine for short histories, degrades linearly. Fix with an append-only event layout,
  a capped/snapshotted history, or a real event store.
- **Write concurrency is capped** by `ledger.blocking.size` (default 8) plus stripe serialization;
  beyond the bounded queue, `CallerRunsPolicy` makes a Pekko request thread run the write, coupling
  request latency to write latency under overload.
- **Sync reads block a Pekko dispatcher thread.** Fine for fast point lookups on local storage; if
  reads ever back a remote/slow store, route them through the blocking pool at the route level.
- **Durability is page-cache level.** Default `WriteOptions` buffer the WAL without per-write fsync,
  so a crash can lose the most recent writes (moot while ephemeral; tune `WriteOptions`/set a fixed
  `rocksdb.path` for real persistence).
- **The event bus is in-memory** — at-most-once, lost on restart, no cross-event ordering guarantee
  at subscribers, no backpressure. Swap the `EventPublisher` adapter for Kafka/etc. for durability.
- **Not production-hardened** — no auth/TLS/rate-limiting/pagination; logback `neverBlock=true`
  drops logs under a storm rather than blocking.

## Scaling & performance

**Vertical scaling levers:**

| Lever | Effect | Where |
|---|---|---|
| `ledger.blocking.size` | more concurrent writes (until disk/RocksDB-bound) | config |
| Pekko dispatcher size | more concurrent (blocking) reads | `pekko.actor.default-dispatcher` config |
| RocksDB `Options` | block cache, write buffers, bloom filters, compaction | **code** (currently all defaults) |
| Cores | read dispatcher + the async glue EC | hardware |
| RAM | block cache + OS page cache (also consumed by big history blobs) | hardware + Options |
| NVMe | faster WAL/flush/compaction | hardware |

**Ceiling:** one RocksDB instance in one JVM. You scale up until you hit the blob-rewrite wall and
the single-instance wall; beyond that, shard accounts across instances (a swap-the-adapter change,
thanks to the ports).

**Rough performance** (order-of-magnitude reasoning, *not* benchmarked; dominated by per-account
history size):

- **Reads** (balance, point `db.get`, hot in cache): ~tens of µs RocksDB-side, sub-ms end-to-end;
  aggregate ≈ dispatcher_threads × 1/latency → tens of thousands/sec for small cached data. History
  reads degrade O(n).
- **Writes** (small history): sub-ms; aggregate bounded by the 8-thread pool → low thousands/sec
  across many accounts; a single hot account is serialized. Per-write latency grows linearly with
  history size — the blob rewrite dominates well before RocksDB does.

---

## Usage

### Build, test, run

```bash
sbt test          # 23 tests
sbt run           # starts HTTP on 127.0.0.1:8080 and runs the programmatic demo; Ctrl-C to stop
```

On `sbt run` you'll see the built-in demo drive account `acc-1` (JSON logs + `[event] …` lines), then
the HTTP server stays up until **Ctrl-C** (which unbinds HTTP, terminates Pekko, drains the pool,
closes RocksDB, and wipes the temp dir).

> Amounts are **integer minor units** (cents): `5000` ⇒ $50.00. No floating-point money anywhere.

### HTTP API

| Method & path | Purpose | Status |
|---|---|---|
| `POST /accounts/{id}` | open account | 201 / 409 exists |
| `POST /accounts/{id}/deposit` `{"amount":N}` | async write | 200 |
| `POST /accounts/{id}/withdraw` `{"amount":N}` | async write | 200 / 422 overdraft |
| `GET /accounts/{id}/balance` | sync read | 200 / 404 |
| `GET /accounts/{id}/history` | sync read | 200 / 404 |
| `GET /health` | liveness (probes RocksDB) | 200 / 503 |
| `GET /version` · `GET /info` | build metadata | 200 |
| `GET /metrics` | Prometheus scrape | 200 (prometheus) / 404 |

```bash
curl -s -X POST localhost:8080/accounts/alice                                    # {"balanceMinor":0,"id":"alice"}
curl -s -X POST -H 'content-type: application/json' -d '{"amount":5000}' \
     localhost:8080/accounts/alice/deposit                                        # {"balanceMinor":5000,"id":"alice"}
curl -s localhost:8080/accounts/alice/balance                                     # {"balanceMinor":5000}
curl -s -X POST -H 'content-type: application/json' -d '{"amount":999999}' \
     localhost:8080/accounts/alice/withdraw                                       # 422 {"code":"insufficient-funds",...}
curl -s localhost:8080/accounts/alice/history                                     # ordered events
```

Every response echoes an `X-Correlation-Id` header — send your own to trace a request through the
JSON logs.

### Embedding the core

The "starting pattern" angle: build the module and call the driving port directly.

```scala
val module = AppModule.build(AppConfig.load())
given scala.concurrent.ExecutionContext = module.asyncEc
module.eventBus.subscribe(ev => println(s"observed: $ev"))                 // tap the event bus
val r   = scala.concurrent.Await.result(module.service.deposit("alice", 5000).value, 5.seconds)
val bal = module.service.getBalance("alice")                              // sync read
module.close()                                                            // wipes the temp DB
```

`adapter/in/cli/ProgrammaticRunner.scala` is exactly this pattern.

### Configuration

`src/main/resources/application.conf`, loaded into typed case classes by pureconfig. Override any key
with a JVM system property; `rocksdb.path` also reads `LEDGER_ROCKSDB_PATH` (omit for an ephemeral
temp DB):

```bash
# enable Prometheus and run directly with overrides
CP=$(sbt -batch --error "export Runtime/fullClasspath" | grep -m1 rocksdbjni)
java -Dledger.metrics.registry=prometheus -Dledger.http.port=9090 -cp "$CP" com.example.ledger.main
curl -s localhost:9090/metrics | grep ledger_
```

| Key | Default | Notes |
|---|---|---|
| `ledger.rocksdb.path` | (unset → temp dir) | fixed path persists between runs |
| `ledger.blocking.size` / `.capacity` | 8 / 1024 | the dedicated write pool |
| `ledger.http.host` / `.port` | 127.0.0.1 / 8080 | Pekko HTTP bind |
| `ledger.metrics.enabled` / `.registry` | true / `simple` | `simple` or `prometheus` |

---

## Versions (all Java 11–compatible)

Scala 3.3.7 (LTS) · sbt 1.10.7 · cats-core 2.13.0 · rocksdbjni 10.2.1 · micrometer 1.14.7 ·
pekko 1.6.0 / pekko-http 1.3.0 · pureconfig 0.17.9 · logback 1.5.18 + logstash-encoder 8.1 ·
scalatest 3.2.19 · scalamock 7.3.2.
