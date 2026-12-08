package com.chilipiper.allium.gate

import com.chilipiper.allium.cli.{AlliumCliError, AlliumRunner}
import com.chilipiper.allium.model._

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path}

/** Specs and what the pinned CLI printed for them, recorded under `src/test/resources/recorded/<spec>/`: the spec
  * `<spec>.allium` and `plan.json`, `parse.json`, `check.json` of `allium <command> specs/<spec>.allium`, run with the
  * specs it `uses` next to it. `check.json` is the spec's own report of `allium check` on the specs it `uses` and the
  * spec, so that the CLI checks references into them. The integration module checks them against the pinned CLI;
  * re-record them there when it fails.
  */
object Recorded {

  /** A recorded spec and the exit codes of its runs. */
  final case class Recording(spec: String, uses: List[String], exitCodes: Map[Command, Int]) {
    def text: String = resource(s"$spec/$spec.allium")
    def file: String = s"specs/$spec.allium"
    def result(command: Command): CliResult =
      CliResult(List(command.name, file), exitCodes(command), resource(s"$spec/${command.name}.json"), "")
  }

  private def exits(plan: Int, parse: Int, check: Int): Map[Command, Int] =
    Map(Command.Plan -> plan, Command.Parse -> parse, Command.Check -> check)

  val orders: Recording = Recording("001-orders", Nil, exits(0, 0, 1))
  val broken: Recording = Recording("002-broken", Nil, exits(1, 1, 1))
  val uses: Recording = Recording("002-uses", List("001-orders"), exits(0, 0, 1))
  val config: Recording = Recording("002-config", Nil, exits(0, 0, 1))

  val all: List[Recording] = List(orders, broken, uses, config)

  /** Writes the spec of `recording` into `<root>/specs/`. */
  def install(root: Path, recording: Recording): Unit = {
    val file = root.resolve(recording.file)
    Files.createDirectories(file.getParent)
    Files.writeString(file, recording.text)
    ()
  }

  /** Answers with the recorded output of the spec of the same file name, wherever it is. `check` of several specs is
    * the output of each, in order, as the CLI prints it.
    */
  object Runner extends AlliumRunner {

    def check(root: Path, specs: List[Path]): Either[AlliumCliError, CheckOutput] =
      specs
        .foldRight[Either[AlliumCliError, List[CliResult]]](Right(Nil))((s, acc) =>
          for {
            r <- recording(s).map(_.result(Command.Check))
            rest <- acc
          } yield r :: rest,
        )
        .map(rs =>
          CheckOutput(
            CliResult(
              Command.Check.name :: specs.map(_.toString),
              rs.map(_.exitCode).max,
              rs.map(_.stdout).mkString("\n"),
              "",
            ),
          ),
        )

    def plan(root: Path, spec: Path): Either[AlliumCliError, PlanOutput] =
      recording(spec).map(r => PlanOutput(r.result(Command.Plan)))

    def parse(root: Path, spec: Path): Either[AlliumCliError, ParseOutput] =
      recording(spec).map(r => ParseOutput(r.result(Command.Parse)))

    private def recording(spec: Path): Either[AlliumCliError, Recording] = {
      val name = spec.getFileName.toString.stripSuffix(Layout.SpecSuffix)
      all.find(_.spec == name).toRight(AlliumCliError.IoFailed(s"no recorded output for $spec", None))
    }
  }

  private def resource(path: String): String = {
    val in = getClass.getResourceAsStream(s"/recorded/$path")
    require(in != null, s"no test resource recorded/$path")
    try new String(in.readAllBytes(), UTF_8)
    finally in.close()
  }
}
