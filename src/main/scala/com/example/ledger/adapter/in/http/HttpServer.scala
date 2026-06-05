package com.example.ledger.adapter.in.http

import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.http.scaladsl.Http
import org.apache.pekko.http.scaladsl.Http.ServerBinding
import org.apache.pekko.http.scaladsl.server.Route
import scala.concurrent.Future

/** Binds the routes and returns the `ServerBinding` (whose `unbind()` is awaited at shutdown).
  * Owns no state — the `ActorSystem` is supplied by the composition root.
  */
object HttpServer:
  def start(host: String, port: Int, routes: Route)(using system: ActorSystem[?]): Future[ServerBinding] =
    Http().newServerAt(host, port).bind(routes)
