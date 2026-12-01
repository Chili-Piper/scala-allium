package com.chilipiper.allium.cli

/** Why the `allium` CLI could not be downloaded or run. */
sealed abstract class AlliumCliError(message: String, cause: Throwable = null) extends Exception(message, cause)

object AlliumCliError {

  /** No `Target` for this OS and architecture. */
  final case class UnsupportedPlatform(osName: String, osArch: String)
      extends AlliumCliError(s"allium: unsupported platform: OS $osName, architecture $osArch")

  /** The release pins no checksum for the target, so it cannot be downloaded safely. */
  final case class NoChecksum(version: Version, target: Target)
      extends AlliumCliError(s"allium $version: no checksum for $target")

  /** The archive does not match its pinned SHA-256. */
  final case class ChecksumMismatch(url: String, expected: Sha256, actual: Sha256)
      extends AlliumCliError(s"allium: $url has SHA-256 $actual, expected $expected")

  /** The archive cannot be downloaded or unpacked. */
  final case class DownloadFailed(url: String, reason: String, failure: Option[Throwable])
      extends AlliumCliError(s"allium: $url: $reason", failure.orNull)

  /** The binary cannot be run, or a file around it cannot be read or written. */
  final case class IoFailed(reason: String, failure: Option[Throwable]) extends AlliumCliError(reason, failure.orNull)

  /** The CLI printed no report. */
  final case class CommandFailed(result: AlliumCli.Result)
      extends AlliumCliError(
        s"allium ${result.args.mkString(" ")} exited with ${result.exitCode} and printed nothing:\n${result.stderr}",
      )
}
