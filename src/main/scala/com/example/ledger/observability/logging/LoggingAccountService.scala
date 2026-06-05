package com.example.ledger.observability.logging

import com.example.ledger.app.FutureEither
import com.example.ledger.domain.error.AppError
import com.example.ledger.domain.model.*
import com.example.ledger.domain.port.in.AccountService
import scala.concurrent.ExecutionContext
import scala.util.{Failure, Success, Try}

/** A logging decorator over the inbound port. The cross-cutting "command received / succeeded
  * / rejected / errored" policy lives here, in one place, so the domain core carries no logging
  * dependency. Structured key=value fields ride alongside the MDC `correlationId`.
  *
  * Safety: ledger AMOUNTS are never logged — only operation, account id, outcome, error code and
  * latency. Expected business rejections (insufficient funds, validation) log at INFO; only
  * unexpected infrastructure failures escalate to WARN/ERROR.
  */
final class LoggingAccountService(underlying: AccountService)(using ExecutionContext)
    extends AccountService,
      Logging:

  def openAccount(rawId: String): FutureEither[Account] =
    timedWrite("openAccount", rawId, underlying.openAccount(rawId))

  def deposit(rawId: String, amount: Long): FutureEither[Account] =
    timedWrite("deposit", rawId, underlying.deposit(rawId, amount))

  def withdraw(rawId: String, amount: Long): FutureEither[Account] =
    timedWrite("withdraw", rawId, underlying.withdraw(rawId, amount))

  def getBalance(rawId: String): Either[AppError, Money] =
    logRead("getBalance", rawId, underlying.getBalance(rawId))

  def getHistory(rawId: String): Either[AppError, List[AccountEvent]] =
    logRead("getHistory", rawId, underlying.getHistory(rawId))

  private def timedWrite(
      op: String,
      rawId: String,
      out: => FutureEither[Account],
  ): FutureEither[Account] =
    log.info(s"command.received op=$op account=$rawId")
    val started = System.nanoTime()
    FutureEither(out.value.transform { tried =>
      logOutcome(op, started, tried)
      tried
    })

  private def logOutcome(op: String, startedNanos: Long, tried: Try[Either[AppError, Account]]): Unit =
    val ms = (System.nanoTime() - startedNanos) / 1000000
    tried match
      case Success(Right(_))                 => log.info(s"command.succeeded op=$op latency_ms=$ms")
      case Success(Left(e)) if isExpected(e) => log.info(s"command.rejected op=$op latency_ms=$ms error=${e.code}")
      case Success(Left(e))                  => log.warn(s"command.failed op=$op latency_ms=$ms error=${e.code}")
      case Failure(t)                        => log.error(s"command.errored op=$op latency_ms=$ms", t)

  private def logRead[A](op: String, rawId: String, result: => Either[AppError, A]): Either[AppError, A] =
    val r = result
    r match
      case Right(_) => log.debug(s"read.served op=$op account=$rawId")
      case Left(e)  => log.info(s"read.failed op=$op account=$rawId error=${e.code}")
    r

  /** Only infrastructure failures are "unexpected"; every business/validation outcome is normal. */
  private def isExpected(e: AppError): Boolean = e match
    case _: AppError.Persistence => false
    case _                       => true
