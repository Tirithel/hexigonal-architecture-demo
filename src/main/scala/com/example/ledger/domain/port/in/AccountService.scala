package com.example.ledger.domain.port.in

import com.example.ledger.app.FutureEither
import com.example.ledger.domain.error.AppError
import com.example.ledger.domain.model.*

/** The driving (inbound) port — the application's use cases. A single combined port keeps
  * both inbound adapters (HTTP, CLI) pointed at one symbol; the async/sync split is encoded
  * in the RETURN TYPES, which is the only place it needs to live.
  */
trait AccountService:
  // ── COMMANDS: asynchronous, emit domain events on success ──
  def openAccount(rawId: String): FutureEither[Account]
  def deposit(rawId: String, amount: Long): FutureEither[Account]
  def withdraw(rawId: String, amount: Long): FutureEither[Account]

  // ── QUERIES: synchronous, the caller blocks intentionally ──
  def getBalance(rawId: String): Either[AppError, Money]
  def getHistory(rawId: String): Either[AppError, List[AccountEvent]]
