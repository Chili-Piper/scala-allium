package com.chilipiper.allium.circe

import com.chilipiper.allium.model.{CheckOutput, CliResult, Command, ParseOutput, PlanOutput}

import java.nio.charset.StandardCharsets.UTF_8

/** Runs of the pinned CLI, recorded under `src/test/resources/cli/<name>/`: the spec files (paths relative to the run's
  * directory) and `stdout.json`. the integration module's `CliFixturesSuite` checks they still match the pinned CLI;
  * re-record them with `allium <args>` in that directory when it fails.
  */
object CliFixtures {

  /** `allium <command> <specs>`, run in the fixture's directory. */
  final case class Fixture(name: String, command: Command, specs: List[String], exitCode: Int) {
    def args: List[String] = command.name :: specs
    def spec(path: String): String = resource(s"$name/$path")
    def result: CliResult = CliResult(args, exitCode, resource(s"$name/stdout.json"), "")
    def decoded: Either[AlliumJsonError, Any] = decode(command, result)
  }

  val parse: Fixture = Fixture("parse", Command.Parse, List("spec.allium"), 0)
  val parseUses: Fixture = Fixture("parse-uses", Command.Parse, List("spec.allium"), 0)
  val parseBroken: Fixture = Fixture("parse-broken", Command.Parse, List("spec.allium"), 1)
  val plan: Fixture = Fixture("plan", Command.Plan, List("spec.allium"), 0)
  val check: Fixture = Fixture("check", Command.Check, List("specs/a.allium", "specs/b.allium"), 1)

  val all: List[Fixture] = List(parse, parseUses, parseBroken, plan, check)

  /** A run decoded as the output of `command`. */
  def decode(command: Command, result: CliResult): Either[AlliumJsonError, Any] =
    command match {
      case Command.Plan  => AlliumJson.plan(PlanOutput(result))
      case Command.Parse => AlliumJson.parse(ParseOutput(result))
      case Command.Check => AlliumJson.check(CheckOutput(result))
    }

  private def resource(path: String): String = {
    val in = getClass.getResourceAsStream(s"/cli/$path")
    require(in != null, s"no test resource cli/$path")
    try new String(in.readAllBytes(), UTF_8)
    finally in.close()
  }
}
