package com.chilipiper.allium.model

import java.nio.file.{Path, Paths}
import scala.jdk.CollectionConverters._

/** Where a test, a tag or a problem is. */
sealed trait SourceLocation extends Product with Serializable {
  def show: String
}

object SourceLocation {

  /** A file, relative to the repository root, and its 1-based line when known. Shown with `/` on every platform. */
  final case class File(path: Path, line: Option[Int] = None) extends SourceLocation {
    def show: String = SourceLocation.show(path) + line.fold("")(l => s":$l")
  }

  /** A test of a suite (munit, ScalaTest). */
  final case class Test(suite: String, name: String) extends SourceLocation {
    def show: String = s"$suite: $name"
  }

  /** `path` with `/` between its parts (an absolute path as is). */
  def show(path: Path): String =
    if (path.isAbsolute) path.toString else path.iterator.asScala.mkString("/")
}

/** Where the files of a repository are, relative to its root.
  *
  * @param specsDir
  *   the specs, `<specsDir>/<spec>.allium`
  * @param featuresDir
  *   the Gherkin features, the `.feature` files of `<spec>` in `<featuresDir>/<spec>/`
  * @param outOfScope
  *   the out-of-scope file; default `<specsDir>/plan/out-of-scope.json`
  * @param superseded
  *   the superseded file; default `<specsDir>/plan/superseded.json`
  * @param pending
  *   the pending file; default `<specsDir>/plan/pending.json`
  */
final case class Layout(
    specsDir: Path = Paths.get("specs"),
    featuresDir: Path = Paths.get("features"),
    outOfScope: Option[Path] = None,
    superseded: Option[Path] = None,
    pending: Option[Path] = None,
) {
  def specFile(spec: SpecName): Path = specsDir.resolve(s"$spec.allium")
  def featuresOf(spec: SpecName): Path = featuresDir.resolve(spec.value)

  def outOfScopeFile: Path = outOfScope.getOrElse(planFile("out-of-scope.json"))
  def supersededFile: Path = superseded.getOrElse(planFile("superseded.json"))
  def pendingFile: Path = pending.getOrElse(planFile("pending.json"))

  private def planFile(name: String): Path = specsDir.resolve("plan").resolve(name)
}

object Layout {

  /** `specs/<spec>.allium`, `features/<spec>/`, and the data files in `specs/plan/`. */
  val default: Layout = Layout()
}

/** A reference from a test to an obligation, for example the `@obligation:<id>` tag of a Gherkin scenario.
  *
  * @param label
  *   the tag as written, for messages (`@obligation:rule-success.R`)
  */
final case class Tag(spec: SpecName, id: ObligationId, label: String, location: SourceLocation) {
  def show: String = s"${location.show}: $label"
}
