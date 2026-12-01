package com.chilipiper.allium.model

import java.nio.file.Paths

class LayoutSuite extends munit.FunSuite {

  test("the data files follow the specs directory unless they are set") {
    val moved = Layout(specsDir = Paths.get("allium"))
    assertEquals(moved.spec(SpecName("001-a")).file, Paths.get("allium", "001-a.allium"))
    assertEquals(moved.outOfScopeFile, Paths.get("allium", "plan", "out-of-scope.json"))
    assertEquals(moved.supersededFile, Paths.get("allium", "plan", "superseded.json"))
    assertEquals(moved.pendingFile, Paths.get("allium", "plan", "pending.json"))
    val own = moved.copy(pending = Some(Paths.get("gaps.json")))
    assertEquals(own.pendingFile, Paths.get("gaps.json"))
    assertEquals(Layout.default.outOfScopeFile, Paths.get("specs", "plan", "out-of-scope.json"))
  }

  test("a feature belongs to the spec of the first directory under the features directory") {
    val layout = Layout(featuresDir = Paths.get("app", "features"))
    assertEquals(
      layout.specOfFeature(Paths.get("app", "features", "001-a", "sub", "x.feature")),
      Some(SpecName("001-a")),
    )
    assertEquals(layout.specOfFeature(Paths.get("app", "features", "001-a", "x.feature")), Some(SpecName("001-a")))
    assertEquals(layout.specOfFeature(Paths.get("app", "features", "x.feature")), None)
    assertEquals(layout.specOfFeature(Paths.get("features", "001-a", "x.feature")), None)
  }

  test("a problem without a location is its message") {
    val d = Diagnostic(None, Severity.Error, "boom", Position.In(Span(0, 1)))
    assertEquals(Problem.SpecDiagnostic(d).show, "boom")
    val at = Diagnostic(
      Some(DiagnosticCode("x.y")),
      Severity.Error,
      "boom",
      Position.At(Location(Paths.get("a", "b.allium"), 3, 1)),
    )
    assertEquals(Problem.SpecDiagnostic(at).show, "a/b.allium:3: x.y: boom")
    assertEquals(
      Problem.summary(List(Problem.SpecDiagnostic(d), Problem.SpecDiagnostic(at))),
      "boom\na/b.allium:3: x.y: boom",
    )
  }

  test("values from outside are validated") {
    assert(SpecName.parse("").isLeft)
    assert(SpecName.parse("a/b").isLeft)
    assert(SpecName.parse("a.allium").isLeft)
    assert(SpecName.parse("001-a").isRight)
    assert(ObligationId.parse("").isLeft)
    assert(Span.parse(2, 1).isLeft)
    assert(Span.parse(-1, 1).isLeft)
    assert(intercept[IllegalArgumentException](EntryIssue.Duplicate(1)).getMessage.contains("at least twice"))
    assert(intercept[IllegalArgumentException](SpecName("a/b")).getMessage.contains("no path separator"))
  }

  test("a category is the CLI's snake_case value; an unknown one is kept") {
    assertEquals(ObligationCategory("config_default"), ObligationCategory.ConfigDefault)
    assertEquals(ObligationCategory("brand_new"), ObligationCategory.Other("brand_new"))
    assertEquals(ObligationCategory.known.size, 26)
  }

}
