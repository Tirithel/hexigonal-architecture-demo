package com.example.ledger.adapter.events

import com.example.ledger.adapter.out.events.InMemoryEventBus
import com.example.ledger.domain.model.{AccountEvent, AccountId, Money}
import org.scalatest.concurrent.Eventually
import org.scalatest.flatspec.AnyFlatSpec
import org.scalatest.matchers.should.Matchers
import org.scalatest.time.{Millis, Seconds, Span}
import java.util.concurrent.ConcurrentLinkedQueue
import scala.concurrent.ExecutionContext
import scala.jdk.CollectionConverters.*

/** Async delivery, unsubscribe, and per-subscriber failure isolation for the plain-Scala bus. */
class InMemoryEventBusSpec extends AnyFlatSpec with Matchers with Eventually:
  private given ExecutionContext = ExecutionContext.global

  override implicit val patienceConfig: PatienceConfig =
    PatienceConfig(timeout = Span(2, Seconds), interval = Span(20, Millis))

  private val event = AccountEvent.Deposited(AccountId.unsafe("a"), Money.ofMinor(10))

  "publish" should "deliver events to subscribers asynchronously" in {
    val bus      = new InMemoryEventBus()
    val received = new ConcurrentLinkedQueue[AccountEvent]()
    bus.subscribe(e => received.add(e))
    bus.publish(List(event))
    eventually(received.asScala.toList shouldBe List(event))
  }

  it should "stop delivering after unsubscribe" in {
    val bus      = new InMemoryEventBus()
    val received = new ConcurrentLinkedQueue[AccountEvent]()
    val unsub    = bus.subscribe(e => received.add(e))
    unsub()
    bus.publish(List(event))
    Thread.sleep(100)
    received.asScala.toList shouldBe Nil
  }

  it should "isolate a failing subscriber and never throw from publish" in {
    val bus      = new InMemoryEventBus()
    val received = new ConcurrentLinkedQueue[AccountEvent]()
    bus.subscribe(_ => throw new RuntimeException("boom"))
    bus.subscribe(e => received.add(e))
    noException should be thrownBy bus.publish(List(event))
    eventually(received.asScala.toList shouldBe List(event))
  }
