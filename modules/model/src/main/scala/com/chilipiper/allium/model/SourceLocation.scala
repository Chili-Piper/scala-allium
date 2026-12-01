package com.chilipiper.allium.model

import java.nio.file.Path
import scala.jdk.CollectionConverters._

/** Where a test, a tag or a problem is. */
sealed trait SourceLocation extends Product with Serializable {
  def show: String
}

object SourceLocation {

  /** A file, relative to the repository root, and its 1-based line and column when known. Shown with `/` on every
    * platform, as `path:line:column`.
    */
  final case class File(path: Path, line: Option[Int] = None, column: Option[Int] = None) extends SourceLocation {
    def show: String = SourceLocation.show(path) + line.fold("")(l => s":$l" + column.fold("")(c => s":$c"))
  }

  /** A test of a suite (munit, ScalaTest).
    *
    * @param suite
    *   the fully qualified class name of the suite
    */
  final case class Test(suite: String, name: String) extends SourceLocation {
    def show: String = s"$suite: $name"
  }

  /** `path` with `/` between its parts (an absolute path as is). */
  def show(path: Path): String =
    if (path.isAbsolute) path.toString else path.iterator.asScala.mkString("/")
}
