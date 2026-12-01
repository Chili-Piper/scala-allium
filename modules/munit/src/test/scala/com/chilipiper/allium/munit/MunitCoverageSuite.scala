package com.chilipiper.allium.munit

import com.chilipiper.allium.model.{Marker, ObligationId, SourceLocation, SpecName}

class MunitCoverageSuite extends _root_.munit.FunSuite {

  private val spec = SpecName("001-a")

  private class Hashing extends _root_.munit.FunSuite {
    test(
      "hash is lowercase hex"
        .tag(new _root_.munit.Tag("obligation:contract-invariant.CryptoOps.HashDefinition"))
        .tag(new _root_.munit.Tag("slow")),
    ) {
      fail("never runs: only the tags are read")
    }
    test("revoked token".tag(new _root_.munit.Tag("obligation:rule-failure.Refresh.3")))(())
    test("untagged")(())
    test("ignored".ignore.tag(new _root_.munit.Tag("obligation:rule-success.Ignored")))(())
    test("pending".pending.tag(new _root_.munit.Tag("obligation:rule-success.Pending")))(())
    test("ignored, no marker".ignore)(())
  }

  test("an obligation:<id> tag of a test is a Tag of the spec; other tags are ignored and nothing runs") {
    val suite = new Hashing
    assertEquals(
      MunitCoverage.markers(suite, spec),
      List(
        Marker(
          spec,
          ObligationId("contract-invariant.CryptoOps.HashDefinition"),
          "obligation:",
          SourceLocation.Test(suite.getClass.getName, "hash is lowercase hex"),
        ),
        Marker(
          spec,
          ObligationId("rule-failure.Refresh.3"),
          "obligation:",
          SourceLocation.Test(suite.getClass.getName, "revoked token"),
        ),
      ),
    )
  }

  test("another prefix") {
    class Custom extends _root_.munit.FunSuite { test("t".tag(new _root_.munit.Tag("covers:rule-success.R")))(()) }
    assertEquals(MunitCoverage.markers(new Custom, spec, "covers:").map(_.id.value), List("rule-success.R"))
  }

  test("an ignored or pending test covers nothing and is a problem when it carries a marker") {
    val suite = new Hashing
    assert(!MunitCoverage.markers(suite, spec).exists(_.id.value.startsWith("rule-success.")))
    assertEquals(
      MunitCoverage.problems(suite).map(_.show),
      List(
        s"${suite.getClass.getName}: ignored: 'ignored' is tagged Ignore",
        s"${suite.getClass.getName}: pending: 'pending' is tagged Pending",
      ),
    )
  }
}
