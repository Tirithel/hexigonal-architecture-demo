package com.example.ledger.domain.port.out

import com.example.ledger.domain.model.AccountEvent

/** Driven (outbound) event port. Publishing is fire-and-forget: it never blocks the writer,
  * never throws, and a failed publish must never fail the write that produced the events.
  */
trait EventPublisher:
  def publish(events: List[AccountEvent]): Unit
