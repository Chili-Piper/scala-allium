package com.chilipiper.allium.gate

import com.chilipiper.allium.circe.{AlliumJson, AlliumJsonError}
import com.chilipiper.allium.cli.AlliumCli
import com.chilipiper.allium.coverage._
import com.chilipiper.allium.lint.AlliumLint
import com.chilipiper.allium.model.{DiagnosticCode, SpecName}
import io.circe.Json

import java.nio.file.{Files, Path}
import scala.jdk.CollectionConverters._
import scala.util.control.NonFatal

/** The coverage gate in one call.
  *
  * [[run]]: for every `*.allium` file in `layout.specsDir`, runs `allium plan` and `allium parse` and adds the
  * obligations of `AnnotationObligations`. Reads the out-of-scope, superseded and pending files of the layout (a file
  * that does not exist has no entries). Then reconciles the obligations with the tags (`Coverage.reconcile`).
  *
  * [[lint]]: `allium check` on the specs directory, and the checks of `AlliumLint`.
  *
  * Each spec is planned and parsed at most once per gate: [[run]] and [[lint]] share the CLI output, also across
  * [[withSettings]] while the specs directory stays the same.
  *
  * {{{
  * ObligationGate(cli, root).run(tags) // Either[ObligationGateError, Reconciliation]
  * }}}
  */
final class ObligationGate private (
    cli: AlliumCli,
    root: Path,
    settings: Settings,
    fatalCodes: Set[DiagnosticCode],
    specs: ObligationGate.Specs,
) {

  import ObligationGate.{attempt, traverse}

  private def layout: Layout = settings.layout

  /** The layout, the spec order and the tag prefix. Default: `Settings.default`. */
  def withSettings(settings: Settings): ObligationGate = {
    val sameSpecs = settings.layout.specsDir == layout.specsDir
    new ObligationGate(
      cli,
      root,
      settings,
      fatalCodes,
      if (sameSpecs) specs else new ObligationGate.Specs(cli, root, settings.layout.specsDir),
    )
  }

  /** The warning codes of `allium check` that [[lint]] reports. Default: `AlliumLint.DefaultFatalCodes`. */
  def withFatalCodes(fatalCodes: Set[DiagnosticCode]): ObligationGate =
    new ObligationGate(cli, root, settings, fatalCodes, specs)

  /** Reconciles the obligations of every spec with `tags`.
    *
    * @param problems
    *   problems found by the caller, for example unreadable feature files or skipped scenarios; they come first in the
    *   result's problems
    * @return
    *   the reconciliation (the gate passes when it `isClean`), or why the specs or data files cannot be read
    */
  def run(tags: List[Tag], problems: List[String] = Nil): Either[ObligationGateError, Reconciliation] =
    for {
      plans <- specs.plans
      outOfScope <- data(layout.outOfScopeFile)(AlliumJson.outOfScope)
      superseded <- data(layout.supersededFile)(AlliumJson.superseded)
      pending <- data(layout.pendingFile)(AlliumJson.pending)
    } yield {
      val result = Coverage.reconcile(plans, tags, outOfScope, superseded, settings, pending)
      result.copy(problems = problems ++ result.problems)
    }

  /** The problems of the specs themselves: the failing diagnostics of `allium check` (`AlliumLint.failing`), then the
    * undeclared `alias/config.param` references (`AlliumLint.undeclaredConfigReferences`), by spec. The gate passes
    * when the list is empty.
    */
  def lint: Either[ObligationGateError, List[String]] =
    for {
      parsed <- specs.parsed
      reports <- cli
        .check(root, root.resolve(layout.specsDir))
        .flatMap(AlliumJson.check)
        .left
        .map(e => new ObligationGateError(s"${layout.specsDir}: allium check: ${e.getMessage}", e))
      asts <- traverse(parsed)(s => s.ast.map(s.name -> _))
    } yield {
      val astOf = asts.toMap
      AlliumLint.failing(reports, fatalCodes).map(_.show) ++
        asts.flatMap { case (name, ast) =>
          AlliumLint.undeclaredConfigReferences(name, ast, astOf.get(_), layout.specFile)
        }
    }

  private def data[A](
      file: String,
  )(decode: String => Either[AlliumJsonError, List[A]]): Either[ObligationGateError, List[A]] = {
    val path = root.resolve(file)
    if (!Files.exists(path))
      Right(Nil)
    else
      attempt(s"$file: cannot read")(Files.readString(path))
        .flatMap(decode(_).left.map(e => new ObligationGateError(s"$file: ${e.getMessage}", e)))
  }

  override def toString: String = s"ObligationGate($cli, $root)"
}

object ObligationGate {

  /** The gate of the repository at `root`, with the `allium` CLI `cli` and `Settings.default`. */
  def apply(cli: AlliumCli, root: Path): ObligationGate =
    new ObligationGate(
      cli,
      root,
      Settings.default,
      AlliumLint.DefaultFatalCodes,
      new Specs(cli, root, Settings.default.layout.specsDir),
    )

  /** One spec and its `allium parse` output. */
  private final class Parsed(val name: SpecName, val file: String, val parse: String) {
    lazy val ast: Either[ObligationGateError, Json] = AlliumJson.single(parse).left.map(cliError(file, "parse"))
  }

  /** The CLI output for the specs of `specsDir`, computed once (lazy vals are thread-safe). */
  private final class Specs(cli: AlliumCli, root: Path, specsDir: String) {

    lazy val parsed: Either[ObligationGateError, List[Parsed]] =
      files.flatMap(traverse(_) { spec =>
        val file = root.relativize(spec).toString
        val name = SpecName(spec.getFileName.toString.stripSuffix(".allium"))
        cli.parse(root, spec).left.map(cliError(file, "parse")).map(new Parsed(name, file, _))
      })

    lazy val plans: Either[ObligationGateError, List[SpecPlan]] =
      parsed.flatMap(traverse(_) { s =>
        for {
          plan <- cli.plan(root, root.resolve(s.file)).flatMap(AlliumJson.plan).left.map(cliError(s.file, "plan"))
          outline <- AlliumJson.outline(s.parse).left.map(cliError(s.file, "parse"))
        } yield SpecPlan(s.name, AnnotationObligations.add(plan, outline))
      })

    private def files: Either[ObligationGateError, List[Path]] = {
      val dir = root.resolve(specsDir)
      attempt(s"$specsDir: cannot list the specs") {
        if (!Files.isDirectory(dir))
          Nil
        else {
          val stream = Files.list(dir)
          try
            stream.iterator.asScala
              .filter(p => Files.isRegularFile(p) && p.getFileName.toString.endsWith(".allium"))
              .toList
              .sorted
          finally stream.close()
        }
      }.filterOrElse(_.nonEmpty, new ObligationGateError(s"$specsDir: no .allium spec in $dir"))
    }
  }

  private def cliError(file: String, command: String)(e: Exception): ObligationGateError =
    new ObligationGateError(s"$file: allium $command: ${e.getMessage}", e)

  /** The first error, or every result in order. */
  private def traverse[A, B](
      as: List[A],
  )(f: A => Either[ObligationGateError, B]): Either[ObligationGateError, List[B]] =
    as.foldLeft[Either[ObligationGateError, List[B]]](Right(Nil))((acc, a) => acc.flatMap(bs => f(a).map(_ :: bs)))
      .map(_.reverse)

  private def attempt[A](what: String)(a: => A): Either[ObligationGateError, A] =
    try Right(a)
    catch { case NonFatal(e) => Left(new ObligationGateError(s"$what: $e", e)) }

}

/** A spec or a data file that cannot be read: the CLI fails, its JSON cannot be decoded, or a file cannot be read. The
  * cause is the `AlliumCliError`, `AlliumJsonError` or I/O failure.
  */
final class ObligationGateError private[gate] (message: String, cause: Throwable = null)
    extends Exception(message, cause)
