package com.example.ledger.domain.model

import cats.data.ValidatedNec
import cats.syntax.all.*
import com.example.ledger.domain.error.AppError

/** An account identifier. Opaque over String so the rest of the system cannot pass a
  * raw, unvalidated String where an id is expected.
  */
opaque type AccountId = String

object AccountId:
  private val Pattern = "[A-Za-z0-9_-]{1,64}".r

  /** Smart constructor: the only validating entry point from untrusted input. */
  def fromString(raw: String): ValidatedNec[AppError, AccountId] =
    if Pattern.matches(raw) then raw.validNec
    else AppError.EmptyAccountId.invalidNec

  /** For trusted/already-decoded values only (e.g. bytes read back from storage). */
  def unsafe(raw: String): AccountId = raw

  extension (id: AccountId) def value: String = id
