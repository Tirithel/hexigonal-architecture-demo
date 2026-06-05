package com.example.ledger.domain.service

import cats.data.ValidatedNec
import cats.implicits.*
import com.example.ledger.app.FutureEither
import com.example.ledger.domain.error.AppError
import com.example.ledger.domain.model.*
import com.example.ledger.domain.port.in.AccountService
import com.example.ledger.domain.port.out.{AccountRepository, EventPublisher}
import com.example.ledger.domain.validation.AccountValidation
import scala.concurrent.ExecutionContext

/** The application service — the single orchestrator of the ports. Writes compose with an
  * `EitherT` for-comprehension (short-circuiting on the first `Left`); reads compose with a
  * plain `for` over `Either` (no `EitherT`, no `ExecutionContext`). Events publish only after
  * a durable write has succeeded.
  *
  * The injected `ExecutionContext` is the ASYNC dispatcher; it is used purely for the
  * allocation-only `EitherT` glue — never for blocking work (that is confined to the repo).
  */
final class AccountServiceImpl(
    repo: AccountRepository,
    events: EventPublisher,
)(using ExecutionContext)
    extends AccountService:

  // ── COMMANDS (async, EitherT for-comprehension) ──

  def openAccount(rawId: String): FutureEither[Account] =
    for
      id    <- pureV(AccountValidation.validateOpen(rawId))
      event  = AccountEvent.AccountOpened(id)
      saved <- repo.create(Account.opened(id), event) // Left(AlreadyExists) if present
      _      = events.publish(List(event))            // emit only AFTER durable success
    yield saved

  def deposit(rawId: String, amount: Long): FutureEither[Account] =
    for
      idAmt    <- pureV(AccountValidation.validateAmountCmd(rawId, amount))
      (id, amt) = idAmt
      account  <- loadAccount(id)                      // sync read lifted into EitherT
      event     = AccountEvent.Deposited(id, amt)
      saved    <- repo.save(account.applyEvent(event), event)
      _         = events.publish(List(event))
    yield saved

  def withdraw(rawId: String, amount: Long): FutureEither[Account] =
    for
      idAmt    <- pureV(AccountValidation.validateAmountCmd(rawId, amount))
      (id, amt) = idAmt
      account  <- loadAccount(id)
      _        <- FutureEither.fromEither(AccountValidation.ensureSufficientFunds(account, amt)) // no-overdraft
      event     = AccountEvent.Withdrawn(id, amt)
      saved    <- repo.save(account.applyEvent(event), event)
      _         = events.publish(List(event))
    yield saved

  // ── QUERIES (sync, plain Either) ──

  def getBalance(rawId: String): Either[AppError, Money] =
    for
      id  <- AccountId.fromString(rawId).toEither.leftMap(AppError.of)
      acc <- repo.find(id).flatMap(_.toRight(AppError.AccountNotFound(id.value)))
    yield acc.balance

  def getHistory(rawId: String): Either[AppError, List[AccountEvent]] =
    AccountId.fromString(rawId).toEither.leftMap(AppError.of).flatMap(repo.history)

  // ── helpers: bridge Validated / sync Either into the async FutureEither ──

  private def pureV[A](v: ValidatedNec[AppError, A]): FutureEither[A] =
    FutureEither.fromEither(v.toEither.leftMap(AppError.of))

  private def loadAccount(id: AccountId): FutureEither[Account] =
    FutureEither.fromEither(repo.find(id).flatMap(_.toRight(AppError.AccountNotFound(id.value))))
