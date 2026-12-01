package com.chilipiper.allium.gate

import com.chilipiper.allium.circe.{AlliumJson, AlliumJsonError}
import com.chilipiper.allium.cli.{AlliumCli, AlliumCliError, Command}
import com.chilipiper.allium.coverage._
import com.chilipiper.allium.lint.AlliumLint
import com.chilipiper.allium.model._

import java.nio.file.{Files, Path}
import scala.jdk.CollectionConverters._
import scala.util.control.NonFatal

/** The coverage gate of the repository at `root`.
  *
  * The specs are the `*.allium` files directly in `layout.specsDir`; one in a subdirectory is a `Problem.NestedSpec` of
  * both [[run]] and [[lint]].
  *
  * [[run]]: runs `allium plan` and `allium parse` on every spec and adds the obligations of `AnnotationObligations`.
  * Reads the data files ([[exclusions]]). Then reconciles the obligations with the markers (`Coverage.reconcile`).
  *
  * [[lint]]: `allium check` on the specs, and the checks of `AlliumLint`.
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

  import ObligationGate.attempt

  private lazy val specs: ObligationGate.Specs = new ObligationGate.Specs(cli, root, layout)

  /** Reconciles the obligations of every spec with `markers`.
    *
    * @param problems
    *   problems found by the caller, for example `GherkinCoverage.problems(features)`; they come first in the result
    * @return
    *   the reconciliation (the gate passes when it `isClean`), or why the specs or data files cannot be read
    */
  def run(markers: List[Marker], problems: List[Problem] = Nil): Either[ObligationGateError, Reconciliation] =
    for {
      found <- specs.found
      plans <- specs.plans
      excluded <- exclusions
    } yield {
      val result = Coverage.reconcile(plans, markers, excluded, layout, specOrder)
      result.copy(problems = problems ++ found.nested.map(Problem.NestedSpec(_)) ++ result.problems)
    }

  /** The out-of-scope, superseded and pending files of the layout. A file that does not exist has no entries. */
  def exclusions: Either[ObligationGateError, Exclusions] =
    for {
      outOfScope <- data(layout.outOfScopeFile)(AlliumJson.outOfScope)
      superseded <- data(layout.supersededFile)(AlliumJson.superseded)
      pending <- data(layout.pendingFile)(AlliumJson.pending)
    } yield Exclusions(outOfScope, superseded, pending)

  /** The problems of the specs themselves, by file: the failing diagnostics of `allium check` (`AlliumLint.failing`),
    * the undeclared `alias/config.param` references (`AlliumLint.undeclaredConfigReferences`), and the nested specs.
    * The gate passes when the list is empty.
    */
  def lint: Either[ObligationGateError, List[Problem]] =
    for {
      found <- specs.found
      parsed <- specs.parsed
      reports <- cli
        .check(root, found.specs.map(_.file))
        .left
        .map(ObligationGateError.CliFailed(layout.specsDir, Command.Check, _))
        .flatMap(AlliumJson.check(_).left.map(ObligationGateError.BadJson(layout.specsDir, _)))
    } yield {
      val problems =
        AlliumLint.failing(reports, fatalCodes) ++
          AlliumLint.undeclaredConfigReferences(parsed.map(p => p.spec -> p.result.module)) ++
          found.nested.map(Problem.NestedSpec(_))
      problems.sortBy(_.location.fold("")(_.show))
    }

  private def data[A](
      file: Path,
  )(decode: String => Either[AlliumJsonError, List[A]]): Either[ObligationGateError, List[A]] = {
    val path = root.resolve(file)
    if (!Files.exists(path))
      Right(Nil)
    else
      attempt(file)(Files.readString(path)).flatMap(decode(_).left.map(ObligationGateError.BadJson(file, _)))
  }
}

object ObligationGate {

  /** The nearest directory, from `from` up, that has `layout.specsDir`: the root of a repository when the build runs in
    * a module directory.
    */
  def findRoot(from: Path, layout: Layout = Layout.default): Either[ObligationGateError, Path] = {
    val start = from.toAbsolutePath.normalize
    Iterator
      .iterate[Option[Path]](Some(start))(_.flatMap(p => Option(p.getParent)))
      .takeWhile(_.isDefined)
      .flatten
      .find(p => Files.isDirectory(p.resolve(layout.specsDir)))
      .toRight(ObligationGateError.RootNotFound(start, layout.specsDir))
  }

  /** The spec files, and the `.allium` files in subdirectories of the specs directory. */
  private final case class Found(specs: List[SpecRef], nested: List[Path])

  /** One spec and its `allium parse` output. */
  private final case class Parsed(spec: SpecRef, result: ParseResult)

  /** The CLI output for the specs of `layout.specsDir`, computed once (lazy vals are thread-safe). */
  private final class Specs(cli: AlliumCli, root: Path, layout: Layout) {

    lazy val found: Either[ObligationGateError, Found] = {
      val dir = root.resolve(layout.specsDir)
      if (!Files.isDirectory(dir)) Left(ObligationGateError.NoSpecs(layout.specsDir))
      else
        attempt(layout.specsDir) {
          val stream = Files.walk(dir)
          try
            stream.iterator.asScala
              .filter(p => Files.isRegularFile(p) && p.getFileName.toString.endsWith(".allium"))
              .map(root.relativize(_))
              .toList
              .sorted
          finally stream.close()
        }.flatMap { files =>
          val (top, nested) = files.partition(f => Option(f.getParent).contains(layout.specsDir.normalize))
          traverse(top) { f =>
            SpecName
              .parse(f.getFileName.toString.stripSuffix(".allium"))
              .left
              .map(ObligationGateError.BadSpecName(f, _))
              .map(layout.spec)
          }.flatMap(specs =>
            if (specs.isEmpty) Left(ObligationGateError.NoSpecs(layout.specsDir)) else Right(Found(specs, nested)),
          )
        }
    }

    lazy val parsed: Either[ObligationGateError, List[Parsed]] =
      found.flatMap(f =>
        traverse(f.specs) { spec =>
          for {
            output <- cli.parse(root, spec.file).left.map(ObligationGateError.CliFailed(spec.file, Command.Parse, _))
            result <- AlliumJson.parse(output).left.map(ObligationGateError.BadJson(spec.file, _))
          } yield Parsed(spec, result)
        },
      )

    lazy val plans: Either[ObligationGateError, List[SpecPlan]] =
      parsed.flatMap(traverse(_) { p =>
        for {
          output <- cli.plan(root, p.spec.file).left.map(ObligationGateError.CliFailed(p.spec.file, Command.Plan, _))
          plan <- AlliumJson.plan(output).left.map(ObligationGateError.BadJson(p.spec.file, _))
        } yield SpecPlan(p.spec.name, AnnotationObligations.add(plan, p.result))
      })
  }

  /** The first error, or every result in order. */
  private def traverse[A, B](
      as: List[A],
  )(f: A => Either[ObligationGateError, B]): Either[ObligationGateError, List[B]] =
    as.foldLeft[Either[ObligationGateError, List[B]]](Right(Nil))((acc, a) => acc.flatMap(bs => f(a).map(_ :: bs)))
      .map(_.reverse)

  private def attempt[A](file: Path)(a: => A): Either[ObligationGateError, A] =
    try Right(a)
    catch { case NonFatal(e) => Left(ObligationGateError.ReadFailed(file, e)) }

}

/** Why the gate cannot read the specs or the data files. Paths are relative to the root. */
sealed abstract class ObligationGateError(message: String, cause: Throwable = null) extends Exception(message, cause)

object ObligationGateError {
  private def shown(p: Path): String = SourceLocation.show(p)

  /** The CLI failed on `file` (a spec, or the specs directory for `check`). */
  final case class CliFailed(file: Path, command: Command, failure: AlliumCliError)
      extends ObligationGateError(s"${shown(file)}: allium $command: ${failure.getMessage}", failure)

  /** The output of the CLI on `file`, or the data file `file`, is not the expected JSON. */
  final case class BadJson(file: Path, failure: AlliumJsonError)
      extends ObligationGateError(s"${shown(file)}: ${failure.getMessage}", failure)

  /** `file` cannot be read or listed. */
  final case class ReadFailed(file: Path, failure: Throwable)
      extends ObligationGateError(s"${shown(file)}: cannot read: $failure", failure)

  /** The specs directory does not exist or has no `.allium` file. */
  final case class NoSpecs(dir: Path) extends ObligationGateError(s"${shown(dir)}: no .allium spec")

  /** A spec file whose name is not a spec name. */
  final case class BadSpecName(file: Path, reason: String) extends ObligationGateError(s"${shown(file)}: $reason")

  /** No directory from `from` up has the specs directory. */
  final case class RootNotFound(from: Path, specsDir: Path)
      extends ObligationGateError(s"no directory from $from up has ${shown(specsDir)}")
}
