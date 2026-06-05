package com.example.ledger.observability.metrics

import io.micrometer.core.instrument.MeterRegistry
import io.micrometer.core.instrument.binder.MeterBinder
import io.micrometer.core.instrument.binder.jvm.{ClassLoaderMetrics, JvmGcMetrics, JvmMemoryMetrics, JvmThreadMetrics}
import io.micrometer.core.instrument.binder.system.ProcessorMetrics

/** Binds Micrometer's out-of-the-box JVM/system meters to the registry. `JvmThreadMetrics` is
  * especially useful here: it lets you watch saturation of the dedicated RocksDB blocking pool
  * versus the async dispatcher.
  *
  * Some binders (notably `JvmGcMetrics`) register listeners and are `AutoCloseable`; this returns
  * those so the composition root can release them at shutdown.
  */
object MetricsBinders:
  def bindAll(registry: MeterRegistry): List[AutoCloseable] =
    val binders: List[MeterBinder] = List(
      new JvmMemoryMetrics(),
      new JvmGcMetrics(),
      new JvmThreadMetrics(),
      new ClassLoaderMetrics(),
      new ProcessorMetrics(),
    )
    binders.foreach(_.bindTo(registry))
    binders.collect { case c: AutoCloseable => c }
