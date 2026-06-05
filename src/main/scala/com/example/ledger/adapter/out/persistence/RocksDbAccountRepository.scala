package com.example.ledger.adapter.out.persistence

import com.example.ledger.app.FutureEither
import com.example.ledger.domain.error.AppError
import com.example.ledger.domain.model.*
import com.example.ledger.domain.port.out.AccountRepository
import org.rocksdb.{RocksDB, WriteBatch, WriteOptions}
import java.nio.charset.StandardCharsets.UTF_8
import scala.concurrent.{ExecutionContext, Future}
import scala.util.control.NonFatal

/** The ONLY file that touches RocksDB JNI. It quarantines all blocking work:
  *
  *   - writes (`save`/`create`) wrap the blocking call in `Future { ... }(blockingEc)`, so the
  *     async dispatcher is never blocked;
  *   - reads (`find`/`history`/`ping`) run synchronously on the caller's thread by contract.
  *
  * `blockingEc` is a POSITIONAL parameter (not a `given`) so neither `EitherT` composition nor
  * Pekko can accidentally schedule on it. History is stored as a single per-account list so the
  * read path needs no iterator/prefix-scan and order is preserved by construction.
  */
final class RocksDbAccountRepository(
    db: RocksDB,
    codec: AccountCodec,
)(blockingEc: ExecutionContext)
    extends AccountRepository:

  private def accountKey(id: AccountId): Array[Byte] = s"a:${id.value}".getBytes(UTF_8)
  private def historyKey(id: AccountId): Array[Byte] = s"h:${id.value}".getBytes(UTF_8)

  // Lock striping: the blocking pool runs several threads, so two writes to the SAME account could
  // otherwise interleave their read-modify-write of the history list and silently drop an event.
  // A fixed stripe array bounds memory while serializing same-account writes (occasional benign
  // false-sharing between different accounts is harmless for correctness).
  private val stripes: Array[AnyRef] = Array.fill(64)(new Object())
  private def lockFor(id: AccountId): AnyRef = stripes(math.floorMod(id.value.hashCode, stripes.length))

  // ── WRITE: async, on the dedicated blocking pool ──

  def save(account: Account, event: AccountEvent): FutureEither[Account] =
    onBlocking {
      lockFor(account.id).synchronized {
        val existing = Option(db.get(historyKey(account.id))).map(codec.decodeHistory).getOrElse(Nil)
        writeBatch(account, existing :+ event)
      }
    }

  def create(account: Account, event: AccountEvent): FutureEither[Account] =
    onBlocking {
      lockFor(account.id).synchronized {
        if Option(db.get(accountKey(account.id))).isDefined then
          Left(AppError.AccountAlreadyExists(account.id.value))
        else writeBatch(account, List(event))
      }
    }

  /** Persist account state + full history list in one batch. `db.write` is atomic across the two
    * keys; the per-account stripe lock (above) serializes the surrounding read-modify-write.
    */
  private def writeBatch(account: Account, history: List[AccountEvent]): Either[AppError, Account] =
    val batch = new WriteBatch()
    val opts  = new WriteOptions()
    try
      batch.put(accountKey(account.id), codec.encodeAccount(account))
      batch.put(historyKey(account.id), codec.encodeHistory(history))
      db.write(opts, batch) // atomic
      Right(account)
    finally
      batch.close()
      opts.close()

  // ── READ: sync, on the caller's thread by design ──

  def find(id: AccountId): Either[AppError, Option[Account]] =
    guard(Option(db.get(accountKey(id))).map(codec.decodeAccount)) // db.get returns null, not Option

  def history(id: AccountId): Either[AppError, List[AccountEvent]] =
    guard(Option(db.get(historyKey(id))).map(codec.decodeHistory).getOrElse(Nil))

  def ping(): Either[AppError, Unit] =
    guard { db.get(accountKey(AccountId.unsafe("__ping__"))); () }

  // ── helpers: never let a native exception escape across the port ──

  private def onBlocking(body: => Either[AppError, Account]): FutureEither[Account] =
    FutureEither(Future {
      try body
      catch case NonFatal(e) => Left(AppError.Persistence(message(e)))
    }(blockingEc))

  private def guard[A](body: => A): Either[AppError, A] =
    try Right(body)
    catch case NonFatal(e) => Left(AppError.Persistence(message(e)))

  private def message(e: Throwable): String =
    Option(e.getMessage).getOrElse(e.getClass.getName)
