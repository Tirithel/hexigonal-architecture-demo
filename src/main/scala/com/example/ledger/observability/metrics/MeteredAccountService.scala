package com.example.ledger.observability.metrics

import com.example.ledger.app.FutureEither
import com.example.ledger.domain.error.AppError
import com.example.ledger.domain.model.*
import com.example.ledger.domain.port.in.AccountService
import io.micrometer.core.instrument.{MeterRegistry, Tags, Timer}
import scala.concurrent.ExecutionContext

/** Metrics decorator over the INBOUND service port — measures end-to-end command/query latency
  * tagged by `operation` and `outcome` (and `error` class on failure). This is the business-facing
  * view of latency, distinct from the repo I/O time measured by [[MeteredAccountRepository]].
  * Tag values are strictly low-cardinality (operation name + bounded error codes).
  */
final class MeteredAccountService(underlying: AccountService, registry: MeterRegistry)(using ExecutionContext)
    extends AccountService:

  def openAccount(rawId: String): FutureEither[Account] =
    timedCommand("openAccount", underlying.openAccount(rawId))

  def deposit(rawId: String, amount: Long): FutureEither[Account] =
    timedCommand("deposit", underlying.deposit(rawId, amount))

  def withdraw(rawId: String, amount: Long): FutureEither[Account] =
    timedCommand("withdraw", underlying.withdraw(rawId, amount))

  def getBalance(rawId: String): Either[AppError, Money] =
    timedQuery("getBalance", underlying.getBalance(rawId))

  def getHistory(rawId: String): Either[AppError, List[AccountEvent]] =
    timedQuery("getHistory", underlying.getHistory(rawId))

  private def timedCommand[A](op: String, out: => FutureEither[A]): FutureEither[A] =
    val sample = Timer.start(registry)
    FutureEither(out.value.map { res =>
      sample.stop(registry.timer("ledger.command.duration", tags(op, res)))
      res
    })

  // Sync reads are total by contract (the repository's `guard` converts any exception to a
  // Left), so no try/finally is needed around the timed body.
  private def timedQuery[A](op: String, result: => Either[AppError, A]): Either[AppError, A] =
    val sample = Timer.start(registry)
    val r      = result
    sample.stop(registry.timer("ledger.query.duration", tags(op, r)))
    r

  private def tags[A](op: String, res: Either[AppError, A]): Tags = res match
    case Right(_) => Tags.of("operation", op, "outcome", "success", "error", "none")
    case Left(e)  => Tags.of("operation", op, "outcome", "failure", "error", e.code)
