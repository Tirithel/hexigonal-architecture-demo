package com.example.ledger.observability.logging

import org.slf4j.{Logger, LoggerFactory}

/** Mix-in giving a class a logger named after itself. */
trait Logging:
  protected val log: Slf4jLogger = Slf4jLogger(LoggerFactory.getLogger(getClass.getName))

/** A thin by-name wrapper over SLF4J: when a level is disabled the message expression is not
  * evaluated at all — the same allocation-avoidance scala-logging gives, with no macro
  * dependency and no extra Scala 3 artifact to track.
  */
final class Slf4jLogger(underlying: Logger):
  def trace(msg: => String): Unit = if underlying.isTraceEnabled then underlying.trace(msg)
  def debug(msg: => String): Unit = if underlying.isDebugEnabled then underlying.debug(msg)
  def info(msg: => String): Unit  = if underlying.isInfoEnabled then underlying.info(msg)
  def warn(msg: => String): Unit  = if underlying.isWarnEnabled then underlying.warn(msg)
  def error(msg: => String): Unit = if underlying.isErrorEnabled then underlying.error(msg)
  def error(msg: => String, t: Throwable): Unit =
    if underlying.isErrorEnabled then underlying.error(msg, t)
