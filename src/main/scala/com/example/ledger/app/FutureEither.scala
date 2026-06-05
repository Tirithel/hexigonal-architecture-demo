package com.example.ledger.app

import cats.data.EitherT
import cats.implicits.*
import com.example.ledger.domain.error.AppError
import scala.concurrent.{ExecutionContext, Future}

/** The monadic return type of the asynchronous (write) path: a `Future` of an
  * `Either[AppError, A]`, made composable with for-comprehensions by `EitherT`.
  *
  * This alias lives in `app` rather than `domain` because it names `scala.concurrent.Future`;
  * but it references no adapter technology, so the inbound/outbound ports may use it freely.
  * Every `map`/`flatMap` here needs the injected ASYNC `ExecutionContext` in scope — never
  * `ExecutionContext.global` ambiently.
  */
type FutureEither[A] = EitherT[Future, AppError, A]

object FutureEither:
  /** Lift a synchronous read/validation result into the async write path — the explicit
    * "compose sync into async" seam used throughout the service.
    */
  def fromEither[A](e: Either[AppError, A])(using ExecutionContext): FutureEither[A] =
    EitherT.fromEither[Future](e)

  /** Wrap a `Future[Either[AppError, A]]` produced by an adapter (no EC required). */
  def apply[A](fea: Future[Either[AppError, A]]): FutureEither[A] =
    EitherT(fea)

  def liftF[A](fa: Future[A])(using ExecutionContext): FutureEither[A] =
    EitherT.liftF(fa)

  def pure[A](a: A)(using ExecutionContext): FutureEither[A] =
    EitherT.pure[Future, AppError](a)

  def leftT[A](e: AppError)(using ExecutionContext): FutureEither[A] =
    EitherT.leftT[Future, A](e)
