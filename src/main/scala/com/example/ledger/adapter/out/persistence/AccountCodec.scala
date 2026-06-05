package com.example.ledger.adapter.out.persistence

import com.example.ledger.domain.model.*
import java.nio.charset.StandardCharsets.UTF_8

/** Minimal, dependency-free byte codec for persisted state. Tab-delimited; account ids are
  * constrained to `[A-Za-z0-9_-]` (see [[AccountId]]), so neither a tab nor a newline can
  * ever appear inside a field.
  *
  * Decoding trusts data written by this same codec (the DB is private to this adapter), so it uses
  * `AccountId.unsafe`. The arity checks below exist only to turn corruption into a descriptive
  * error; that error is caught by the repository's `guard`/`onBlocking` and mapped to
  * `AppError.Persistence`, so it never escapes the port.
  */
final class AccountCodec:

  def encodeAccount(a: Account): Array[Byte] =
    s"${a.id.value}\t${a.balance.minor}".getBytes(UTF_8)

  def decodeAccount(bytes: Array[Byte]): Account =
    val p = new String(bytes, UTF_8).split("\t", -1)
    require(p.length == 2, s"corrupt account record: expected 2 fields, got ${p.length}")
    Account(AccountId.unsafe(p(0)), Money.ofMinor(p(1).toLong))

  def encodeEvent(e: AccountEvent): String = e match
    case AccountEvent.AccountOpened(id)  => s"O\t${id.value}"
    case AccountEvent.Deposited(id, amt) => s"D\t${id.value}\t${amt.minor}"
    case AccountEvent.Withdrawn(id, amt) => s"W\t${id.value}\t${amt.minor}"

  def decodeEvent(s: String): AccountEvent =
    val p = s.split("\t", -1)
    def field(i: Int): String =
      require(p.length > i, s"corrupt event record '${p.headOption.getOrElse("")}': missing field $i")
      p(i)
    p(0) match
      case "O"   => AccountEvent.AccountOpened(AccountId.unsafe(field(1)))
      case "D"   => AccountEvent.Deposited(AccountId.unsafe(field(1)), Money.ofMinor(field(2).toLong))
      case "W"   => AccountEvent.Withdrawn(AccountId.unsafe(field(1)), Money.ofMinor(field(2).toLong))
      case other => throw IllegalArgumentException(s"unknown event tag: $other")

  def encodeHistory(events: List[AccountEvent]): Array[Byte] =
    events.map(encodeEvent).mkString("\n").getBytes(UTF_8)

  def decodeHistory(bytes: Array[Byte]): List[AccountEvent] =
    val s = new String(bytes, UTF_8)
    if s.isEmpty then Nil
    else s.split("\n", -1).iterator.map(decodeEvent).toList
