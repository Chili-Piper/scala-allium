package com.chilipiper.allium.model

import java.nio.file.Path

/** A reason the gate fails. Filter, group and count by case; `show` is the message. */
sealed trait Problem extends Product with Serializable {

  /** Where the problem is; `None` when the CLI does not say (a diagnostic without a file). */
  def location: Option[SourceLocation]
  def message: String
  def show: String = location.fold(message)(l => s"${l.show}: $message")
}

object Problem {

  private def file(path: Path): Option[SourceLocation] = Some(SourceLocation.File(path))
  private def shown(path: Path): String = SourceLocation.show(path)

  /** A diagnostic of `allium plan` (an error) or `allium check` (an error or a fatal code). */
  final case class SpecDiagnostic(location: Option[SourceLocation], diagnostic: Diagnostic) extends Problem {
    def message: String = (diagnostic.code.map(_.value).toList :+ diagnostic.message).mkString(": ")
  }

  final case class DuplicateObligation(spec: SpecName, specFile: Path, id: ObligationId) extends Problem {
    def location: Option[SourceLocation] = file(specFile)
    def message: String = s"duplicate obligation id $id"
  }

  /** No test covers the obligation, and no data file excludes it. The tag depends on the test: `@obligation:<id>` on a
    * Gherkin scenario in `features`, `obligation:<id>` on a munit or ScalaTest test.
    */
  final case class MissingObligation(spec: SpecName, specFile: Path, obligation: Obligation, features: Path)
      extends Problem {
    def location: Option[SourceLocation] = file(specFile)
    def message: String = {
      val id = obligation.id
      val expression = obligation.expression.fold("")(e => s" [${shorten(e)}]")
      s"$id — ${obligation.description}$expression: no test is tagged obligation:$id " +
        s"(@obligation:$id on a scenario in ${shown(features)}/)"
    }
  }

  /** A tag of a spec that does not exist. */
  final case class UnknownSpec(tag: Tag, specFile: Path) extends Problem {
    def location: Option[SourceLocation] = Some(tag.location)
    def message: String = s"${tag.label}: there is no spec ${shown(specFile)}"
  }

  /** A tag that names no obligation of its spec. */
  final case class UnknownObligation(tag: Tag, specFile: Path) extends Problem {
    def location: Option[SourceLocation] = Some(tag.location)
    def message: String =
      s"${tag.label} is not an obligation of ${shown(specFile)} (see `allium plan ${shown(specFile)}`; " +
        "ids embed clause indexes, so a reordered `requires` renumbers them)"
  }

  /** A tag of an obligation of a superseded construct. */
  final case class SupersededTag(tag: Tag, construct: ConstructRef) extends Problem {
    def location: Option[SourceLocation] = Some(tag.location)
    def message: String =
      s"${tag.label} belongs to the superseded ${construct.construct}; tag the obligations of the superseding construct instead"
  }

  /** An entry of a data file that is wrong or stale. */
  final case class InvalidEntry(file: Path, entry: Exclusion, issue: EntryIssue) extends Problem {
    def location: Option[SourceLocation] = Some(SourceLocation.File(file))
    def message: String = s"${entry.show}: ${issue.show(entry)}"
  }

  /** Cannot read a Gherkin feature file. */
  final case class FeatureParseError(file: SourceLocation.File, message: String) extends Problem {
    def location: Option[SourceLocation] = Some(file)
  }

  /** A scenario tagged to skip (`@wip`, `@ignore`, …). */
  final case class SkippedScenario(file: SourceLocation.File, scenario: String, tag: String) extends Problem {
    def location: Option[SourceLocation] = Some(file)
    def message: String = s"'$scenario' is tagged $tag"
  }

  /** An `alias/config.param` whose `param` the config block of the aliased spec does not declare. */
  final case class UndeclaredConfigReference(
      spec: SpecName,
      specFile: Path,
      alias: String,
      param: String,
      target: SpecName,
      targetFile: Path,
  ) extends Problem {
    def location: Option[SourceLocation] = file(specFile)
    def message: String = s"$alias/config.$param is not declared in the config block of ${shown(targetFile)}"
  }

  /** A problem of the caller's own checks. */
  final case class Custom(location: Option[SourceLocation], message: String) extends Problem

  private val MaxLength = 160

  private def shorten(text: String): String =
    if (text.length <= MaxLength) text else text.take(MaxLength - 1) + "…"
}

/** What is wrong with a data file entry. */
sealed trait EntryIssue extends Product with Serializable {
  def show(entry: Exclusion): String
}

object EntryIssue {
  private def list(entry: Exclusion): String =
    entry match {
      case _: OutOfScope   => "the out-of-scope list"
      case _: Supersession => "the superseded list"
      case _: Pending      => "the pending list"
    }

  final case class NoSpec(specFile: Path) extends EntryIssue {
    def show(entry: Exclusion): String = s"there is no spec ${SourceLocation.show(specFile)}"
  }

  final case class NoObligation(specFile: Path, id: ObligationId) extends EntryIssue {
    def show(entry: Exclusion): String =
      s"${SourceLocation.show(specFile)} has no obligation $id: remove the stale entry"
  }

  final case class NoConstruct(specFile: Path, construct: ConstructName) extends EntryIssue {
    def show(entry: Exclusion): String =
      s"${SourceLocation.show(specFile)} has no obligations for $construct: remove the stale entry"
  }

  case object Covered extends EntryIssue {
    def show(entry: Exclusion): String = s"covered by a test: remove it from ${list(entry)}"
  }

  /** A pending obligation that is out of scope or superseded. */
  case object Excluded extends EntryIssue {
    def show(entry: Exclusion): String = s"out of scope or superseded: remove it from ${list(entry)}"
  }

  final case class Duplicate(times: Int) extends EntryIssue {
    def show(entry: Exclusion): String = s"listed $times times"
  }

  /** A superseding construct that is not in a later spec. */
  final case class NotLater(by: ConstructRef) extends EntryIssue {
    def show(entry: Exclusion): String = s"${by.show} cannot supersede ${entry.show}: it is not in a later spec"
  }

  /** A superseding construct that is not a rule. */
  final case class NotARule(by: ConstructRef, specFile: Path) extends EntryIssue {
    def show(entry: Exclusion): String =
      s"${by.show} is not a rule of ${SourceLocation.show(specFile)} (no rule-success.${by.construct})"
  }

  /** A superseding construct that is itself superseded. */
  final case class SupersededSuccessor(by: ConstructRef) extends EntryIssue {
    def show(entry: Exclusion): String = s"${by.show} is itself superseded: name what supersedes it"
  }
}
