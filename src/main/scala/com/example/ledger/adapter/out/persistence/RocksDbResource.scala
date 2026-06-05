package com.example.ledger.adapter.out.persistence

import org.rocksdb.{Options, RocksDB}
import java.nio.file.{Files, Path}
import java.util.Comparator
import scala.util.Try

/** Owns the native RocksDB handles and (when ephemeral) the backing temp directory.
  * RocksDB has no true in-memory backend on the JVM, so "in-memory" is modelled as a fresh
  * temp directory created on startup and wiped on `close()`. Closing order matters: the DB
  * must be closed before the `Options` it was opened with.
  */
final class RocksDbResource private (
    val db: RocksDB,
    private val opts: Options,
    private val dir: Path,
    private val ephemeral: Boolean,
) extends AutoCloseable:

  def close(): Unit =
    Try(db.close())
    Try(opts.close())
    if ephemeral then deleteRecursively(dir)

  private def deleteRecursively(p: Path): Unit =
    Try {
      Files.walk(p).sorted(Comparator.reverseOrder()).forEach { path =>
        Files.deleteIfExists(path)
        ()
      }
    }

object RocksDbResource:
  RocksDB.loadLibrary() // load the native library exactly once, at class-load

  /** `path = None` => a fresh ephemeral temp dir (wiped on close); `Some(p)` => a fixed dir. */
  def open(path: Option[String]): RocksDbResource =
    val ephemeral = path.isEmpty
    val dir       = path.map(Path.of(_)).getOrElse(Files.createTempDirectory("account-ledger-rocksdb-"))
    Files.createDirectories(dir)
    val opts = new Options().setCreateIfMissing(true)
    val db   = RocksDB.open(opts, dir.toString) // throws RocksDBException -> caught at startup
    new RocksDbResource(db, opts, dir, ephemeral)
