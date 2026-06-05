package com.example.ledger.adapter.in.http

import org.apache.pekko.http.scaladsl.marshallers.sprayjson.SprayJsonSupport
import spray.json.{DefaultJsonProtocol, RootJsonFormat}

// Request/response DTOs — marshalled at the edge so the domain model (opaque types) never has
// to grow a JSON codec.
final case class AmountRequest(amount: Long)
final case class AccountResponse(id: String, balanceMinor: Long)
final case class BalanceResponse(balanceMinor: Long)
final case class HistoryResponse(events: List[String])
final case class VersionResponse(name: String, version: String, scala: String, builtAt: String)
final case class HealthResponse(status: String)
final case class ErrorResponse(error: String, code: String)

/** spray-json formats. On Scala 3 the construct function is given in the underscore-lambda form
  * (`AmountRequest(_)`) — bare `.apply` eta-expansion is brittle when a companion is present.
  * Field names are recovered by spray-json from the case class itself.
  */
object JsonProtocol extends DefaultJsonProtocol with SprayJsonSupport:
  given RootJsonFormat[AmountRequest]   = jsonFormat1(AmountRequest(_))
  given RootJsonFormat[AccountResponse] = jsonFormat2(AccountResponse(_, _))
  given RootJsonFormat[BalanceResponse] = jsonFormat1(BalanceResponse(_))
  given RootJsonFormat[HistoryResponse] = jsonFormat1(HistoryResponse(_))
  given RootJsonFormat[VersionResponse] = jsonFormat4(VersionResponse(_, _, _, _))
  given RootJsonFormat[HealthResponse]  = jsonFormat1(HealthResponse(_))
  given RootJsonFormat[ErrorResponse]   = jsonFormat2(ErrorResponse(_, _))
