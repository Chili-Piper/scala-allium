package com.chilipiper.allium.cli

/** The stdout of `allium plan <spec>`, with the run it came from. Decode it with `AlliumJson.plan` (allium-circe). */
final case class PlanOutput(result: AlliumCli.Result)

/** The stdout of `allium parse <spec>`, with the run it came from. Decode it with `AlliumJson.parse`. */
final case class ParseOutput(result: AlliumCli.Result)

/** The stdout of `allium check <specs>`, with the run it came from. Decode it with `AlliumJson.check`. */
final case class CheckOutput(result: AlliumCli.Result)

/** A CLI command this library runs. */
sealed abstract class Command(val name: String) extends Product with Serializable {
  override def toString: String = name
}

object Command {
  case object Check extends Command("check")
  case object Plan extends Command("plan")
  case object Parse extends Command("parse")
}
