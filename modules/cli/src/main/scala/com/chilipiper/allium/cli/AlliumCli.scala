package com.chilipiper.allium.cli

import java.io.{ByteArrayInputStream, ByteArrayOutputStream, InputStream}
import java.net.URI
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.attribute.{PosixFileAttributeView, PosixFilePermission}
import java.nio.file.{Files, Path, StandardCopyOption}
import java.security.MessageDigest
import java.util.zip.ZipInputStream
import scala.jdk.CollectionConverters._
import scala.util.control.NonFatal

/** A runnable `allium` CLI binary.
  *
  * Get one with `AlliumCli.download` (pinned release, checksum-verified) or `AlliumCli.at` (an existing binary).
  */
final class AlliumCli private (val binary: Path) {

  /** Runs `allium <args>` in `cwd`. A non-zero exit is not an error: see `AlliumCli.Result.json`. */
  def run(cwd: Path, args: String*): Either[AlliumCliError, AlliumCli.Result] =
    try {
      val process = new ProcessBuilder((binary.toString +: args).asJava).directory(cwd.toFile).start()
      process.getOutputStream.close()
      val stderr = new ByteArrayOutputStream
      val errReader = new Thread(() => { process.getErrorStream.transferTo(stderr); () })
      errReader.start()
      val stdout = new String(process.getInputStream.readAllBytes(), UTF_8)
      val code = process.waitFor()
      errReader.join()
      Right(AlliumCli.Result(args.toList, code, stdout, new String(stderr.toByteArray, UTF_8)))
    } catch {
      case NonFatal(e) => Left(AlliumCliError.IoFailed(s"cannot run $binary ${args.mkString(" ")}: $e", Some(e)))
    }

  /** `allium check <path>`: one JSON object per spec file. `path` (a spec or a directory) is relative to `cwd`, or
    * absolute.
    */
  def check(cwd: Path, path: Path): Either[AlliumCliError, String] = runOn(cwd, "check", path)

  /** `allium plan <spec>`: the obligations of one spec. `spec` is relative to `cwd`, or absolute. */
  def plan(cwd: Path, spec: Path): Either[AlliumCliError, String] = runOn(cwd, "plan", spec)

  /** `allium parse <spec>`: the AST of one spec. `spec` is relative to `cwd`, or absolute. */
  def parse(cwd: Path, spec: Path): Either[AlliumCliError, String] = runOn(cwd, "parse", spec)

  /** The CLI prints paths as it gets them: pass them relative to `cwd`, with this platform's separator. */
  private def runOn(cwd: Path, command: String, path: Path): Either[AlliumCliError, String] =
    (try {
      val base = cwd.toAbsolutePath.normalize
      Right(base.relativize(base.resolve(path).toAbsolutePath.normalize).toString)
    } catch {
      case NonFatal(e) => Left(AlliumCliError.IoFailed(s"$path is not under $cwd: $e", Some(e)))
    }).flatMap(relative => run(cwd, command, if (relative.isEmpty) "." else relative)).flatMap(_.json)

  /** `allium parse` of a spec given as text (for tests on synthetic specs). */
  def parseText(text: String): Either[AlliumCliError, String] =
    try {
      val dir = Files.createTempDirectory("allium")
      val file = dir.resolve("spec.allium")
      try {
        Files.writeString(file, text)
        parse(dir, file.getFileName)
      } finally {
        Files.deleteIfExists(file)
        Files.deleteIfExists(dir)
        ()
      }
    } catch {
      case NonFatal(e) => Left(AlliumCliError.IoFailed(s"cannot write a temporary spec: $e", Some(e)))
    }

  override def toString: String = s"AlliumCli($binary)"
}

object AlliumCli {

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
  def at(binary: Path): Either[AlliumCliError, AlliumCli] =
    if (Files.isExecutable(binary))
      Right(new AlliumCli(binary))
    else
      Left(AlliumCliError.IoFailed(s"$binary is not an executable file", None))

  /** The binary of `release` for this machine, downloaded into `cacheDir/<version>/` on first use. The archive must
    * match the pinned SHA-256; the binary is not downloaded again while it is in the cache.
    */
  def download(release: Release, cacheDir: Path): Either[AlliumCliError, AlliumCli] =
    Target.current.flatMap { target =>
      val bin = cacheDir.resolve(release.version.value).resolve(target.binaryName)
      if (Files.isExecutable(bin))
        Right(new AlliumCli(bin))
      else
        for {
          expected <- release.checksums.get(target).toRight(AlliumCliError.NoChecksum(release.version, target))
          _ <- fetch(release.url(target), expected, target, bin)
        } yield new AlliumCli(bin)
    }

  private def fetch(url: String, expectedSha256: Sha256, target: Target, bin: Path): Either[AlliumCliError, Unit] =
    try {
      val archive = readAll(URI.create(url).toURL.openStream())
      val actual = sha256(archive)
      if (actual != expectedSha256)
        Left(AlliumCliError.ChecksumMismatch(url, expectedSha256, actual))
      else
        install(archive, target, bin).left.map(AlliumCliError.DownloadFailed(url, _, None))
    } catch {
      case NonFatal(e) => Left(AlliumCliError.DownloadFailed(url, s"cannot download: $e", Some(e)))
    }

  /** Unpacks the binary of a release archive of `target` to `bin`. */
  private[cli] def install(archive: Array[Byte], target: Target, bin: Path): Either[String, Unit] = {
    Files.createDirectories(bin.getParent)
    val work = Files.createTempDirectory(bin.getParent, "allium-unpack")
    try {
      val unpacked =
        if (target.archiveExtension == ".zip") unzip(archive, target.binaryName, work)
        else untar(archive, target.binaryName, work)
      unpacked.map { extracted =>
        makeExecutable(extracted)
        Files.move(extracted, bin, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        ()
      }
    } finally deleteTree(work)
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

  private def readAll(in: InputStream): Array[Byte] =
    try in.readAllBytes()
    finally in.close()

  private[cli] def sha256(bytes: Array[Byte]): Sha256 =
    Sha256(MessageDigest.getInstance("SHA-256").digest(bytes).map("%02x".format(_)).mkString)

}
