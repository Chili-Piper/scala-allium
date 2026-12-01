package com.chilipiper.allium.scalatest

import com.chilipiper.allium.model.{Marker, ObligationId, SourceLocation, SpecName}
import org.scalatest.funsuite.AnyFunSuite
import org.scalatest.{Suites, Tag => STag}

class ScalaTestCoverageSuite extends munit.FunSuite {

  private val spec = SpecName("001-a")

  private class Hashing extends AnyFunSuite {
    test("hash is lowercase hex", STag("obligation:contract-invariant.CryptoOps.HashDefinition"), STag("slow")) {
      fail("never runs: only the tags are read")
    }
    test("untagged")(())
  }

  private class Rules extends AnyFunSuite {
    test("revoked token", STag("obligation:rule-failure.Refresh.3"), STag("obligation:rule-failure.Refresh.4"))(())
  }

  test("an obligation:<id> tag of a test is a Tag of the spec; other tags are ignored and nothing runs") {
    val suite = new Hashing
    assertEquals(
      ScalaTestCoverage.markers(suite, spec),
      List(
        Marker(
          spec,
          ObligationId("contract-invariant.CryptoOps.HashDefinition"),
          "obligation:",
          SourceLocation.Test(suite.getClass.getName, "hash is lowercase hex"),
        ),
      ),
    )
  }

  test("several tags of one test, and nested suites, all count") {
    assertEquals(
      ScalaTestCoverage.markers(new Suites(new Hashing, new Rules), spec).map(_.id.value),
      List(
        "contract-invariant.CryptoOps.HashDefinition",
        "rule-failure.Refresh.3",
        "rule-failure.Refresh.4",
      ),
    )
  }

  test("another prefix") {
    class Custom extends AnyFunSuite { test("t", STag("covers:rule-success.R"))(()) }
    assertEquals(ScalaTestCoverage.markers(new Custom, spec, "covers:").map(_.id.value), List("rule-success.R"))
  }

  test("an ignored test covers nothing and is a problem when it carries a marker") {
    class Parked extends AnyFunSuite {
      ignore("parked", STag("obligation:rule-success.Parked"))(())
      ignore("parked, no marker")(())
      test("runs", STag("obligation:rule-success.Runs"))(())
    }
    val suite = new Parked
    assertEquals(ScalaTestCoverage.markers(suite, spec).map(_.id.value), List("rule-success.Runs"))
    assertEquals(
      ScalaTestCoverage.problems(suite).map(_.show),
      List(s"${suite.getClass.getName}: parked: 'parked' is tagged org.scalatest.Ignore"),
    )
  }
}
