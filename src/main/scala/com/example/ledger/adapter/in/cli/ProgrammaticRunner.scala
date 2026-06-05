package com.example.ledger.adapter.in.cli

import cats.implicits.*
import com.example.ledger.app.FutureEither
import com.example.ledger.infra.Version
import com.example.ledger.observability.logging.MdcPropagatingExecutionContext
import com.example.ledger.wiring.AppModule
import java.util.UUID
import scala.concurrent.{Await, ExecutionContext}
import scala.concurrent.duration.*

/** A programmatic (CLI) driving adapter that exercises the use-case ports directly. It shows the
  * `EitherT` for-comprehension at the call site, prints events observed on the bus, and blocks
  * intentionally with `Await` — the CLI *is* the caller. The balance line has no `Await`, making
  * the sync/async split visible.
  */
object ProgrammaticRunner:
  def run(module: AppModule): Unit =
    given ExecutionContext = module.asyncEc

    MdcPropagatingExecutionContext.withCorrelationId(UUID.randomUUID().toString) {
      println(s"== ${Version.full} ==")
      val unsubscribe = module.eventBus.subscribe(ev => println(s"[event] $ev"))

      // ASYNC writes composed monadically; short-circuits on the first Left.
      val program: FutureEither[Unit] =
        for
          _ <- module.service.openAccount("acc-1")
          _ <- module.service.deposit("acc-1", 10000)
          _ <- module.service.withdraw("acc-1", 3000)
        yield ()

      Await.result(program.value, 5.seconds) match
        case Right(_)  => println(s"balance(acc-1)  -> ${module.service.getBalance("acc-1")}") // SYNC, no Await
        case Left(err) => println(s"error           -> $err")

      // The no-overdraft guard short-circuits before any persistence happens.
      val overdraw = Await.result(module.service.withdraw("acc-1", 999999).value, 5.seconds)
      println(s"overdraw(acc-1) -> $overdraw")
      println(s"history(acc-1)  -> ${module.service.getHistory("acc-1")}")

      unsubscribe()
    }
