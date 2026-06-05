package com.example.ledger.domain.model

/** The account aggregate. State transitions are expressed purely as a fold over events,
  * so the same reducer drives both live writes and history replay.
  */
final case class Account(id: AccountId, balance: Money):
  def applyEvent(event: AccountEvent): Account = event match
    case AccountEvent.AccountOpened(_)     => this
    case AccountEvent.Deposited(_, amount) => copy(balance = balance + amount)
    case AccountEvent.Withdrawn(_, amount) => copy(balance = balance - amount)

object Account:
  def opened(id: AccountId): Account = Account(id, Money.zero)

  def replay(id: AccountId, events: List[AccountEvent]): Account =
    events.foldLeft(opened(id))(_ applyEvent _)
