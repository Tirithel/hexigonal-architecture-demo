package com.example.ledger.domain.model

import cats.data.ValidatedNec
import cats.kernel.Monoid
import cats.syntax.all.*
import com.example.ledger.domain.error.AppError

/** Money in integer minor units (e.g. cents). Opaque over Long so floating-point money
  * is impossible by construction.
  */
opaque type Money = Long

object Money:
  val zero: Money = 0L

  /** A non-validating constructor for trusted values (decoded state, internal math). */
  def ofMinor(units: Long): Money = units

  /** Validating constructor for command amounts: must be strictly positive. */
  def positive(units: Long): ValidatedNec[AppError, Money] =
    if units > 0 then units.validNec
    else AppError.NonPositiveAmount(units).invalidNec

  extension (m: Money)
    def minor: Long           = m
    def +(o: Money): Money    = m + o
    def -(o: Money): Money    = m - o
    def >=(o: Money): Boolean = m >= o

  given Monoid[Money] with
    def empty: Money                       = zero
    def combine(a: Money, b: Money): Money = a + b
