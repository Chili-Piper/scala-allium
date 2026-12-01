package com.chilipiper.allium.circe

import com.chilipiper.allium.model.{CheckOutput, CliResult, ParseOutput, PlanOutput}

import java.nio.charset.StandardCharsets.UTF_8

/** Runs of the pinned CLI, recorded under `src/test/resources/cli/<name>/`: the spec files (paths relative to the run's
  * directory) and `stdout.json`. allium-gate's `CliFixturesSuite` checks they still match the pinned CLI; re-record
  * them with `allium <args>` in that directory when it fails.
  */
object CliFixtures {

  final case class Fixture(name: String, args: List[String], exitCode: Int) {
    def specs: List[String] = args.tail
    def spec(path: String): String = resource(s"$name/$path")
    def result: CliResult = CliResult(args, exitCode, resource(s"$name/stdout.json"), "")
  }

  val parse: Fixture = Fixture("parse", List("parse", "spec.allium"), 0)
  val parseUses: Fixture = Fixture("parse-uses", List("parse", "spec.allium"), 0)
  val parseBroken: Fixture = Fixture("parse-broken", List("parse", "spec.allium"), 1)
  val plan: Fixture = Fixture("plan", List("plan", "spec.allium"), 0)
  val check: Fixture = Fixture("check", List("check", "specs/a.allium", "specs/b.allium"), 1)

  val all: List[Fixture] = List(parse, parseUses, parseBroken, plan, check)

  /** A run decoded as its command's output. */
  def decode(result: CliResult): Either[AlliumJsonError, Any] =
    result.args.headOption match {
      case Some("plan")  => AlliumJson.plan(PlanOutput(result))
      case Some("parse") => AlliumJson.parse(ParseOutput(result))
      case _             => AlliumJson.check(CheckOutput(result))
    }

  private def resource(path: String): String = {
    val in = getClass.getResourceAsStream(s"/cli/$path")
    require(in != null, s"no test resource cli/$path")
    try new String(in.readAllBytes(), UTF_8)
    finally in.close()
  }
}
