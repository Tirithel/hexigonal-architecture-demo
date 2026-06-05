package com.example.ledger

import com.example.ledger.adapter.in.cli.ProgrammaticRunner
import com.example.ledger.adapter.in.http.{AccountRoutes, HttpServer}
import com.example.ledger.config.AppConfig
import com.example.ledger.infra.Version
import com.example.ledger.wiring.AppModule
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.Behaviors
import org.slf4j.LoggerFactory
import scala.concurrent.Await
import scala.concurrent.duration.*

/** Entrypoint. Loads config, builds the module once, then drives the SAME wired core from both
  * inbound adapters: the Pekko HTTP server stays up while the programmatic demo runs and prints.
  * A shutdown hook unbinds HTTP, terminates Pekko, and closes the module (draining pools, closing
  * RocksDB, wiping the temp dir).
  */
@main def main(): Unit =
  val log    = LoggerFactory.getLogger("com.example.ledger.Main")
  val config = AppConfig.load()
  val module = AppModule.build(config)

  given system: ActorSystem[Nothing] = ActorSystem(Behaviors.empty, "ledger")

  log.info(s"starting ${Version.full}")

  val routes  = AccountRoutes(module.service, module.repository, module.registry).routes
  val binding = Await.result(HttpServer.start(config.http.host, config.http.port, routes), 10.seconds)
  log.info(s"http bound host=${config.http.host} port=${config.http.port}")

  // Install shutdown BEFORE the demo so Ctrl-C during/after it cleans up.
  sys.addShutdownHook {
    log.info("shutting down")
    Await.ready(binding.unbind(), 5.seconds)
    system.terminate()
    module.close()
  }

  ProgrammaticRunner.run(module)
  log.info("demo complete; HTTP server still running (Ctrl-C to stop)")
