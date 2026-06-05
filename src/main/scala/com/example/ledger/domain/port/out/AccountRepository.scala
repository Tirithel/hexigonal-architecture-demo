package com.example.ledger.domain.port.out

import com.example.ledger.app.FutureEither
import com.example.ledger.domain.error.AppError
import com.example.ledger.domain.model.*

/** Driven (outbound) persistence port. The async/sync asymmetry lives in the port itself:
  * writes are asynchronous (the adapter offloads blocking JNI onto the dedicated blocking
  * dispatcher); reads are synchronous (the adapter blocks the caller's thread by design).
  */
trait AccountRepository:
  // ── WRITE: async ──
  /** Persist updated account state plus its event. */
  def save(account: Account, event: AccountEvent): FutureEither[Account]

  /** Create a brand-new account; `Left(AccountAlreadyExists)` if the id is already present. */
  def create(account: Account, event: AccountEvent): FutureEither[Account]

  // ── READ: sync ──
  def find(id: AccountId): Either[AppError, Option[Account]]
  def history(id: AccountId): Either[AppError, List[AccountEvent]]

  /** Cheap liveness probe used by the HTTP health endpoint (exercises the JNI read path). */
  def ping(): Either[AppError, Unit]
