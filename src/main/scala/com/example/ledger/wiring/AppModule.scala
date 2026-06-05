package com.example.ledger.wiring

import com.example.ledger.adapter.out.events.InMemoryEventBus
import com.example.ledger.adapter.out.persistence.{AccountCodec, RocksDbAccountRepository, RocksDbResource}
import com.example.ledger.app.Dispatchers
import com.example.ledger.config.AppConfig
import com.example.ledger.domain.port.in.AccountService
import com.example.ledger.domain.port.out.AccountRepository
import com.example.ledger.domain.service.AccountServiceImpl
import com.example.ledger.observability.logging.{LoggingAccountService, MdcPropagatingExecutionContext}
import com.example.ledger.observability.metrics.{MeteredAccountRepository, MeteredAccountService, MetricsBinders, RegistryFactory}
import io.micrometer.core.instrument.MeterRegistry
import scala.concurrent.ExecutionContext
import scala.util.Try

/** The composition root: the single place the object graph is assembled and the single owner of
  * resource lifecycle. Construction order is config -> dispatchers -> registry -> driven adapters
  * -> decorators -> service; `close()` tears down in reverse (drain pools before closing native
  * RocksDB handles so in-flight work finishes first). No DI framework — just manual wiring.
  */
final class AppModule private (
    val config: AppConfig,
    val service: AccountService,       // the single wired driving port (outermost decorator)
    val repository: AccountRepository, // exposed for the HTTP health probe
    val eventBus: InMemoryEventBus,    // exposed so adapters/tests can subscribe
    val registry: MeterRegistry,
    val asyncEc: ExecutionContext,     // MDC-propagating async EC, shared by inbound adapters
    private val dispatchers: Dispatchers,
    private val rocks: RocksDbResource,
    private val binders: List[AutoCloseable],
) extends AutoCloseable:

  def close(): Unit =
    Try(dispatchers.close())            // drain & stop the blocking pool first
    Try(rocks.close())                  // then close the DB (before Options) and wipe the temp dir
    binders.foreach(b => Try(b.close())) // release JVM-metric listeners (e.g. JvmGcMetrics)
    Try(registry.close())

object AppModule:
  def build(config: AppConfig): AppModule =
    val dispatchers = Dispatchers.create(config.blocking)

    // Wrap BOTH execution contexts so the SLF4J MDC (correlationId) survives every thread hop —
    // async composition AND the blocking JNI hop.
    val asyncEc: ExecutionContext    = MdcPropagatingExecutionContext(dispatchers.async)
    val blockingEc: ExecutionContext = MdcPropagatingExecutionContext(dispatchers.blocking)
    given ExecutionContext           = asyncEc // the ONE ambient async EC for all composition

    val registry = RegistryFactory.create(config.metrics)
    val binders  = MetricsBinders.bindAll(registry)

    val rocks    = RocksDbResource.open(config.rocksdb.path)
    val baseRepo = new RocksDbAccountRepository(rocks.db, new AccountCodec())(blockingEc)
    val repository: AccountRepository =
      if config.metrics.enabled then new MeteredAccountRepository(baseRepo, registry) else baseRepo

    val eventBus = new InMemoryEventBus()

    // Decorator stack: core -> (metered) -> logged. The service is oblivious to both concerns.
    //   MeteredAccountService  -> business-facing command/query latency, tagged by operation/outcome.
    //   LoggingAccountService  -> structured per-command logs with correlationId + latency.
    // (Repo I/O latency is measured separately by MeteredAccountRepository above.)
    val core: AccountService    = new AccountServiceImpl(repository, eventBus)
    val metered: AccountService = if config.metrics.enabled then new MeteredAccountService(core, registry) else core
    val service: AccountService = new LoggingAccountService(metered)

    new AppModule(config, service, repository, eventBus, registry, asyncEc, dispatchers, rocks, binders)
