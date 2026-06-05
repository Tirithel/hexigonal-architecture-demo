package com.example.ledger.service

import cats.syntax.all.*
import com.example.ledger.app.FutureEither
import com.example.ledger.domain.error.AppError
import com.example.ledger.domain.model.*
import com.example.ledger.domain.port.out.{AccountRepository, EventPublisher}
import com.example.ledger.domain.service.AccountServiceImpl
import org.scalamock.scalatest.MockFactory
import org.scalatest.concurrent.ScalaFutures
import org.scalatest.flatspec.AnyFlatSpec
import org.scalatest.matchers.should.Matchers
import scala.concurrent.{ExecutionContext, Future}

/** Tests the service in ISOLATION with ScalaMock mocks of both outbound ports. A same-thread
  * (`parasitic`) EC keeps the mocked async writes synchronous, so mock interactions happen on
  * the test thread and verification is deterministic.
  */
class AccountServiceImplSpec extends AnyFlatSpec, Matchers, MockFactory, ScalaFutures:
  private given ExecutionContext = ExecutionContext.parasitic

  private val id = AccountId.unsafe("acc-1")
  private def okF(a: Account): FutureEither[Account]   = FutureEither(Future.successful(Right(a)))
  private def errF(e: AppError): FutureEither[Account] = FutureEither(Future.successful(Left(e)))

  "deposit" should "load, save, then publish Deposited exactly once on success" in {
    val repo    = mock[AccountRepository]
    val events  = mock[EventPublisher]
    val updated = Account(id, Money.ofMinor(100))

    repo.find.expects(*).returns(Right(Some(Account.opened(id))))
    repo.save.expects(*, *).returns(okF(updated))
    events.publish.expects(List(AccountEvent.Deposited(id, Money.ofMinor(100)))).once()

    val svc = new AccountServiceImpl(repo, events)
    whenReady(svc.deposit("acc-1", 100).value)(_ shouldBe Right(updated))
  }

  "withdraw" should "reject an overdraw without persisting or publishing" in {
    val repo   = mock[AccountRepository]
    val events = mock[EventPublisher]

    repo.find.expects(*).returns(Right(Some(Account(id, Money.ofMinor(50)))))
    repo.save.expects(*, *).never()
    events.publish.expects(*).never()

    val svc = new AccountServiceImpl(repo, events)
    whenReady(svc.withdraw("acc-1", 100).value) {
      case Left(_: AppError.InsufficientFunds) => succeed
      case other                               => fail(s"expected InsufficientFunds, got $other")
    }
  }

  "deposit" should "accumulate validation errors and never touch the ports" in {
    val repo   = mock[AccountRepository] // no expectations: any interaction fails the test
    val events = mock[EventPublisher]

    val svc = new AccountServiceImpl(repo, events)
    whenReady(svc.deposit("", -5).value) {
      case Left(AppError.Validation(errs)) =>
        errs.toList should contain allOf (AppError.EmptyAccountId, AppError.NonPositiveAmount(-5))
      case other => fail(s"expected Validation, got $other")
    }
  }

  "openAccount" should "fail with AccountAlreadyExists and publish nothing" in {
    val repo   = mock[AccountRepository]
    val events = mock[EventPublisher]

    repo.create.expects(*, *).returns(errF(AppError.AccountAlreadyExists("acc-1")))
    events.publish.expects(*).never()

    val svc = new AccountServiceImpl(repo, events)
    whenReady(svc.openAccount("acc-1").value)(_ shouldBe Left(AppError.AccountAlreadyExists("acc-1")))
  }

  "deposit" should "fail with AccountNotFound and not persist" in {
    val repo   = mock[AccountRepository]
    val events = mock[EventPublisher]

    repo.find.expects(*).returns(Right(None))
    repo.save.expects(*, *).never()
    events.publish.expects(*).never()

    val svc = new AccountServiceImpl(repo, events)
    whenReady(svc.deposit("acc-1", 100).value)(_ shouldBe Left(AppError.AccountNotFound("acc-1")))
  }
