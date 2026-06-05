package com.example.ledger.app

import com.example.ledger.config.BlockingPoolConf
import java.util.concurrent.{ArrayBlockingQueue, ThreadFactory, ThreadPoolExecutor, TimeUnit}
import java.util.concurrent.atomic.AtomicInteger
import scala.concurrent.ExecutionContext

/** Owns the two execution contexts and keeps them strictly separate:
  *
  *   - `async`    — CPU-bound, allocation-only `EitherT`/`Future` glue. NO blocking work
  *                  ever runs here, so the global pool is safe.
  *   - `blocking` — a FIXED-size, BOUNDED-queue pool used by exactly one place: the RocksDB
  *                  adapter's async write methods. This quarantines blocking JNI so it can
  *                  never starve the async dispatcher or HTTP request handling.
  *
  * It is injected POSITIONALLY into the repo (not as a `given`) so nothing can accidentally
  * schedule blocking work on the async EC, or vice versa.
  */
final class Dispatchers private (
    val async: ExecutionContext,
    val blocking: ExecutionContext,
    private val pool: ThreadPoolExecutor,
) extends AutoCloseable:
  def close(): Unit =
    pool.shutdown()
    if !pool.awaitTermination(10, TimeUnit.SECONDS) then
      pool.shutdownNow()
      ()

object Dispatchers:
  def create(conf: BlockingPoolConf): Dispatchers =
    val asyncEc = ExecutionContext.global // CPU-bound composition only

    val counter = AtomicInteger(0)
    val threadFactory: ThreadFactory = (r: Runnable) => {
      val t = Thread(r, s"rocksdb-blocking-${counter.incrementAndGet()}")
      t.setDaemon(true) // a wedged write must not keep the JVM alive past shutdown
      t
    }

    val pool = ThreadPoolExecutor(
      conf.size,                                // core == max: fixed size, no churn
      conf.size,
      0L,
      TimeUnit.MILLISECONDS,
      ArrayBlockingQueue[Runnable](conf.capacity),    // bounded backlog
      threadFactory,
      ThreadPoolExecutor.CallerRunsPolicy(),          // natural backpressure when saturated
    )

    new Dispatchers(asyncEc, ExecutionContext.fromExecutor(pool), pool)
