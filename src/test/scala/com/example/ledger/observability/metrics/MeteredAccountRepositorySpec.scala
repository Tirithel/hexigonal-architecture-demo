package com.example.ledger.observability.metrics

import com.example.ledger.app.FutureEither
import com.example.ledger.domain.error.AppError
import com.example.ledger.domain.model.*
import com.example.ledger.domain.port.out.AccountRepository
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import org.scalatest.concurrent.ScalaFutures
import org.scalatest.flatspec.AnyFlatSpec
import org.scalatest.matchers.should.Matchers
import scala.concurrent.{ExecutionContext, Future}

/** Verifies the Micrometer decorator against a real `SimpleMeterRegistry` (no mocking of the
  * metrics library). A hand-written stub stands in for the underlying repository.
  */
class MeteredAccountRepositorySpec extends AnyFlatSpec with Matchers with ScalaFutures:
  private given ExecutionContext = ExecutionContext.parasitic

  private val id      = AccountId.unsafe("acc-1")
  private val account = Account.opened(id)
  private val event   = AccountEvent.AccountOpened(id)

  private def stub(saveResult: Either[AppError, Account]): AccountRepository = new AccountRepository:
    def save(a: Account, e: AccountEvent): FutureEither[Account]   = FutureEither(Future.successful(saveResult))
    def create(a: Account, e: AccountEvent): FutureEither[Account] = FutureEither(Future.successful(Right(a)))
    def find(i: AccountId): Either[AppError, Option[Account]]      = Right(Some(account))
    def history(i: AccountId): Either[AppError, List[AccountEvent]] = Right(Nil)
    def ping(): Either[AppError, Unit]                            = Right(())

  "save" should "record the save timer exactly once" in {
    val registry = new SimpleMeterRegistry()
    val metered  = new MeteredAccountRepository(stub(Right(account)), registry)
    whenReady(metered.save(account, event).value)(_ shouldBe Right(account))
    registry.get("ledger.repo.save").timer().count() shouldBe 1L
  }

  "find" should "record the find timer exactly once and stay transparent" in {
    val registry = new SimpleMeterRegistry()
    val metered  = new MeteredAccountRepository(stub(Right(account)), registry)
    metered.find(id) shouldBe Right(Some(account))
    registry.get("ledger.repo.find").timer().count() shouldBe 1L
  }

  "a failed save" should "increment the write-failure counter" in {
    val registry = new SimpleMeterRegistry()
    val metered  = new MeteredAccountRepository(stub(Left(AppError.Persistence("disk full"))), registry)
    whenReady(metered.save(account, event).value)(_.isLeft shouldBe true)
    registry.get("ledger.repo.write.failures").counter().count() shouldBe 1.0
  }
