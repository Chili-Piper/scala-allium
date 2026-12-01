package com.chilipiper.allium.circe

import com.chilipiper.allium.model._

class DataFileCodecsSuite extends munit.FunSuite {

  private val A = SpecName("001-a")
  private val B = SpecName("002-b")

  test("out of scope: an obligation of a spec, and a category of one or every spec") {
    val json =
      """[
        |  {"spec": "001-a", "obligation": "value-equality.V", "reason": "case class"},
        |  {"spec": "001-a", "category": "config_default", "reason": "configuration"},
        |  {"category": "surface_exposure", "reason": "no UI"}
        |]""".stripMargin
    assertEquals(
      AlliumJson.outOfScope(json),
      Right(
        List(
          OutOfScope.ForObligation(A, ObligationId("value-equality.V"), "case class"),
          OutOfScope.ForCategory(Some(A), ObligationCategory.ConfigDefault, "configuration"),
          OutOfScope.ForCategory(None, ObligationCategory.SurfaceExposure, "no UI"),
        ),
      ),
    )
  }

  test("out of scope: malformed entries are errors") {
    def error(entry: String): String =
      AlliumJson.outOfScope(s"[$entry]").swap.map(_.getMessage).getOrElse(fail("expected an error"))
    assert(error("""{"obligation": "value-equality.V", "reason": "r"}""").contains("an obligation needs a spec"))
    assert(error("""{"spec": "001-a", "reason": "r"}""").contains("exactly one of obligation, category"))
    assert(
      error("""{"spec": "001-a", "obligation": "x.Y", "category": "x", "reason": "r"}""")
        .contains("exactly one of obligation, category"),
    )
    assert(error("""{"spec": "001-a", "categroy": "x", "reason": "r"}""").contains("unknown fields categroy"))
    assert(error("""{"spec": "001-a", "category": "x"}""").contains("reason"))
    assert(error("""{"spec": "001-a", "category": "x", "reason": " "}""").contains("a reason is not empty"))
    assert(
      error("""{"category": "config-default", "reason": "r"}""")
        .contains("write the category as `allium plan` prints it, config_default"),
    )
    assert(error("""{"spec": "a/b", "category": "x", "reason": "r"}""").contains("no path separator"))
  }

  test("superseded: a construct and the rules that supersede it") {
    val json =
      """[{"spec": "001-a", "construct": "Old",
        |  "by": [{"spec": "002-b", "construct": "New"}, {"spec": "002-b", "construct": "Newer"}]}]""".stripMargin
    assertEquals(
      AlliumJson.superseded(json),
      Right(
        List(
          Supersession(
            ConstructRef(A, ConstructName("Old")),
            ::(ConstructRef(B, ConstructName("New")), List(ConstructRef(B, ConstructName("Newer")))),
          ),
        ),
      ),
    )
  }

  test("superseded: an empty `by` and unknown fields are errors") {
    def error(entry: String): String =
      AlliumJson.superseded(s"[$entry]").swap.map(_.getMessage).getOrElse(fail("expected an error"))
    assert(error("""{"spec": "001-a", "construct": "Old", "by": []}""").contains("names no superseding rule"))
    assert(
      error("""{"spec": "001-a", "construct": "Old", "by": [{"spec": "002-b", "rule": "New"}]}""")
        .contains("unknown fields rule"),
    )
  }

  test("a data file is one JSON array") {
    assert(AlliumJson.outOfScope("[] []").isLeft)
    assert(AlliumJson.superseded("{}").isLeft)
  }

  test("pending: spec, obligation and reason; an unknown field is an error") {
    assertEquals(
      AlliumJson.pending("""[{"spec": "001-a", "obligation": "surface-guarantee.S.G", "reason": "no test yet"}]"""),
      Right(List(Pending(SpecName("001-a"), ObligationId("surface-guarantee.S.G"), "no test yet"))),
    )
    assert(
      AlliumJson
        .pending("""[{"spec": "001-a", "obligation": "x", "reason": "r", "owner": "me"}]""")
        .swap
        .exists(_.getMessage.contains("unknown fields owner")),
    )
    assert(AlliumJson.pending("""[{"spec": "001-a", "reason": "r"}]""").isLeft)
  }

}
