package com.example.ledger.adapter.out.events

import com.example.ledger.domain.model.AccountEvent
import com.example.ledger.domain.port.out.EventPublisher
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import scala.concurrent.{ExecutionContext, Future}
import scala.jdk.CollectionConverters.*
import scala.util.control.NonFatal

/** A plain-Scala, in-memory publish/subscribe bus — no library, no cats-effect.
  *
  *   - thread-safe subscriber registry (`ConcurrentHashMap`);
  *   - snapshot-then-dispatch avoids `ConcurrentModificationException` and decouples the
  *     publisher from slow subscribers;
  *   - dispatch runs on the injected ASYNC EC (lightweight callbacks) — never the RocksDB
  *     blocking pool, so a slow subscriber cannot starve writes;
  *   - per-subscriber failure isolation: one throwing handler cannot affect the others, and
  *     `publish` returns immediately and never throws.
  */
final class InMemoryEventBus(using ExecutionContext) extends EventPublisher:
  private type Subscriber = AccountEvent => Unit

  private val ids  = new AtomicLong(0L)
  private val subs = new ConcurrentHashMap[Long, Subscriber]()

  /** Register a subscriber; returns an unsubscribe handle. */
  def subscribe(s: Subscriber): () => Unit =
    val id = ids.getAndIncrement()
    subs.put(id, s)
    () => { subs.remove(id); () }

  def publish(events: List[AccountEvent]): Unit =
    val current = subs.values().asScala.toList // snapshot, then dispatch
    for ev <- events; s <- current do
      Future {
        try s(ev)
        catch case NonFatal(_) => () // isolate per-subscriber failure
      }
