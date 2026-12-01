package com.chilipiper.allium.munit

import com.chilipiper.allium.model.{Marker, ObligationId, Problem, SourceLocation, SpecName}

/** Reads the obligations that munit tests cover, so unit and property tests count toward the gate.
  *
  * A test covers an obligation of `spec` when it carries the tag `obligation:<id>`:
  * {{{
  * test("hash is lowercase hex".tag(new munit.Tag("obligation:contract-invariant.CryptoOps.HashDefinition"))) { … }
  * }}}
  * The tags come from `munitTests()` (registered when the suite is built), not from the source; the tests do not run.
  * An ignored or pending test (`munit.Ignore`, `munit.Pending`) covers nothing.
  */
object MunitCoverage {

  val DefaultPrefix: String = "obligation:"

  private val skipping: Set[_root_.munit.Tag] = Set(_root_.munit.Ignore, _root_.munit.Pending)

  /** The markers of the tests of `suite` that run, as obligations of `spec`. */
  def markers(suite: _root_.munit.Suite, spec: SpecName, prefix: String = DefaultPrefix): List[Marker] =
    suite.munitTests().toList.filterNot(_.tags.exists(skipping.contains)).flatMap { t =>
      t.tags.toList.map(_.value).sorted.flatMap { name =>
        if (!name.startsWith(prefix)) Nil
        else
          ObligationId
            .parse(name.drop(prefix.length))
            .toOption
            .map(Marker(spec, _, prefix, SourceLocation.Test(suite.getClass.getName, t.name)))
            .toList
      }
    }

  /** A problem for every ignored or pending test of `suite` that carries a marker: it covers nothing. */
  def problems(suite: _root_.munit.Suite, prefix: String = DefaultPrefix): List[Problem] =
    suite.munitTests().toList.flatMap { t =>
      val skip = t.tags.find(skipping.contains)
      if (skip.isEmpty || !t.tags.exists(_.value.startsWith(prefix))) Nil
      else
        skip.toList.map(s => Problem.SkippedTest(SourceLocation.Test(suite.getClass.getName, t.name), t.name, s.value))
    }

}
