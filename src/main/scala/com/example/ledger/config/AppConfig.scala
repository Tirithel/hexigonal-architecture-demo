package com.example.ledger.config

import pureconfig.*
// Scala 3 `derives ConfigReader` is supported directly from `pureconfig.*` (0.17.7+).

// Field names are single lowercase words on purpose, so the HOCON keys match the field
// names verbatim regardless of any camelCase<->kebab-case mapping. Every nested product
// carries its own `derives ConfigReader` (derivation is not deep).

final case class RocksDbConf(path: Option[String]) derives ConfigReader
final case class BlockingPoolConf(size: Int, capacity: Int) derives ConfigReader
final case class HttpConf(host: String, port: Int) derives ConfigReader
final case class MetricsConf(enabled: Boolean, registry: String) derives ConfigReader

final case class AppConfig(
    rocksdb: RocksDbConf,
    blocking: BlockingPoolConf,
    http: HttpConf,
    metrics: MetricsConf,
) derives ConfigReader

object AppConfig:
  /** Load and validate config at startup; fail fast with a descriptive error otherwise. */
  def load(): AppConfig =
    ConfigSource.default.at("ledger").loadOrThrow[AppConfig]
