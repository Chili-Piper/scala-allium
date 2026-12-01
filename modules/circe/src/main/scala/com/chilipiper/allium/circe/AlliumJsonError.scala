package com.chilipiper.allium.circe

import com.chilipiper.allium.cli.AlliumCli

/** Text that is not the expected JSON. The cause is the jawn parsing or circe decoding failure, when there is one. */
sealed abstract class AlliumJsonError(message: String, cause: Throwable) extends Exception(message, cause)

object AlliumJsonError {

  /** The output of a CLI run, with its exit code and stderr. */
  final case class BadCliOutput(result: AlliumCli.Result, reason: String, failure: Option[Throwable])
      extends AlliumJsonError(
        s"allium ${result.args.mkString(" ")} (exit ${result.exitCode}): $reason" +
          (if (result.stderr.trim.isEmpty) "" else s"\n${result.stderr.trim}"),
        failure.orNull,
      )

  /** A data file (out of scope, superseded, pending). */
  final case class BadDataFile(reason: String, failure: Option[Throwable])
      extends AlliumJsonError(reason, failure.orNull)
}
