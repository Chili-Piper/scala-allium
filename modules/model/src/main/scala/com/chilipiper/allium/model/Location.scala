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
  def spec(name: SpecName): SpecRef = SpecRef(name, specsDir.resolve(s"$name.allium"))
  def featuresOf(spec: SpecName): Path = featuresDir.resolve(spec.value)

  /** The spec a feature file tests: the first directory under `featuresDir` (`features/001-a/sub/x.feature` → `001-a`).
    * `None` for a file outside `featuresDir` or directly in it.
    */
  def specOfFeature(file: Path): Option[SpecName] =
    if (!file.normalize.startsWith(featuresDir.normalize)) None
    else {
      val rest = featuresDir.normalize.relativize(file.normalize)
      if (rest.getNameCount < 2) None else SpecName.parse(rest.getName(0).toString).toOption
    }

  def outOfScopeFile: Path = outOfScope.getOrElse(planFile("out-of-scope.json"))
  def supersededFile: Path = superseded.getOrElse(planFile("superseded.json"))
  def pendingFile: Path = pending.getOrElse(planFile("pending.json"))

  private def planFile(name: String): Path = specsDir.resolve("plan").resolve(name)
}

object Layout {

  /** `specs/<spec>.allium`, `features/<spec>/`, and the data files in `specs/plan/`. */
  val default: Layout = Layout()
}

/** What lets the gate find a test by obligation id (upstream calls it a marker): a tag `<prefix><id>` on a test, for
  * example `@obligation:rule-success.R` on a Gherkin scenario.
  *
  * @param prefix
  *   the tag prefix of the test framework: [[Marker.DefaultPrefix]], `@` before it on a Gherkin scenario
  */
final case class Marker(spec: SpecName, id: ObligationId, prefix: String, location: SourceLocation) {

  /** The tag as written. */
  def label: String = prefix + id
  def show: String = s"${location.show}: $label"
}

object Marker {

  /** The tag prefix of a test: `obligation:<id>`. */
  val DefaultPrefix: String = "obligation:"
}
