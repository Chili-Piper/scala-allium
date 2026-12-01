package com.chilipiper.allium.model

import java.nio.file.Path

/** A reason the gate fails. Filter, group and count by case; `show` is the message. */
sealed trait Problem extends Product with Serializable {

  /** Where the problem is; `None` when the CLI does not say (a diagnostic of `allium parse`, with a span only). */
  def location: Option[SourceLocation]
  def message: String
  def show: String = location.fold(message)(l => s"${l.show}: $message")
}

object Problem {

  /** One line per problem, for an assertion message. */
  def summary(problems: List[Problem]): String = problems.map(_.show).mkString("\n")

  private def file(path: Path): Option[SourceLocation] = Some(SourceLocation.File(path))
  private def shown(path: Path): String = SourceLocation.show(path)

  /** A diagnostic of `allium plan` (an error) or `allium check` (an error or a fatal code). */
  final case class SpecDiagnostic(diagnostic: Diagnostic) extends Problem {
    def location: Option[SourceLocation] =
      diagnostic.position match {
        case Position.At(l) => Some(SourceLocation.File(l.file, Some(l.line)))
        case Position.In(_) => None
      }
    def message: String = diagnostic.show
  }

  final case class DuplicateObligation(spec: SpecRef, id: ObligationId) extends Problem {
    def location: Option[SourceLocation] = file(spec.file)
    def message: String = s"duplicate obligation id $id"
  }

  /** No test covers the obligation, and no data file excludes it. The marker depends on the test: `@obligation:<id>` on
    * a Gherkin scenario in `features`, `obligation:<id>` on a munit or ScalaTest test.
    */
  final case class MissingObligation(spec: SpecRef, obligation: Obligation, features: Path) extends Problem {
    def location: Option[SourceLocation] = file(spec.file)
    def message: String = {
      val id = obligation.id
      val expression = obligation.expression.fold("")(e => s" [${shorten(e)}]")
      s"$id — ${obligation.description}$expression: no test is tagged obligation:$id " +
        s"(@obligation:$id on a scenario in ${shown(features)}/)"
    }
  }

  /** A marker of a spec that does not exist. */
  final case class UnknownSpec(marker: Marker, spec: SpecRef) extends Problem {
    def location: Option[SourceLocation] = Some(marker.location)
    def message: String = s"${marker.label}: there is no spec ${shown(spec.file)}"
  }

  /** A marker that names no obligation of its spec. */
  final case class UnknownObligation(marker: Marker, spec: SpecRef) extends Problem {
    def location: Option[SourceLocation] = Some(marker.location)
    def message: String =
      s"${marker.label} is not an obligation of ${shown(spec.file)} (see `allium plan ${shown(spec.file)}`; " +
        "ids embed clause indexes, so a reordered `requires` renumbers them)"
  }

  /** A marker of an obligation of a superseded construct. */
  final case class SupersededMarker(marker: Marker, construct: ConstructRef) extends Problem {
    def location: Option[SourceLocation] = Some(marker.location)
    def message: String =
      s"${marker.label} belongs to the superseded ${construct.construct}; " +
        "mark the obligations of the superseding construct instead"
  }

  /** An entry of a data file that is wrong or stale. */
  final case class InvalidEntry(file: Path, entry: Exclusion, issue: EntryIssue) extends Problem {
    def location: Option[SourceLocation] = Some(SourceLocation.File(file))
    def message: String = s"${entry.show}: ${issue.show(entry)}"
  }

  /** A `.allium` file in a subdirectory of the specs directory: the gate plans only `<specsDir>/<spec>.allium`. */
  final case class NestedSpec(file: Path) extends Problem {
    def location: Option[SourceLocation] = Some(SourceLocation.File(file))
    def message: String = "a spec in a subdirectory is not planned: move it to the specs directory"
  }

  /** A file that cannot be read. */
  final case class UnreadableFile(file: Path, reason: String) extends Problem {
    def location: Option[SourceLocation] = Some(SourceLocation.File(file))
    def message: String = s"cannot read: $reason"
  }

  /** Invalid Gherkin. */
  final case class FeatureParseError(file: SourceLocation.File, message: String) extends Problem {
    def location: Option[SourceLocation] = Some(file)
  }

  /** A test that does not run: a scenario tagged to skip (`@wip`), an ignored or pending munit or ScalaTest test. */
  final case class SkippedTest(test: SourceLocation, name: String, tag: String) extends Problem {
    def location: Option[SourceLocation] = Some(test)
    def message: String = s"'$name' is tagged $tag"
  }

  /** A Scenario Outline without example rows: it runs nothing. */
  final case class NoExamples(file: SourceLocation.File, scenario: String) extends Problem {
    def location: Option[SourceLocation] = Some(file)
    def message: String = s"'$scenario' has no example rows, so it runs nothing"
  }

  /** An `alias/config.param` whose `param` the config block of the aliased spec does not declare. */
  final case class UndeclaredConfigReference(spec: SpecRef, reference: ConfigReference, target: SpecRef)
      extends Problem {
    def location: Option[SourceLocation] = file(spec.file)
    def message: String =
      s"${reference.alias}/config.${reference.param} is not declared in the config block of ${shown(target.file)}"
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

  final case class NoSpec(spec: SpecRef) extends EntryIssue {
    def show(entry: Exclusion): String = s"there is no spec ${SourceLocation.show(spec.file)}"
  }

  final case class NoObligation(spec: SpecRef, id: ObligationId) extends EntryIssue {
    def show(entry: Exclusion): String =
      s"${SourceLocation.show(spec.file)} has no obligation $id: remove the stale entry"
  }

  final case class NoConstruct(spec: SpecRef, construct: ConstructName) extends EntryIssue {
    def show(entry: Exclusion): String =
      s"${SourceLocation.show(spec.file)} has no obligations for $construct: remove the stale entry"
  }

  /** A category entry that matches no obligation. */
  case object NoMatch extends EntryIssue {
    def show(entry: Exclusion): String = "no obligation has this category: remove the stale entry"
  }

  case object Covered extends EntryIssue {
    def show(entry: Exclusion): String = s"covered by a test: remove it from ${list(entry)}"
  }

  /** A pending obligation that is out of scope or superseded. */
  case object Excluded extends EntryIssue {
    def show(entry: Exclusion): String = s"out of scope or superseded: remove it from ${list(entry)}"
  }

  /** The same entry is listed `times` times (at least 2). */
  final case class Duplicate(times: Int) extends EntryIssue {
    require(times >= 2, s"a duplicate is listed at least twice: $times")
    def show(entry: Exclusion): String = s"listed $times times"
  }

  /** A superseding construct that is not in a later spec. */
  final case class NotLater(by: ConstructRef) extends EntryIssue {
    def show(entry: Exclusion): String = s"${by.show} cannot supersede ${entry.show}: it is not in a later spec"
  }

  /** A superseding construct that is not a rule. */
  final case class NotARule(by: ConstructRef, spec: SpecRef) extends EntryIssue {
    def show(entry: Exclusion): String =
      s"${by.show} is not a rule of ${SourceLocation.show(spec.file)} (no rule-success.${by.construct})"
  }

  /** A superseding construct that is itself superseded. */
  final case class SupersededSuccessor(by: ConstructRef) extends EntryIssue {
    def show(entry: Exclusion): String = s"${by.show} is itself superseded: name what supersedes it"
  }
}
