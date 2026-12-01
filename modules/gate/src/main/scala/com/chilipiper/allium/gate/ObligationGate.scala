package com.chilipiper.allium.gate

import com.chilipiper.allium.circe.{AlliumJson, AlliumJsonError}
import com.chilipiper.allium.cli.AlliumCli
import com.chilipiper.allium.coverage._
import com.chilipiper.allium.model.SpecName

import java.nio.file.{Files, Path}
import scala.jdk.CollectionConverters._
import scala.util.control.NonFatal

/** The coverage gate in one call.
  *
  * For every `*.allium` file in `layout.specsDir`, runs `allium plan` and `allium parse` and adds the obligations of
  * `AnnotationObligations`. Reads the out-of-scope, superseded and pending files of the layout (a file that does not
  * exist has no entries). Then reconciles the obligations with the tags (`Coverage.reconcile`).
  *
  * {{{
  * ObligationGate(cli, root).run(tags) // Either[ObligationGateError, Reconciliation]
  * }}}
  */
final class ObligationGate private (cli: AlliumCli, root: Path, settings: Settings) {

  private def layout: Layout = settings.layout

  /** The layout, the spec order and the tag prefix. Default: `Settings.default`. */
  def withSettings(settings: Settings): ObligationGate = new ObligationGate(cli, root, settings)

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
      specs <- specFiles
      plans <- specs.foldLeft[Either[ObligationGateError, List[SpecPlan]]](Right(Nil))((acc, p) =>
        acc.flatMap(ps => specPlan(p).map(_ :: ps)),
      )
      outOfScope <- data(layout.outOfScopeFile)(AlliumJson.outOfScope)
      superseded <- data(layout.supersededFile)(AlliumJson.superseded)
      pending <- data(layout.pendingFile)(AlliumJson.pending)
    } yield {
      val result = Coverage.reconcile(plans.reverse, tags, outOfScope, superseded, settings, pending)
      result.copy(problems = problems ++ result.problems)
    }

  private def specFiles: Either[ObligationGateError, List[Path]] = {
    val dir = root.resolve(layout.specsDir)
    attempt(s"${layout.specsDir}: cannot list the specs") {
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
    }.filterOrElse(_.nonEmpty, new ObligationGateError(s"${layout.specsDir}: no .allium spec in $dir"))
  }

  private def specPlan(spec: Path): Either[ObligationGateError, SpecPlan] = {
    val file = root.relativize(spec).toString
    def error(command: String)(e: Exception) = new ObligationGateError(s"$file: allium $command: ${e.getMessage}", e)
    for {
      plan <- cli.plan(root, file).flatMap(AlliumJson.plan).left.map(error("plan"))
      outline <- cli.parse(root, file).flatMap(AlliumJson.outline).left.map(error("parse"))
    } yield SpecPlan(
      SpecName(spec.getFileName.toString.stripSuffix(".allium")),
      AnnotationObligations.add(plan, outline),
    )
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

  private def attempt[A](what: String)(a: => A): Either[ObligationGateError, A] =
    try Right(a)
    catch { case NonFatal(e) => Left(new ObligationGateError(s"$what: $e", e)) }

  override def toString: String = s"ObligationGate($cli, $root)"
}

object ObligationGate {

  /** The gate of the repository at `root`, with the `allium` CLI `cli` and `Settings.default`. */
  def apply(cli: AlliumCli, root: Path): ObligationGate = new ObligationGate(cli, root, Settings.default)

}

/** A spec or a data file that cannot be read: the CLI fails, its JSON cannot be decoded, or a file cannot be read. The
  * cause is the `AlliumCliError`, `AlliumJsonError` or I/O failure.
  */
final class ObligationGateError private[gate] (message: String, cause: Throwable = null)
    extends Exception(message, cause)
