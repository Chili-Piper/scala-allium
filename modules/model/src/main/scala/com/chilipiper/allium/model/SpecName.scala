package com.chilipiper.allium.model

/** The name of a spec: its file name without `.allium` (`001-auth` for `specs/001-auth.allium`). Not empty, no `/` or
  * `\`, no `.allium` suffix.
  */
final case class SpecName(value: String) {
  require(SpecName.problem(value).isEmpty, SpecName.problem(value).getOrElse(""))
  override def toString: String = value
}

object SpecName {
  implicit val ordering: Ordering[SpecName] = Ordering.by(_.value)

  def parse(value: String): Either[String, SpecName] = problem(value).toLeft(new SpecName(value))

  private def problem(value: String): Option[String] =
    if (value.isEmpty) Some("a spec name is not empty")
    else if (value.exists(c => c == '/' || c == '\\')) Some(s"a spec name has no path separator: $value")
    else if (value.endsWith(Layout.SpecSuffix)) Some(s"a spec name has no ${Layout.SpecSuffix} suffix: $value")
    else None
}

/** A spec of a repository: its name and its file, relative to the root. Only `Layout.spec` builds one, so the two
  * agree.
  */
sealed abstract case class SpecRef(name: SpecName, file: java.nio.file.Path)

object SpecRef {
  private[model] def apply(name: SpecName, file: java.nio.file.Path): SpecRef = new SpecRef(name, file) {}

  implicit val ordering: Ordering[SpecRef] = Ordering.by(_.name)
}
