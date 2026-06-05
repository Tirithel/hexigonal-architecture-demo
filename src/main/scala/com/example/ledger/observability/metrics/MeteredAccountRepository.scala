package com.example.ledger.observability.metrics

import com.example.ledger.app.FutureEither
import com.example.ledger.domain.error.AppError
import com.example.ledger.domain.model.*
import com.example.ledger.domain.port.out.AccountRepository
import io.micrometer.core.instrument.{MeterRegistry, Timer}
import scala.concurrent.ExecutionContext

/** Metrics decorator over the OUTBOUND repository port — measures the real I/O boundary,
  * including the blocking-pool hop. The async timer stops inside `out.value.map(...)`, which
  * runs on the cheap async EC on COMPLETION (not at submission — the classic metrics bug).
  * Transparent: it never alters the underlying result.
  */
final class MeteredAccountRepository(underlying: AccountRepository, registry: MeterRegistry)(using ExecutionContext)
    extends AccountRepository:

  private val saveTimer     = registry.timer("ledger.repo.save")
  private val createTimer   = registry.timer("ledger.repo.create")
  private val findTimer     = registry.timer("ledger.repo.find")
  private val historyTimer  = registry.timer("ledger.repo.history")
  private val writeFailures = registry.counter("ledger.repo.write.failures")

  def save(account: Account, event: AccountEvent): FutureEither[Account] =
    timedWrite(saveTimer, underlying.save(account, event))

  def create(account: Account, event: AccountEvent): FutureEither[Account] =
    timedWrite(createTimer, underlying.create(account, event))

  def find(id: AccountId): Either[AppError, Option[Account]] =
    timedRead(findTimer)(underlying.find(id))

  def history(id: AccountId): Either[AppError, List[AccountEvent]] =
    timedRead(historyTimer)(underlying.history(id))

  def ping(): Either[AppError, Unit] = underlying.ping()

  private def timedWrite(timer: Timer, out: => FutureEither[Account]): FutureEither[Account] =
    val sample = Timer.start(registry)
    FutureEither(out.value.map { res =>
      sample.stop(timer)
      if res.isLeft then writeFailures.increment()
      res
    })

  private def timedRead[A](timer: Timer)(body: => A): A =
    val sample = Timer.start(registry)
    try body
    finally sample.stop(timer)
