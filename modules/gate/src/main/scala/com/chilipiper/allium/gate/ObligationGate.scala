package com.chilipiper.allium.gate

import com.chilipiper.allium.circe.{AlliumJson, AlliumJsonError}
import com.chilipiper.allium.cli.{AlliumCli, ParseOutput}
import com.chilipiper.allium.coverage._
import com.chilipiper.allium.lint.AlliumLint
import com.chilipiper.allium.model._
import io.circe.Json

import java.nio.file.{Files, Path}
import scala.jdk.CollectionConverters._
import scala.util.control.NonFatal

/** The coverage gate in one call, on the repository at `root`.
  *
  * [[run]]: for every `*.allium` file in `layout.specsDir`, runs `allium plan` and `allium parse` and adds the
  * obligations of `AnnotationObligations`. Reads the data files ([[exclusions]]). Then reconciles the obligations with
  * the tags (`Coverage.reconcile`).
  *
  * [[lint]]: `allium check` on the specs directory, and the checks of `AlliumLint`.
  *
  * A gate plans and parses each spec at most once: [[run]] and [[lint]] share the CLI output. A `copy` starts afresh.
  *
  * @param specOrder
  *   which specs are later, for the superseded file
  * @param fatalCodes
  *   the warning codes of `allium check` that [[lint]] reports
  */
final case class ObligationGate(
    cli: AlliumCli,
    root: Path,
    layout: Layout = Layout.default,
    specOrder: SpecOrder = SpecOrder.numericPrefix,
    fatalCodes: Set[DiagnosticCode] = AlliumLint.DefaultFatalCodes,
) {

  import ObligationGate.{attempt, traverse}

  private lazy val specs: ObligationGate.Specs = new ObligationGate.Specs(cli, root, layout.specsDir)

  /** Reconciles the obligations of every spec with `tags`.
    *
    * @param problems
    *   problems found by the caller, for example `GherkinCoverage.problems(features)`; they come first in the result
    * @return
    *   the reconciliation (the gate passes when it `isClean`), or why the specs or data files cannot be read
    */
  def run(tags: List[Tag], problems: List[Problem] = Nil): Either[ObligationGateError, Reconciliation] =
    for {
      plans <- specs.plans
      excluded <- exclusions
    } yield {
      val result = Coverage.reconcile(plans, tags, excluded, Settings(layout, specOrder))
      result.copy(problems = problems ++ result.problems)
    }

  /** The out-of-scope, superseded and pending files of the layout. A file that does not exist has no entries. */
  def exclusions: Either[ObligationGateError, Exclusions] =
    for {
      outOfScope <- data(layout.outOfScopeFile)(AlliumJson.outOfScope)
      superseded <- data(layout.supersededFile)(AlliumJson.superseded)
      pending <- data(layout.pendingFile)(AlliumJson.pending)
    } yield Exclusions(outOfScope, superseded, pending)

  /** The problems of the specs themselves: the failing diagnostics of `allium check` (`AlliumLint.failing`), then the
    * undeclared `alias/config.param` references (`AlliumLint.undeclaredConfigReferences`), by spec. The gate passes
    * when the list is empty.
    */
  def lint: Either[ObligationGateError, List[Problem]] =
    for {
      parsed <- specs.parsed
      reports <- cli
        .check(root, parsed.map(_.file))
        .flatMap(AlliumJson.check)
        .left
        .map(e => new ObligationGateError(s"${SourceLocation.show(layout.specsDir)}: allium check: ${e.getMessage}", e))
      asts <- traverse(parsed)(s => s.ast.map(s.name -> _))
    } yield {
      val astOf = asts.toMap
      AlliumLint.failing(reports, fatalCodes) ++
        asts.flatMap { case (name, ast) => AlliumLint.undeclaredConfigReferences(name, ast, astOf.get(_), layout) }
    }

  private def data[A](
      file: Path,
  )(decode: String => Either[AlliumJsonError, List[A]]): Either[ObligationGateError, List[A]] = {
    val path = root.resolve(file)
    val shown = SourceLocation.show(file)
    if (!Files.exists(path))
      Right(Nil)
    else
      attempt(s"$shown: cannot read")(Files.readString(path))
        .flatMap(decode(_).left.map(e => new ObligationGateError(s"$shown: ${e.getMessage}", e)))
  }
}

object ObligationGate {

  /** One spec and its `allium parse` output. */
  private final class Parsed(val name: SpecName, val file: Path, val parse: ParseOutput) {
    lazy val ast: Either[ObligationGateError, Json] = AlliumJson.ast(parse).left.map(cliError(file, "parse"))
  }

  /** The CLI output for the specs of `specsDir`, computed once (lazy vals are thread-safe). */
  private final class Specs(cli: AlliumCli, root: Path, specsDir: Path) {

    lazy val parsed: Either[ObligationGateError, List[Parsed]] =
      files.flatMap(traverse(_) { spec =>
        val file = root.relativize(spec)
        val name = SpecName(spec.getFileName.toString.stripSuffix(".allium"))
        cli.parse(root, file).left.map(cliError(file, "parse")).map(new Parsed(name, file, _))
      })

    lazy val plans: Either[ObligationGateError, List[SpecPlan]] =
      parsed.flatMap(traverse(_) { s =>
        for {
          plan <- cli.plan(root, s.file).flatMap(AlliumJson.plan).left.map(cliError(s.file, "plan"))
          outline <- AlliumJson.parse(s.parse).left.map(cliError(s.file, "parse"))
        } yield SpecPlan(s.name, AnnotationObligations.add(plan, outline))
      })

    private def files: Either[ObligationGateError, List[Path]] = {
      val dir = root.resolve(specsDir)
      val shown = SourceLocation.show(specsDir)
      attempt(s"$shown: cannot list the specs") {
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
      }.filterOrElse(_.nonEmpty, new ObligationGateError(s"$shown: no .allium spec in $dir"))
    }
  }

  private def cliError(file: Path, command: String)(e: Exception): ObligationGateError =
    new ObligationGateError(s"${SourceLocation.show(file)}: allium $command: ${e.getMessage}", e)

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
