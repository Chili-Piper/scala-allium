package com.chilipiper.allium.model

import java.nio.file.Paths

class LayoutSuite extends munit.FunSuite {

  test("the data files follow the specs directory unless they are set") {
    val moved = Layout(specsDir = Paths.get("allium"))
    assertEquals(moved.specFile(SpecName("001-a")), Paths.get("allium", "001-a.allium"))
    assertEquals(moved.outOfScopeFile, Paths.get("allium", "plan", "out-of-scope.json"))
    assertEquals(moved.supersededFile, Paths.get("allium", "plan", "superseded.json"))
    assertEquals(moved.pendingFile, Paths.get("allium", "plan", "pending.json"))
    val own = moved.copy(pending = Some(Paths.get("gaps.json")))
    assertEquals(own.pendingFile, Paths.get("gaps.json"))
    assertEquals(Layout.default.outOfScopeFile, Paths.get("specs", "plan", "out-of-scope.json"))
  }

  test("a problem without a location is its message") {
    val d = Diagnostic(None, Severity.Error, "boom", None, None)
    assertEquals(Problem.SpecDiagnostic(None, d).show, "boom")
    assertEquals(
      Problem.Custom(Some(SourceLocation.File(Paths.get("a", "b.feature"), Some(3))), "bad").show,
      "a/b.feature:3: bad",
    )
  }

}
