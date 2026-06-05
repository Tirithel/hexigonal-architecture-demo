package com.example.ledger.observability.metrics

import com.example.ledger.config.MetricsConf
import io.micrometer.core.instrument.MeterRegistry
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import io.micrometer.prometheusmetrics.{PrometheusConfig, PrometheusMeterRegistry}

/** Chooses the concrete `MeterRegistry` from config so the rest of the app depends only on the
  * `MeterRegistry` interface. `SimpleMeterRegistry` for dev/tests; `PrometheusMeterRegistry`
  * exposes a scrape endpoint (see the HTTP adapter).
  */
object RegistryFactory:
  def create(conf: MetricsConf): MeterRegistry =
    conf.registry.toLowerCase match
      case "prometheus" => new PrometheusMeterRegistry(PrometheusConfig.DEFAULT)
      case "simple"     => new SimpleMeterRegistry()
      case other =>
        throw IllegalArgumentException(s"Unknown metrics.registry '$other' (expected: simple | prometheus)")
