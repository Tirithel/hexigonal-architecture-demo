package com.example.ledger.adapter.persistence

import com.example.ledger.adapter.out.persistence.{AccountCodec, RocksDbAccountRepository, RocksDbResource}
import com.example.ledger.domain.error.AppError
import com.example.ledger.domain.model.*
import org.scalatest.BeforeAndAfterAll
import org.scalatest.concurrent.ScalaFutures
import org.scalatest.flatspec.AnyFlatSpec
import org.scalatest.matchers.should.Matchers
import scala.compiletime.uninitialized
import scala.concurrent.ExecutionContext

/** Round-trips real RocksDB I/O against an ephemeral temp directory. */
class RocksDbAccountRepositorySpec extends AnyFlatSpec with Matchers with ScalaFutures with BeforeAndAfterAll:
  private given ExecutionContext = ExecutionContext.global

  private var resource: RocksDbResource           = uninitialized
  private var repo: RocksDbAccountRepository       = uninitialized

  override def beforeAll(): Unit =
    resource = RocksDbResource.open(None) // ephemeral temp dir
    repo = new RocksDbAccountRepository(resource.db, new AccountCodec())(ExecutionContext.global)

  override def afterAll(): Unit =
    if resource != null then resource.close()

  "create + find" should "round-trip an account" in {
    val id     = AccountId.unsafe("rt")
    val opened = Account.opened(id)
    whenReady(repo.create(opened, AccountEvent.AccountOpened(id)).value)(_ shouldBe Right(opened))
    repo.find(id) shouldBe Right(Some(opened))
  }

  "find" should "return None for a missing key" in {
    repo.find(AccountId.unsafe("missing")) shouldBe Right(None)
  }

  "create" should "fail with AccountAlreadyExists when called twice" in {
    val id = AccountId.unsafe("dup")
    whenReady(repo.create(Account.opened(id), AccountEvent.AccountOpened(id)).value)(_.isRight shouldBe true)
    whenReady(repo.create(Account.opened(id), AccountEvent.AccountOpened(id)).value) {
      case Left(_: AppError.AccountAlreadyExists) => succeed
      case other                                  => fail(s"expected AccountAlreadyExists, got $other")
    }
  }

  "save + history" should "append events in insertion order" in {
    val id = AccountId.unsafe("hist")
    whenReady(repo.create(Account.opened(id), AccountEvent.AccountOpened(id)).value)(_.isRight shouldBe true)
    val afterDeposit = Account(id, Money.ofMinor(100))
    whenReady(repo.save(afterDeposit, AccountEvent.Deposited(id, Money.ofMinor(100))).value)(_.isRight shouldBe true)
    repo.find(id) shouldBe Right(Some(afterDeposit))
    repo.history(id) shouldBe Right(
      List(AccountEvent.AccountOpened(id), AccountEvent.Deposited(id, Money.ofMinor(100))),
    )
  }
