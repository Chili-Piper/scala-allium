package com.chilipiper.allium.cli

import com.chilipiper.allium.model.ParseOutput

import java.nio.file.{Files, Paths}
import scala.util.control.NonFatal

/** The pinned CLI for tests, downloaded once into `target/allium-cli`. */
object TestCli {
  lazy val cli: AlliumCli =
    AlliumCli
      .download(Release.latest, Paths.get(sys.props("user.dir"), "target", "allium-cli").toAbsolutePath)
      .fold(e => throw e, identity)

  /** `allium parse` of a spec given as text. */
  def parseText(text: String): Either[AlliumCliError, ParseOutput] =
    try {
      val dir = Files.createTempDirectory("allium")
      val file = dir.resolve("spec.allium")
      try {
        Files.writeString(file, text)
        cli.parse(dir, file.getFileName)
      } finally {
        Files.deleteIfExists(file)
        Files.deleteIfExists(dir)
        ()
      }
    } catch {
      case NonFatal(e) => Left(AlliumCliError.IoFailed(s"cannot write a temporary spec: $e", Some(e)))
    }
}
