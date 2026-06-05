package com.example.ledger.observability.logging

import org.slf4j.MDC
import scala.concurrent.ExecutionContext

/** Wraps an `ExecutionContext` so every task runs with the SLF4J MDC of the thread that
  * SUBMITTED it. MDC is thread-local, so without this a `correlationId` set on a request
  * thread is lost the moment an `EitherT`/`Future` continuation hops to another thread.
  *
  * Captures the context at submission time and restores the worker thread's PRIOR context
  * afterward, so pooled threads are never polluted across unrelated tasks.
  */
final class MdcPropagatingExecutionContext(underlying: ExecutionContext) extends ExecutionContext:

  def execute(runnable: Runnable): Unit =
    val captured = MDC.getCopyOfContextMap // submitter's context (may be null)
    underlying.execute(() => {
      val previous = MDC.getCopyOfContextMap
      setContext(captured)
      try runnable.run()
      finally setContext(previous)
    })

  def reportFailure(cause: Throwable): Unit = underlying.reportFailure(cause)

  private def setContext(ctx: java.util.Map[String, String]): Unit =
    if ctx == null then MDC.clear() else MDC.setContextMap(ctx)

object MdcPropagatingExecutionContext:
  def apply(ec: ExecutionContext): ExecutionContext = new MdcPropagatingExecutionContext(ec)

  /** Run `body` with `correlationId` bound in the MDC, restoring the previous value after. */
  def withCorrelationId[A](correlationId: String)(body: => A): A =
    val previous = MDC.get("correlationId")
    MDC.put("correlationId", correlationId)
    try body
    finally
      if previous == null then MDC.remove("correlationId") else MDC.put("correlationId", previous)
