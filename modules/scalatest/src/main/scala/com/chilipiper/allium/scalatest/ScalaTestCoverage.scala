package com.chilipiper.allium.scalatest

import com.chilipiper.allium.model.{Marker, ObligationId, Problem, SourceLocation, SpecName}
import org.scalatest.Suite

/** Reads the obligations that ScalaTest tests cover, so unit and property tests count toward the gate.
  *
  * A test covers an obligation of `spec` when it carries the tag `obligation:<id>`:
  * {{{
  * test("hash is lowercase hex", Tag("obligation:contract-invariant.CryptoOps.HashDefinition")) { … }
  * }}}
  * The tags come from `Suite.tags` (registered when the suite is built), not from the source; the tests do not run. An
  * ignored test (`ignore(…)`, tag `org.scalatest.Ignore`) covers nothing.
  */
object ScalaTestCoverage {

  val DefaultPrefix: String = "obligation:"

  private val Ignore = "org.scalatest.Ignore"

  /** The markers of the tests of `suite` and of its nested suites that run, as obligations of `spec`. */
  def markers(suite: Suite, spec: SpecName, prefix: String = DefaultPrefix): List[Marker] =
    all(suite).flatMap { s =>
      s.tags.toList.sortBy(_._1).filterNot(_._2.contains(Ignore)).flatMap { case (test, names) =>
        names.toList.sorted.flatMap { name =>
          if (!name.startsWith(prefix)) Nil
          else
            ObligationId
              .parse(name.drop(prefix.length))
              .toOption
              .map(Marker(spec, _, prefix, SourceLocation.Test(s.suiteName, test)))
              .toList
        }
      }
    }

  /** A problem for every ignored test of `suite` and its nested suites that carries a marker: it covers nothing. */
  def problems(suite: Suite, prefix: String = DefaultPrefix): List[Problem] =
    all(suite).flatMap { s =>
      s.tags.toList.sortBy(_._1).collect {
        case (test, names) if names.contains(Ignore) && names.exists(_.startsWith(prefix)) =>
          Problem.SkippedTest(SourceLocation.Test(s.suiteName, test), test, Ignore)
      }
    }

  private def all(suite: Suite): List[Suite] = suite :: suite.nestedSuites.toList.flatMap(all)

}
