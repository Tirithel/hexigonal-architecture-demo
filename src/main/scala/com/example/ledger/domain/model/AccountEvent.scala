package com.example.ledger.domain.model

/** Domain events emitted on a successful write. These are the unit of communication on
  * the in-memory event bus and the source of truth for an account's history.
  */
enum AccountEvent:
  case AccountOpened(id: AccountId)
  case Deposited(id: AccountId, amount: Money)
  case Withdrawn(id: AccountId, amount: Money)

  def accountId: AccountId = this match
    case AccountOpened(id)  => id
    case Deposited(id, _)   => id
    case Withdrawn(id, _)   => id
