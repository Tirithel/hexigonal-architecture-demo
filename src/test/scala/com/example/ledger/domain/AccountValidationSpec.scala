package com.example.ledger.domain

import cats.syntax.all.*
import com.example.ledger.domain.error.AppError
import com.example.ledger.domain.model.*
import com.example.ledger.domain.validation.AccountValidation
import org.scalatest.flatspec.AnyFlatSpec
import org.scalatest.matchers.should.Matchers

/** Pure validation tests — no mocks, no effects; just `Validated`/`NonEmptyChain` behaviour. */
class AccountValidationSpec extends AnyFlatSpec with Matchers:

  "validateAmountCmd" should "accumulate the id and amount errors together" in {
    AccountValidation.validateAmountCmd("", -1).toEither match
      case Left(errs) =>
        errs.toList should contain allOf (AppError.EmptyAccountId, AppError.NonPositiveAmount(-1))
      case Right(_) => fail("expected accumulated validation errors")
  }

  it should "accept a valid id and a positive amount" in {
    AccountValidation
      .validateAmountCmd("acc-1", 100)
      .toEither
      .map { case (id, amt) => (id.value, amt.minor) } shouldBe Right(("acc-1", 100L))
  }

  "ensureSufficientFunds" should "reject with a bare InsufficientFunds when balance is below the amount" in {
    val account = Account(AccountId.unsafe("a"), Money.ofMinor(50))
    AccountValidation.ensureSufficientFunds(account, Money.ofMinor(100)) shouldBe
      Left(AppError.InsufficientFunds("a", 50L, 100L))
  }

  it should "allow when the balance covers the amount" in {
    val account = Account(AccountId.unsafe("a"), Money.ofMinor(100))
    AccountValidation.ensureSufficientFunds(account, Money.ofMinor(100)) shouldBe Right(())
  }
