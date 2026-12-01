package com.chilipiper.allium.cli

import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets.{US_ASCII, UTF_8}
import java.nio.file.Files
import java.util.zip.{ZipEntry, ZipOutputStream}
import scala.jdk.CollectionConverters._

class AlliumCliSuite extends munit.FunSuite {

  test("the target follows the OS and architecture") {
    assertEquals(Target.of("Linux", "amd64"), Right(Target.LinuxX64))
    assertEquals(Target.of("Mac OS X", "aarch64"), Right(Target.MacArm64))
    assertEquals(Target.of("Windows 11", "amd64"), Right(Target.WindowsX64))
    assertEquals(Target.of("Windows Server 2022", "x86_64"), Right(Target.WindowsX64))
    assertEquals(Target.of("WINDOWS 10", "amd64"), Right(Target.WindowsX64))
    assertEquals(Target.of("Windows 11", "aarch64"), Left(AlliumCliError.UnsupportedPlatform("Windows 11", "aarch64")))
    assertEquals(Target.of("Linux", "riscv64"), Left(AlliumCliError.UnsupportedPlatform("Linux", "riscv64")))
    assert(Target.of("FreeBSD", "amd64").isLeft)
  }

  test("the archive and the binary in it follow the target") {
    val r = Release.v3_7_2
    assertEquals(
      r.url(Target.WindowsX64),
      "https://github.com/juxt/allium-tools/releases/download/v3.7.2/allium-x86_64-pc-windows-msvc.zip",
    )
    assertEquals(
      r.url(Target.LinuxX64),
      "https://github.com/juxt/allium-tools/releases/download/v3.7.2/allium-x86_64-unknown-linux-gnu.tar.gz",
    )
    assertEquals(
      r.url(Target.MacArm64),
      "https://github.com/juxt/allium-tools/releases/download/v3.7.2/allium-aarch64-apple-darwin.tar.gz",
    )
    assertEquals(Target.WindowsX64.binaryName, "allium.exe")
    assertEquals(Target.LinuxArm64.binaryName, "allium")
  }

  test("every known release pins a checksum for every target") {
    Release.known.foreach { r =>
      assertEquals(
        r.checksums.keySet,
        Set(Target.LinuxX64, Target.LinuxArm64, Target.MacX64, Target.MacArm64, Target.WindowsX64),
      )
    }
    assertEquals(Release.find(Version("3.6.1")), Some(Release.v3_6_1))
    assertEquals(Release.find(Version("0.0.0")), None)
  }

  /** A `.tar.gz` made by the system `tar` from `files`, as a release archive is. */
  private def archive(files: (String, String)*): Array[Byte] = {
    val dir = Files.createTempDirectory("allium-archive")
    files.foreach { case (name, text) => Files.writeString(dir.resolve(name), text) }
    val out = dir.resolve("out.tar.gz")
    val p =
      new ProcessBuilder(("tar" :: "-czf" :: out.toString :: "-C" :: dir.toString :: files.map(_._1).toList).asJava)
        .inheritIO()
        .start()
    assertEquals(p.waitFor(), 0)
    Files.readAllBytes(out)
  }

  /** Tests of the system `tar` path; Windows uses `.zip` only. */
  private def assumeTar(): Unit =
    assume(!sys.props.getOrElse("os.name", "").toLowerCase.contains("windows"), "tar.gz is not used on Windows")

  test("the binary is taken out of a release archive and made executable") {
    assumeTar()
    val bin = Files.createTempDirectory("allium-cli").resolve("3.0.0/allium")
    assertEquals(AlliumCli.install(archive("README" -> "hello", "allium" -> "binary"), Target.LinuxX64, bin), Right(()))
    assertEquals(Files.readString(bin), "binary")
    assert(Files.isExecutable(bin))
    assertEquals(Files.list(bin.getParent).count(), 1L)
  }

  test("an archive without the binary, or not an archive, leaves no binary") {
    assumeTar()
    val bin = Files.createTempDirectory("allium-cli").resolve("3.0.0/allium")
    assertEquals(
      AlliumCli.install(archive("README" -> "hello"), Target.LinuxX64, bin),
      Left("no allium in the archive"),
    )
    assert(
      AlliumCli
        .install("not a tar".getBytes(US_ASCII), Target.LinuxX64, bin)
        .left
        .exists(_.startsWith("tar cannot unpack")),
    )
    assert(!Files.exists(bin))
    assertEquals(Files.list(bin.getParent).count(), 0L)
  }

  /** A `.zip` of `files`, as the Windows release archive is. */
  private def zip(files: (String, String)*): Array[Byte] = {
    val bytes = new ByteArrayOutputStream
    val out = new ZipOutputStream(bytes)
    files.foreach { case (name, text) =>
      out.putNextEntry(new ZipEntry(name))
      out.write(text.getBytes(UTF_8))
      out.closeEntry()
    }
    out.close()
    bytes.toByteArray
  }

  test("the Windows binary is taken out of a zip archive") {
    val bin = Files.createTempDirectory("allium-cli").resolve("3.0.0/allium.exe")
    assertEquals(
      AlliumCli.install(zip("README" -> "hello", "allium.exe" -> "binary"), Target.WindowsX64, bin),
      Right(()),
    )
    assertEquals(Files.readString(bin), "binary")
    assert(Files.isExecutable(bin))
    assertEquals(Files.list(bin.getParent).count(), 1L)
  }

  test("a zip without the binary, with the binary in a subdirectory, or not a zip, leaves no binary") {
    val bin = Files.createTempDirectory("allium-cli").resolve("3.0.0/allium.exe")
    val noBinary = Left("no allium.exe in the archive")
    assertEquals(AlliumCli.install(zip("README" -> "hello"), Target.WindowsX64, bin), noBinary)
    assertEquals(AlliumCli.install(zip("bin/allium.exe" -> "binary"), Target.WindowsX64, bin), noBinary)
    assertEquals(AlliumCli.install("not a zip".getBytes(US_ASCII), Target.WindowsX64, bin), noBinary)
    assert(!Files.exists(bin))
    assertEquals(Files.list(bin.getParent).count(), 0L)
  }

  test("a zip with an entry outside its root is refused and writes nothing (zip-slip)") {
    val root = Files.createTempDirectory("allium-cli")
    val bin = root.resolve("3.0.0/allium.exe")
    List("../allium.exe", "..\\allium.exe", "a/../../allium.exe", "/allium.exe", "C:\\allium.exe").foreach { entry =>
      assertEquals(
        AlliumCli.install(zip(entry -> "evil", "allium.exe" -> "binary"), Target.WindowsX64, bin),
        Left(s"unsafe entry $entry in the archive"),
      )
    }
    assert(!Files.exists(bin))
    assertEquals(Files.list(root).iterator.asScala.map(_.getFileName.toString).toList, List("3.0.0"))
    assertEquals(Files.list(bin.getParent).count(), 0L)
  }

  test("a download with the wrong checksum is refused and leaves no binary") {
    val dir = Files.createTempDirectory("allium-cli")
    val wrong = Release.latest.copy(checksums = Release.latest.checksums.map { case (t, _) => t -> Sha256("0" * 64) })
    val result = AlliumCli.download(wrong, dir)
    result match {
      case Left(e: AlliumCliError.ChecksumMismatch) =>
        assertEquals(e.expected, Sha256("0" * 64))
        assert(e.getMessage.contains("expected 0000"), e.getMessage)
      case other => fail(s"expected a checksum mismatch, got $other")
    }
    assert(
      Files.notExists(dir.resolve(wrong.version.value)) || Files.list(dir.resolve(wrong.version.value)).count() == 0L,
    )
  }

  test("the pinned release downloads, runs, and reports through stdout even on a non-zero exit") {
    val cli = TestCli.cli
    val ok = cli.parseText("-- allium: 3\nrule A {\n    when: X()\n    ensures: Done()\n}\n")
    assert(ok.exists(_.contains("\"declarations\"")), ok)
    val broken = cli.parseText("rule A {\n")
    assert(broken.exists(_.contains("expected '}'")), broken)
    assert(AlliumCli.at(cli.binary).isRight)
    assert(AlliumCli.at(cli.binary.resolveSibling("missing")).left.exists(_.isInstanceOf[AlliumCliError.IoFailed]))
  }

  test("a spec path relative to the working directory or absolute gives the same report") {
    val dir = Files.createTempDirectory("allium-paths")
    val spec = dir.resolve("specs").resolve("a.allium")
    Files.createDirectories(spec.getParent)
    Files.writeString(spec, "-- allium: 3\nrule A {\n    when: X()\n    ensures: Done()\n}\n")
    val relative = TestCli.cli.plan(dir, dir.relativize(spec))
    assert(relative.exists(_.contains("rule-success.A")), relative)
    assertEquals(TestCli.cli.plan(dir, spec), relative)
    assert(TestCli.cli.check(dir, spec.getParent).exists(_.contains("a.allium")))
  }

  test("a run that prints nothing fails with its result") {
    val result = AlliumCli.Result(List("plan", "x.allium"), 2, " \n", "boom")
    assertEquals(result.json, Left(AlliumCliError.CommandFailed(result)))
    assertEquals(
      result.json.left.map(_.getMessage),
      Left("allium plan x.allium exited with 2 and printed nothing:\nboom"),
    )
  }

}
