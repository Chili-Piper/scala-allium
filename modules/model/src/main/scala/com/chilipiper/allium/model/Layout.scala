package com.chilipiper.allium.model

import java.nio.file.{Path, Paths}

/** Where the specs and data files of a repository are, relative to its root.
  *
  * @param specsDir
  *   the specs, `<specsDir>/<spec>.allium`
  * @param outOfScope
  *   the out-of-scope file; default `<specsDir>/plan/out-of-scope.json`
  * @param superseded
  *   the superseded file; default `<specsDir>/plan/superseded.json`
  * @param pending
  *   the pending file; default `<specsDir>/plan/pending.json`
  */
final case class Layout(
    specsDir: Path = Paths.get("specs"),
    outOfScope: Option[Path] = None,
    superseded: Option[Path] = None,
    pending: Option[Path] = None,
) {
  def spec(name: SpecName): SpecRef = SpecRef(name, specsDir.resolve(name.value + Layout.SpecSuffix))

  /** The spec of `file`, a `.allium` file of `specsDir`: an error when its name is not a spec name. */
  def specOf(file: Path): Either[String, SpecRef] =
    SpecName.parse(file.getFileName.toString.stripSuffix(Layout.SpecSuffix)).map(spec)

  def outOfScopeFile: Path = outOfScope.getOrElse(planFile("out-of-scope.json"))
  def supersededFile: Path = superseded.getOrElse(planFile("superseded.json"))
  def pendingFile: Path = pending.getOrElse(planFile("pending.json"))

  private def planFile(name: String): Path = specsDir.resolve("plan").resolve(name)
}

object Layout {

  /** The suffix of a spec file. */
  val SpecSuffix: String = ".allium"

  /** `specs/<spec>.allium`, and the data files in `specs/plan/`. */
  val default: Layout = Layout()
}
