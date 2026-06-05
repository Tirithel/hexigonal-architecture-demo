package com.example.ledger.domain.validation

import cats.data.ValidatedNec
import cats.syntax.all.*
import com.example.ledger.domain.error.AppError
import com.example.ledger.domain.model.*

/** Pure, total validation rules. `ValidatedNec` ACCUMULATES independent failures (a bad
  * id and a bad amount surface together); the service converts to `Either` once at its
  * boundary, after which sequencing is fail-fast.
  */
object AccountValidation:

  def validateOpen(rawId: String): ValidatedNec[AppError, AccountId] =
    AccountId.fromString(rawId)

  /** Id and amount validated together — errors accumulate via `tupled`. */
  def validateAmountCmd(rawId: String, rawAmount: Long): ValidatedNec[AppError, (AccountId, Money)] =
    (AccountId.fromString(rawId), Money.positive(rawAmount)).tupled

  /** The no-overdraft invariant: a pure function of already-loaded account state. This is a
    * standalone, fail-fast check (nothing to accumulate it with), so it returns a plain `Either`
    * with a BARE `InsufficientFunds` — letting it surface distinctly (e.g. HTTP 422) rather than
    * being wrapped in the `Validation` aggregate.
    */
  def ensureSufficientFunds(account: Account, amount: Money): Either[AppError, Unit] =
    if account.balance >= amount then Right(())
    else Left(AppError.InsufficientFunds(account.id.value, account.balance.minor, amount.minor))
