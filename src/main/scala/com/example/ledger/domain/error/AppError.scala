package com.example.ledger.domain.error

import cats.data.NonEmptyChain

/** The single error ADT crossing every port. Infrastructure failures (RocksDB) are
  * mapped to `Persistence` inside the adapter and returned as `Left` — never thrown
  * across a port boundary, so `.value` on a `FutureEither` is virtually always a
  * `Success(Either)`.
  */
enum AppError:
  // ── validation leaves (accumulated via Validated / NonEmptyChain) ──
  case EmptyAccountId
  case NonPositiveAmount(amount: Long)
  // ── contextual business errors (need loaded state) ──
  case AccountAlreadyExists(id: String)
  case AccountNotFound(id: String)
  case InsufficientFunds(id: String, balanceMinor: Long, requestedMinor: Long)
  // ── aggregate of accumulated validation leaves ──
  case Validation(errors: NonEmptyChain[AppError])
  // ── infrastructure leaf (only produced inside the persistence adapter) ──
  case Persistence(reason: String)

  /** Stable, low-cardinality identifier for structured logs and metric tags. */
  def code: String = this match
    case EmptyAccountId          => "empty-account-id"
    case _: NonPositiveAmount    => "non-positive-amount"
    case _: AccountAlreadyExists => "account-already-exists"
    case _: AccountNotFound      => "account-not-found"
    case _: InsufficientFunds    => "insufficient-funds"
    case _: Validation           => "validation"
    case _: Persistence          => "persistence"

  /** Client-safe message for HTTP bodies — never leaks internal enum/collection structure,
    * native error text, or sensitive amounts (e.g. the live balance on an overdraft).
    */
  def message: String = this match
    case EmptyAccountId            => "account id is empty or invalid"
    case NonPositiveAmount(amount) => s"amount must be positive (was $amount)"
    case AccountAlreadyExists(id)  => s"account already exists: $id"
    case AccountNotFound(id)       => s"account not found: $id"
    case InsufficientFunds(id, _, _) => s"insufficient funds for account $id"
    case Validation(errors)        => errors.toChain.toList.map(_.message).mkString("; ")
    case Persistence(_)            => "a persistence error occurred"

object AppError:
  /** Wrap accumulated validation leaves into the single aggregate error. */
  def of(errors: NonEmptyChain[AppError]): AppError = Validation(errors)
