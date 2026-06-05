package com.example.ledger.adapter.in.http

import com.example.ledger.app.FutureEither
import com.example.ledger.domain.error.AppError
import com.example.ledger.domain.model.{Account, AccountEvent}
import com.example.ledger.domain.port.in.AccountService
import com.example.ledger.domain.port.out.AccountRepository
import com.example.ledger.infra.Version
import io.micrometer.core.instrument.MeterRegistry
import io.micrometer.prometheusmetrics.PrometheusMeterRegistry
import org.apache.pekko.http.scaladsl.model.headers.RawHeader
import org.apache.pekko.http.scaladsl.model.{ContentTypes, HttpEntity, StatusCode, StatusCodes}
import org.apache.pekko.http.scaladsl.server.Directives.*
import org.apache.pekko.http.scaladsl.server.Route
import org.slf4j.MDC
import java.util.UUID
import scala.util.{Failure, Success}

/** The Pekko HTTP driving adapter. POST = asynchronous write (unwrap `.value` with `onComplete`);
  * GET = synchronous read (plain `match` on the `Either`, no async combinator). Both go through
  * the same wired `AccountService`. `AppError -> HTTP status` mapping lives in one place.
  */
final class AccountRoutes(
    service: AccountService,
    repository: AccountRepository,
    registry: MeterRegistry,
):
  import JsonProtocol.given

  val routes: Route =
    withCorrelationId { _ =>
      concat(infraRoutes, accountRoutes)
    }

  // ── operational / observability routes ──
  private val infraRoutes: Route =
    concat(
      (get & path("health")) {
        repository.ping() match
          case Right(_) => complete(StatusCodes.OK -> HealthResponse("UP"))
          case Left(_)  => complete(StatusCodes.ServiceUnavailable -> HealthResponse("DOWN"))
      },
      (get & (path("version") | path("info"))) {
        complete(VersionResponse(Version.name, Version.version, Version.scalaV, Version.builtAt))
      },
      (get & path("metrics")) {
        registry match
          case p: PrometheusMeterRegistry =>
            complete(HttpEntity(ContentTypes.`text/plain(UTF-8)`, p.scrape()))
          case _ =>
            complete(StatusCodes.NotFound -> ErrorResponse("metrics endpoint requires the prometheus registry", "metrics-disabled"))
      },
    )

  // ── account use-case routes ──
  private val accountRoutes: Route =
    pathPrefix("accounts" / Segment) { rawId =>
      concat(
        // ASYNC WRITES
        (post & path("deposit") & entity(as[AmountRequest])) { req =>
          completeWrite(service.deposit(rawId, req.amount))
        },
        (post & path("withdraw") & entity(as[AmountRequest])) { req =>
          completeWrite(service.withdraw(rawId, req.amount))
        },
        (post & pathEndOrSingleSlash) {
          onComplete(service.openAccount(rawId).value) {
            case Success(Right(a)) => complete(StatusCodes.Created -> toResp(a))
            case Success(Left(e))  => complete(statusFor(e) -> errResp(e))
            case Failure(ex)       => complete(StatusCodes.InternalServerError -> exResp(ex))
          }
        },
        // SYNC READS (no onComplete — plain Either). These block the Pekko dispatcher thread on a
        // fast RocksDB point lookup — acceptable for local/ephemeral storage. If reads ever back a
        // remote/slow store, wrap them in `Future(read)(blockingEc)` here rather than changing the port.
        (get & path("balance")) {
          service.getBalance(rawId) match
            case Right(m) => complete(StatusCodes.OK -> BalanceResponse(m.minor))
            case Left(e)  => complete(statusFor(e) -> errResp(e))
        },
        (get & path("history")) {
          service.getHistory(rawId) match
            case Right(events) => complete(StatusCodes.OK -> HistoryResponse(events.map(describe)))
            case Left(e)       => complete(statusFor(e) -> errResp(e))
        },
      )
    }

  // ── helpers ──

  private def completeWrite(out: => FutureEither[Account]): Route =
    onComplete(out.value) {
      case Success(Right(a)) => complete(StatusCodes.OK -> toResp(a))
      case Success(Left(e))  => complete(statusFor(e) -> errResp(e))
      case Failure(ex)       => complete(StatusCodes.InternalServerError -> exResp(ex))
    }

  /** Accept an inbound X-Correlation-Id or mint one; seed the MDC and echo it back. */
  private def withCorrelationId(inner: String => Route): Route =
    optionalHeaderValueByName("X-Correlation-Id") { maybe =>
      val correlationId = maybe.getOrElse(UUID.randomUUID().toString)
      MDC.put("correlationId", correlationId)
      respondWithHeader(RawHeader("X-Correlation-Id", correlationId)) {
        inner(correlationId)
      }
    }

  private def statusFor(e: AppError): StatusCode = e match
    case _: AppError.AccountNotFound      => StatusCodes.NotFound
    case _: AppError.AccountAlreadyExists => StatusCodes.Conflict
    case _: AppError.InsufficientFunds    => StatusCodes.UnprocessableContent
    case _: AppError.Persistence          => StatusCodes.InternalServerError
    case _                                => StatusCodes.BadRequest // validation, empty id, non-positive amount

  private def toResp(a: Account): AccountResponse  = AccountResponse(a.id.value, a.balance.minor)
  private def errResp(e: AppError): ErrorResponse  = ErrorResponse(e.message, e.code) // client-safe text + stable code
  private def exResp(ex: Throwable): ErrorResponse = ErrorResponse(Option(ex.getMessage).getOrElse(ex.toString), "exception")
  private def describe(e: AccountEvent): String    = e.toString
