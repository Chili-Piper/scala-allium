package com.chilipiper.allium.model

/** One run of the `allium` CLI: its arguments (without the binary), exit code, stdout and stderr. */
final case class CliResult(args: List[String], exitCode: Int, stdout: String, stderr: String)

/** The run of `allium plan <spec>`. */
final case class PlanOutput(result: CliResult)

/** The run of `allium parse <spec>`. */
final case class ParseOutput(result: CliResult)

/** The run of `allium check <specs>`. */
final case class CheckOutput(result: CliResult)

/** A command of the `allium` CLI that this library runs. */
sealed abstract class Command(val name: String) extends Product with Serializable {
  override def toString: String = name
}

object Command {
  case object Check extends Command("check")
  case object Plan extends Command("plan")
  case object Parse extends Command("parse")
}
