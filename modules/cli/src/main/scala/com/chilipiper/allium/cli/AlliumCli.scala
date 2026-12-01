package com.chilipiper.allium.cli

import java.io.{ByteArrayInputStream, ByteArrayOutputStream}
import java.net.URI
import java.net.http.HttpClient.Redirect
import java.net.http.HttpResponse.BodyHandlers
import java.net.http.{HttpClient, HttpRequest, HttpTimeoutException}
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.attribute.{PosixFileAttributeView, PosixFilePermission}
import java.nio.file.{Files, Path, StandardCopyOption}
import java.security.MessageDigest
import java.time.Duration
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream
import scala.jdk.CollectionConverters._
import scala.util.control.NonFatal

/** A runnable `allium` CLI binary.
  *
  * Get one with `AlliumCli.download` (pinned release, checksum-verified) or `AlliumCli.at` (an existing binary).
  *
  * @param timeout
  *   how long one CLI run may take before it is killed
  */
final class AlliumCli private (val binary: Path, val timeout: Duration) {

  /** Runs `allium <args>` in `root`. A non-zero exit is not an error: see `AlliumCli.Result.json`. */
  def run(root: Path, args: String*): Either[AlliumCliError, AlliumCli.Result] =
    try {
      val process = new ProcessBuilder((binary.toString +: args).asJava).directory(root.toFile).start()
      process.getOutputStream.close()
      val stdout = new ByteArrayOutputStream
      val stderr = new ByteArrayOutputStream
      val readers = List(process.getInputStream -> stdout, process.getErrorStream -> stderr).map { case (in, out) =>
        val t = new Thread(() => { in.transferTo(out); () })
        t.setDaemon(true)
        t.start()
        t
      }
      if (!process.waitFor(timeout.toMillis, TimeUnit.MILLISECONDS)) {
        process.destroyForcibly()
        Left(AlliumCliError.TimedOut(args.toList, timeout))
      } else {
        readers.foreach(_.join())
        Right(
          AlliumCli.Result(
            args.toList,
            process.exitValue(),
            new String(stdout.toByteArray, UTF_8),
            new String(stderr.toByteArray, UTF_8),
          ),
        )
      }
    } catch {
      case NonFatal(e) => Left(AlliumCliError.IoFailed(s"cannot run $binary ${args.mkString(" ")}: $e", Some(e)))
    }

  /** `allium check <specs>`: one JSON object per spec file. The paths are relative to `root`, or absolute under it. */
  def check(root: Path, specs: List[Path]): Either[AlliumCliError, CheckOutput] =
    specs
      .foldRight[Either[AlliumCliError, List[String]]](Right(Nil))((p, acc) =>
        for {
          r <- relative(root, p)
          rest <- acc
        } yield r :: rest,
      )
      .flatMap(paths => run(root, Command.Check.name :: paths: _*))
      .flatMap(r => r.json.map(_ => CheckOutput(r)))

  /** `allium plan <spec>`: the obligations of one spec. `spec` is relative to `root`, or absolute under it. */
  def plan(root: Path, spec: Path): Either[AlliumCliError, PlanOutput] =
    relative(root, spec).flatMap(run(root, Command.Plan.name, _)).flatMap(r => r.json.map(_ => PlanOutput(r)))

  /** `allium parse <spec>`: the AST of one spec. `spec` is relative to `root`, or absolute under it. */
  def parse(root: Path, spec: Path): Either[AlliumCliError, ParseOutput] =
    relative(root, spec).flatMap(run(root, Command.Parse.name, _)).flatMap(r => r.json.map(_ => ParseOutput(r)))

  /** The CLI prints paths as it gets them: pass them relative to `root`, with this platform's separator. */
  private def relative(root: Path, path: Path): Either[AlliumCliError, String] =
    try {
      val base = root.toAbsolutePath.normalize
      val target = base.resolve(path).toAbsolutePath.normalize
      if (!target.startsWith(base)) Left(AlliumCliError.OutsideRoot(path, root))
      else Right(Option(base.relativize(target).toString).filter(_.nonEmpty).getOrElse("."))
    } catch {
      case NonFatal(_) => Left(AlliumCliError.OutsideRoot(path, root))
    }

  override def toString: String = s"AlliumCli($binary)"
}

object AlliumCli {

  /** How long one CLI run may take by default. */
  val DefaultTimeout: Duration = Duration.ofMinutes(2)

  /** How long the download may take by default, and how long to wait for a connection. */
  val DefaultDownloadTimeout: Duration = Duration.ofMinutes(5)
  private val ConnectTimeout: Duration = Duration.ofSeconds(30)

  /** The output of one CLI run. */
  final case class Result(args: List[String], exitCode: Int, stdout: String, stderr: String) {

    /** The JSON report on stdout. The CLI exits non-zero on warnings (`check`) and on error diagnostics (`plan`,
      * `parse`) and still prints the report, so only an empty stdout is an error.
      */
    def json: Either[AlliumCliError, String] =
      if (stdout.trim.nonEmpty)
        Right(stdout)
      else
        Left(AlliumCliError.CommandFailed(this))
  }

  /** An existing binary, for example one on the `PATH` or built locally. */
  def at(binary: Path, timeout: Duration = DefaultTimeout): Either[AlliumCliError, AlliumCli] =
    if (Files.isExecutable(binary))
      Right(new AlliumCli(binary, timeout))
    else
      Left(AlliumCliError.IoFailed(s"$binary is not an executable file", None))

  /** The binary of `release` for this machine, downloaded into `cacheDir/<version>/` on first use. The archive must
    * match the pinned SHA-256; the binary is not downloaded again while it is in the cache. The cached binary is not
    * hashed again: the pins cover the archives, not the binaries, and whoever can write the cache can also replace a
    * stored hash.
    */
  def download(
      release: Release,
      cacheDir: Path,
      timeout: Duration = DefaultTimeout,
      downloadTimeout: Duration = DefaultDownloadTimeout,
  ): Either[AlliumCliError, AlliumCli] =
    Target.current.flatMap { target =>
      val bin = cacheDir.resolve(release.version.value).resolve(target.binaryName)
      if (Files.isRegularFile(bin) && Files.isExecutable(bin))
        Right(new AlliumCli(bin, timeout))
      else
        for {
          expected <- release.checksums.get(target).toRight(AlliumCliError.NoChecksum(release.version, target))
          _ <- fetch(release.url(target), expected, target, bin, downloadTimeout)
        } yield new AlliumCli(bin, timeout)
    }

  private def fetch(
      url: URI,
      expected: Sha256,
      target: Target,
      bin: Path,
      timeout: Duration,
  ): Either[AlliumCliError, Unit] =
    try {
      val client = HttpClient.newBuilder().connectTimeout(ConnectTimeout).followRedirects(Redirect.NORMAL).build()
      val response =
        client.send(HttpRequest.newBuilder(url).timeout(timeout).GET().build(), BodyHandlers.ofByteArray())
      if (response.statusCode != 200)
        Left(AlliumCliError.DownloadFailed(url, s"HTTP ${response.statusCode}", None))
      else {
        val actual = Sha256.of(MessageDigest.getInstance("SHA-256").digest(response.body))
        if (actual != expected)
          Left(AlliumCliError.ChecksumMismatch(url, expected, actual))
        else
          install(response.body, target, bin).left.map(AlliumCliError.DownloadFailed(url, _, None))
      }
    } catch {
      case _: HttpTimeoutException => Left(AlliumCliError.DownloadTimedOut(url, timeout))
      case NonFatal(e)             => Left(AlliumCliError.DownloadFailed(url, s"cannot download: $e", Some(e)))
    }

  /** Unpacks the binary of a release archive of `target` to `bin`. */
  private[cli] def install(archive: Array[Byte], target: Target, bin: Path): Either[String, Unit] = {
    Files.createDirectories(bin.getParent)
    val work = Files.createTempDirectory(bin.getParent, "allium-unpack")
    try {
      val unpacked =
        if (target.archiveExtension == ".zip") unzip(archive, target.binaryName, work)
        else untar(archive, target.binaryName, work)
      unpacked.flatMap { extracted =>
        makeExecutable(extracted)
        place(extracted, bin)
      }
    } finally deleteTree(work)
  }

  /** Moves `extracted` to `bin`. When another JVM installed `bin` first (on Windows a binary in use cannot be
    * replaced), its binary is used.
    */
  private[cli] def place(extracted: Path, bin: Path): Either[String, Unit] =
    try {
      Files.move(extracted, bin, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
      Right(())
    } catch {
      case NonFatal(_) if Files.isRegularFile(bin) && Files.isExecutable(bin) => Right(())
      case NonFatal(e)                                                        => Left(s"cannot install $bin: $e")
    }

  /** Unpacks a `.tar.gz` into `work` with the system `tar`. */
  private def untar(archive: Array[Byte], name: String, work: Path): Either[String, Path] = {
    val file = work.resolve("allium.tar.gz")
    Files.write(file, archive)
    val process = new ProcessBuilder("tar", "-xzf", file.toString, "-C", work.toString)
      .redirectErrorStream(true)
      .start()
    process.getOutputStream.close()
    val output = new String(process.getInputStream.readAllBytes(), UTF_8)
    val extracted = work.resolve(name)
    if (process.waitFor() != 0) Left(s"tar cannot unpack the archive: $output")
    else if (!Files.isRegularFile(extracted)) Left(s"no $name in the archive")
    else Right(extracted)
  }

  /** Copies the top-level entry `name` of a `.zip` into `work`. Refuses an archive with an entry outside its root. */
  private def unzip(archive: Array[Byte], name: String, work: Path): Either[String, Path] = {
    val zip = new ZipInputStream(new ByteArrayInputStream(archive))
    try {
      val extracted = work.resolve(name)
      @annotation.tailrec
      def loop(found: Boolean): Either[String, Path] =
        Option(zip.getNextEntry) match {
          case None                          => if (found) Right(extracted) else Left(s"no $name in the archive")
          case Some(e) if escapes(e.getName) => Left(s"unsafe entry ${e.getName} in the archive")
          case Some(e) if !e.isDirectory && e.getName == name =>
            Files.copy(zip, extracted, StandardCopyOption.REPLACE_EXISTING)
            loop(found = true)
          case Some(_) => loop(found)
        }
      loop(found = false)
    } catch {
      case NonFatal(e) => Left(s"cannot unpack the archive: $e")
    } finally zip.close()
  }

  /** An archive entry name that is absolute or climbs out of the archive root (zip-slip). */
  private def escapes(entry: String): Boolean =
    entry.startsWith("/") || entry.startsWith("\\") || entry.contains(":") || entry.split("[/\\\\]").contains("..")

  /** Sets `rwxr-xr-x` where the file system has POSIX permissions (not on Windows). */
  private def makeExecutable(file: Path): Unit =
    if (Files.getFileStore(file).supportsFileAttributeView(classOf[PosixFileAttributeView])) {
      Files.setPosixFilePermissions(
        file,
        Set(
          PosixFilePermission.OWNER_READ,
          PosixFilePermission.OWNER_WRITE,
          PosixFilePermission.OWNER_EXECUTE,
          PosixFilePermission.GROUP_READ,
          PosixFilePermission.GROUP_EXECUTE,
          PosixFilePermission.OTHERS_READ,
          PosixFilePermission.OTHERS_EXECUTE,
        ).asJava,
      )
      ()
    }

  private def deleteTree(dir: Path): Unit = {
    val paths = Files.walk(dir)
    try paths.iterator.asScala.toList.reverse.foreach(Files.deleteIfExists(_))
    finally paths.close()
  }

}
