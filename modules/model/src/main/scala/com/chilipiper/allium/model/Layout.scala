package com.chilipiper.allium.model

import java.nio.file.{Path, Paths}

/** Where the specs and data files of a repository are, relative to its root.
  *
  * @param specsDir
  *   the directory of the specs
  * @param outOfScope
  *   the out-of-scope file; default `<specsDir>/plan/out-of-scope.json`
  * @param superseded
  *   the superseded file; default `<specsDir>/plan/superseded.json`
  * @param pending
  *   the pending file; default `<specsDir>/plan/pending.json`
  * @param specFiles
  *   where in `specsDir` the file of a spec is
  */
final case class Layout(
    specsDir: Path = Paths.get("specs"),
    outOfScope: Option[Path] = None,
    superseded: Option[Path] = None,
    pending: Option[Path] = None,
    specFiles: SpecFiles = SpecFiles.Flat,
) {
  def spec(name: SpecName): SpecRef = {
    val dir = specFiles match {
      case SpecFiles.Flat         => specsDir
      case SpecFiles.PerDirectory => specsDir.resolve(name.value)
    }
    SpecRef(name, dir.resolve(name.value + Layout.SpecSuffix))
  }

  /** Where the spec files are, for messages: `specs/<spec>.allium`. */
  def specPattern: String = {
    val dir = SourceLocation.show(specsDir)
    specFiles match {
      case SpecFiles.Flat         => s"$dir/<spec>${Layout.SpecSuffix}"
      case SpecFiles.PerDirectory => s"$dir/<spec>/<spec>${Layout.SpecSuffix}"
    }
  }

  /** The spec with the name of `file`, a `.allium` file: an error when its name is not a spec name. */
  def specOf(file: Path): Either[String, SpecRef] =
    SpecName.parse(file.getFileName.toString.stripSuffix(Layout.SpecSuffix)).map(spec)

  def outOfScopeFile: Path = outOfScope.getOrElse(planFile("out-of-scope.json"))
  def supersededFile: Path = superseded.getOrElse(planFile("superseded.json"))
  def pendingFile: Path = pending.getOrElse(planFile("pending.json"))

  private def planFile(name: String): Path = specsDir.resolve("plan").resolve(name)
}

/** Where in the specs directory the file of a spec is. */
sealed trait SpecFiles

object SpecFiles {

  /** `<specsDir>/<spec>.allium` */
  case object Flat extends SpecFiles

  /** `<specsDir>/<spec>/<spec>.allium`: a directory per spec, which can also have its features and its document. */
  case object PerDirectory extends SpecFiles
}

object Layout {

  /** The suffix of a spec file. */
  val SpecSuffix: String = ".allium"

  /** `specs/<spec>.allium`, and the data files in `specs/plan/`. */
  val default: Layout = Layout()
}
