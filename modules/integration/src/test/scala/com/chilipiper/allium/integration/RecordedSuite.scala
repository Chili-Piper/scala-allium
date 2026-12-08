package com.chilipiper.allium.integration

import com.chilipiper.allium.circe.{AlliumJson, AlliumJsonError}
import com.chilipiper.allium.cli.TestCli
import com.chilipiper.allium.gate.Recorded
import com.chilipiper.allium.model._

import java.nio.file.{Files, Paths}

/** The output recorded for allium-gate's tests is what the pinned CLI prints, as the decoders see it. */
class RecordedSuite extends munit.FunSuite {

  private def decode(command: Command, result: CliResult): Either[AlliumJsonError, Any] =
    command match {
      case Command.Plan  => AlliumJson.plan(PlanOutput(result))
      case Command.Parse => AlliumJson.parse(ParseOutput(result))
      case Command.Check => AlliumJson.check(CheckOutput(result))
    }

  for {
    recording <- Recorded.all
    command <- List(Command.Plan, Command.Parse, Command.Check)
  } test(s"the recorded `allium $command ${recording.file}` matches the pinned CLI") {
    val root = Files.createTempDirectory(s"allium-${recording.spec}")
    (recording :: recording.uses.map(u => Recorded.all.find(_.spec == u).get)).foreach(Recorded.install(root, _))
    val specs = (recording.uses :+ recording.spec).map(s => Paths.get("specs", s"$s.allium").toString)
    val args = if (command == Command.Check) specs else specs.takeRight(1)
    val actual = TestCli.cli.run(root, command.name :: args: _*)
    val result = actual.fold(e => fail(e.getMessage, e), identity)
    assertEquals(result.exitCode, recording.exitCodes(command), result.stderr)
    val decoded = decode(command, result).map {
      case reports: List[_] => reports.collect { case r: CheckReport if r.specFile == Paths.get(recording.file) => r }
      case other            => other
    }
    assert(decoded.isRight, decoded)
    assertEquals(decoded, decode(command, recording.result(command)))
  }
}
