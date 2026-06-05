package com.example.ledger.observability.logging

import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.classic.{Level, Logger as LbLogger}
import ch.qos.logback.core.read.ListAppender
import com.example.ledger.app.FutureEither
import com.example.ledger.domain.error.AppError
import com.example.ledger.domain.model.*
import com.example.ledger.domain.port.in.AccountService
import org.scalatest.BeforeAndAfterEach
import org.scalatest.concurrent.ScalaFutures
import org.scalatest.flatspec.AnyFlatSpec
import org.scalatest.matchers.should.Matchers
import org.slf4j.LoggerFactory
import scala.concurrent.{ExecutionContext, Future}
import scala.jdk.CollectionConverters.*

/** Pins the load-bearing logging policy by capturing real logback events: business rejections log
  * at INFO, only infrastructure failures escalate to WARN, reads are DEBUG. A same-thread EC makes
  * the async `command.succeeded` log deterministic.
  */
class LoggingAccountServiceSpec extends AnyFlatSpec with Matchers with ScalaFutures with BeforeAndAfterEach:
  private given ExecutionContext = ExecutionContext.parasitic

  private val id       = AccountId.unsafe("acc-1")
  private val lbLogger = LoggerFactory.getLogger(classOf[LoggingAccountService].getName).asInstanceOf[LbLogger]
  private val appender = new ListAppender[ILoggingEvent]()

  override def beforeEach(): Unit =
    appender.list.clear()
    appender.start()
    lbLogger.setLevel(Level.DEBUG)
    lbLogger.setAdditive(false) // capture only here; don't also hit the JSON console appender
    lbLogger.addAppender(appender)

  override def afterEach(): Unit =
    lbLogger.detachAppender(appender)
    lbLogger.setAdditive(true)
    appender.stop()

  private def events: List[ILoggingEvent] = appender.list.asScala.toList

  private def stub(
      write: FutureEither[Account] = FutureEither(Future.successful(Right(Account.opened(id)))),
      read: Either[AppError, Money] = Right(Money.ofMinor(0)),
  ): AccountService = new AccountService:
    def openAccount(rawId: String): FutureEither[Account]               = write
    def deposit(rawId: String, amount: Long): FutureEither[Account]     = write
    def withdraw(rawId: String, amount: Long): FutureEither[Account]    = write
    def getBalance(rawId: String): Either[AppError, Money]              = read
    def getHistory(rawId: String): Either[AppError, List[AccountEvent]] = Right(Nil)

  "a successful command" should "log received + succeeded at INFO with latency" in {
    whenReady(new LoggingAccountService(stub()).deposit("acc-1", 10).value)(_.isRight shouldBe true)
    val msgs = events.map(e => (e.getLevel, e.getFormattedMessage))
    msgs.map(_._1) should contain only Level.INFO
    msgs.map(_._2).mkString(" ") should (
      include("command.received op=deposit") and include("command.succeeded op=deposit") and include("latency_ms=")
    )
  }

  "a business rejection" should "log at INFO as command.rejected" in {
    val svc = new LoggingAccountService(
      stub(write = FutureEither(Future.successful(Left(AppError.InsufficientFunds("acc-1", 0, 10))))),
    )
    whenReady(svc.withdraw("acc-1", 10).value)(_.isLeft shouldBe true)
    val rejected = events.find(_.getFormattedMessage.contains("command.rejected"))
    rejected.map(_.getLevel) shouldBe Some(Level.INFO)
    rejected.map(_.getFormattedMessage).getOrElse("") should include("error=insufficient-funds")
  }

  "an infrastructure failure" should "escalate to WARN as command.failed" in {
    val svc = new LoggingAccountService(
      stub(write = FutureEither(Future.successful(Left(AppError.Persistence("disk full"))))),
    )
    whenReady(svc.openAccount("acc-1").value)(_.isLeft shouldBe true)
    events.find(_.getFormattedMessage.contains("command.failed")).map(_.getLevel) shouldBe Some(Level.WARN)
  }

  "a read" should "log at DEBUG as read.served" in {
    new LoggingAccountService(stub(read = Right(Money.ofMinor(5)))).getBalance("acc-1") shouldBe Right(Money.ofMinor(5))
    events.find(_.getFormattedMessage.contains("read.served")).map(_.getLevel) shouldBe Some(Level.DEBUG)
  }
