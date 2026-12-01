package com.chilipiper.allium.coverage

import com.chilipiper.allium.model._

import java.nio.file.Paths

class CoverageSuite extends munit.FunSuite {

  private def ob(id: String, construct: String): Obligation =
    Obligation(
      ObligationId(id),
      ObligationCategory(id.takeWhile(_ != '.').replace('-', '_')),
      s"verify $id",
      ConstructName(construct),
      None,
    )

  private val A = SpecName("001-a")
  private val B = SpecName("002-b")

  private val a =
    SpecPlan(
      A,
      TestPlan(
        None,
        List(
          ob("rule-success.R", "R"),
          ob("rule-failure.R.1", "R"),
          ob("rule-success.Old", "Old"),
          ob("rule-failure.Old.1", "Old"),
          ob("value-equality.V", "V"),
          ob("surface-exposure.S", "S"),
        ),
        Nil,
      ),
    )

  private val b = SpecPlan(B, TestPlan(None, List(ob("rule-success.New", "New"), ob("rule-failure.New.1", "New")), Nil))

  private def ref(spec: SpecName, construct: String) = ConstructRef(spec, ConstructName(construct))

  private val oldByB = Supersession(ref(A, "Old"), ::(ref(B, "New"), Nil))

  private def tag(spec: SpecName, id: String): Marker =
    Marker(
      spec,
      ObligationId(id),
      "@obligation:",
      SourceLocation.File(Paths.get("features", spec.value, "x.feature"), Some(3)),
    )

  private def run(
      tags: List[Marker],
      outOfScope: List[OutOfScope] = Nil,
      superseded: List[Supersession] = List(oldByB),
      plans: List[SpecPlan] = List(a, b),
      pending: List[Pending] = Nil,
  ): Reconciliation = Coverage.reconcile(plans, tags, Exclusions(outOfScope, superseded, pending))

  private def shown(r: Reconciliation): List[String] = r.problems.map(_.show)

  private def kinds(r: Reconciliation): List[String] = r.problems.map(_.productPrefix).sorted

  private val allTagged =
    List(
      tag(A, "rule-success.R"),
      tag(A, "rule-failure.R.1"),
      tag(A, "value-equality.V"),
      tag(A, "surface-exposure.S"),
      tag(B, "rule-success.New"),
      tag(B, "rule-failure.New.1"),
    )

  private def statusOf(r: Reconciliation, spec: SpecName, id: String): Status =
    r.reports
      .find(_.spec == spec)
      .flatMap(_.obligations.collectFirst { case ObligationStatus(o, s) if o.id.value == id => s })
      .get

  test("every tagged obligation is covered; superseded ones need no tag") {
    val r = run(tags = allTagged)
    assertEquals(r.problems, Nil)
    assertEquals(statusOf(r, A, "rule-failure.R.1"), Status.Covered)
    assertEquals(statusOf(r, A, "rule-failure.Old.1"), Status.Superseded(::(ref(B, "New"), Nil)))
    assertEquals(
      r.reports.map(_.line),
      List(
        "001-a: 6 obligations, 4 covered, 2 uncovered (out of scope: 0, superseded: 2, missing: 0)",
        "002-b: 2 obligations, 2 covered, 0 uncovered (out of scope: 0, superseded: 0, missing: 0)",
      ),
    )
    assertEquals(
      r.totalLine,
      "total: 8 obligations, 6 covered, 2 uncovered (out of scope: 0, superseded: 2, missing: 0)",
    )
  }

  test("an untagged in-scope obligation is missing, with the expression it tests in the message") {
    val withExpression = a.copy(plan = a.plan.copy(obligations = a.plan.obligations.map {
      case o if o.id.value == "rule-failure.R.1" => o.copy(expression = Some("x != null"))
      case o                                     => o
    }))
    val r = run(tags = allTagged.filterNot(_.id.value == "rule-failure.R.1"), plans = List(withExpression, b))
    assertEquals(statusOf(r, A, "rule-failure.R.1"), Status.Missing)
    assertEquals(
      shown(r),
      List(
        "specs/001-a.allium: rule-failure.R.1 — verify rule-failure.R.1 [x != null]: " +
          "no test is tagged obligation:rule-failure.R.1 (@obligation:rule-failure.R.1 on a scenario in features/001-a/)",
      ),
    )
    r.problems match {
      case List(m: Problem.MissingObligation) =>
        assertEquals(
          (m.spec.name, m.spec.file, m.obligation.id.value, m.location),
          (
            A,
            Paths.get("specs", "001-a.allium"),
            "rule-failure.R.1",
            Some(SourceLocation.File(Paths.get("specs", "001-a.allium"))),
          ),
        )
      case other => fail(s"expected one missing obligation, got $other")
    }
  }

  test("the summary lists the problems, then a line per spec and the total line") {
    val clean = run(tags = allTagged)
    assert(clean.isClean)
    val r = run(tags = allTagged.filterNot(_.id.value == "rule-failure.R.1"))
    assert(!r.isClean)
    assertEquals(r.reportLines, r.reports.map(_.line) :+ r.totalLine)
    assertEquals(r.summary, (shown(r) ++ r.reportLines).mkString("\n"))
    assertEquals(r.summary.linesIterator.size, 1 + 2 + 1)
  }

  test("a long expression is shortened in the message") {
    val o = ob("rule-failure.R.1", "R").copy(expression = Some("x" * 200))
    val message =
      Problem.MissingObligation(Layout.default.spec(A), o, Paths.get("features", "001-a")).message
    assert(message.startsWith("rule-failure.R.1 — verify rule-failure.R.1 [" + "x" * 159 + "…]: "), message)
  }

  test("a tag of another spec does not cover the obligation") {
    val r = run(tags = allTagged.filterNot(_.id.value == "rule-failure.R.1") :+ tag(B, "rule-failure.R.1"))
    assertEquals(statusOf(r, A, "rule-failure.R.1"), Status.Missing)
    assert(shown(r).exists(p => p.startsWith("features/002-b/x.feature:3: ") && p.contains("not an obligation of")))
  }

  test("a tag naming an unknown id, a spec without a plan, or a superseded obligation is a problem") {
    val r = run(tags =
      allTagged ++ List(
        tag(A, "rule-failure.R.2"),
        tag(SpecName("009-z"), "rule-success.R"),
        tag(A, "rule-failure.Old.1"),
      ),
    )
    assertEquals(kinds(r), List("SupersededMarker", "UnknownObligation", "UnknownSpec"))
    assert(shown(r).exists(_.contains("@obligation:rule-failure.R.2 is not an obligation of specs/001-a.allium")))
    assert(shown(r).exists(_.contains("there is no spec specs/009-z.allium")))
    assert(shown(r).exists(_.contains("belongs to the superseded Old")))
  }

  test("a plan with an error diagnostic or a duplicate id is a problem") {
    val broken = SpecPlan(
      SpecName("003-c"),
      TestPlan(
        None,
        List(ob("x.R", "R"), ob("x.R", "R")),
        List(Diagnostic(None, Severity.Error, "boom", Position.At(Location(Paths.get("specs", "003-c.allium"), 4, 1)))),
      ),
    )
    val r = run(tags = allTagged, plans = List(a, b, broken))
    assert(shown(r).contains("specs/003-c.allium:4: boom"), shown(r))
    assert(shown(r).contains("specs/003-c.allium: duplicate obligation id x.R"), shown(r))
    assertEquals(kinds(r).filterNot(_ == "MissingObligation"), List("DuplicateObligation", "SpecDiagnostic"))
  }

  test("out of scope by id or by kind, for one spec or for every spec") {
    val tags = allTagged.filterNot(t => t.id.value == "value-equality.V" || t.id.value == "surface-exposure.S")
    val r = run(
      tags = tags,
      outOfScope = List(
        OutOfScope.ForObligation(A, ObligationId("value-equality.V"), "case class"),
        OutOfScope.ForCategory(None, ObligationCategory.SurfaceExposure, "not rendered"),
      ),
    )
    assertEquals(r.problems, Nil)
    assertEquals(statusOf(r, A, "value-equality.V"), Status.OutOfScope("case class"))
    assertEquals(statusOf(r, A, "surface-exposure.S"), Status.OutOfScope("not rendered"))
    assertEquals(r.reports.head.outOfScope, 2)
  }

  test("a stale or covered out-of-scope id entry is a problem") {
    val r = run(
      tags = allTagged,
      outOfScope = List(
        OutOfScope.ForObligation(A, ObligationId("value-equality.V"), "case class"),
        OutOfScope.ForObligation(A, ObligationId("value-equality.Gone"), "case class"),
        OutOfScope.ForCategory(Some(SpecName("009-z")), ObligationCategory.ValueEquality, "case class"),
      ),
    )
    assertEquals(
      r.problems.collect { case Problem.InvalidEntry(_, _, issue) => issue.productPrefix }.sorted,
      List("Covered", "NoObligation", "NoSpec"),
    )
    assert(shown(r).exists(_.contains("out-of-scope.json: 001-a/value-equality.V: covered by a test")))
    assert(
      shown(r).exists(
        _.contains(
          "out-of-scope.json: 001-a/value-equality.Gone: specs/001-a.allium has no obligation value-equality.Gone",
        ),
      ),
    )
    assert(shown(r).exists(_.contains("out-of-scope.json: 009-z/category:value_equality: there is no spec")), shown(r))
  }

  test("a superseded entry names a construct with obligations and later, live rules") {
    val unmapped = run(tags = allTagged, superseded = Nil)
    assertEquals(statusOf(unmapped, A, "rule-failure.Old.1"), Status.Missing)

    val p = run(
      tags = allTagged,
      superseded = List(
        Supersession(ref(A, "Old"), ::(ref(B, "Nope"), List(ref(A, "R")))),
        Supersession(ref(B, "New"), ::(ref(SpecName("003-c"), "Newer"), Nil)),
        Supersession(ref(A, "Gone"), ::(ref(B, "New"), Nil)),
      ),
    ).problems.map(_.show)
    assert(p.exists(_.contains("superseded.json: 001-a/Old: 002-b/Nope is not a rule of specs/002-b.allium")), p)
    assert(
      p.exists(_.contains("superseded.json: 001-a/Old: 001-a/R cannot supersede 001-a/Old: it is not in a later spec")),
      p,
    )
    assert(p.exists(_.contains("superseded.json: 001-a/Gone: 002-b/New is itself superseded")), p)
    assert(p.exists(_.contains("superseded.json: 002-b/New: 003-c/Newer is not a rule of specs/003-c.allium")), p)
    assert(p.exists(_.contains("superseded.json: 001-a/Gone: specs/001-a.allium has no obligations for Gone")), p)
  }

  test("the layout and the spec order are configurable") {
    val r = Coverage.reconcile(
      List(SpecPlan(SpecName("x"), TestPlan(None, List(ob("rule-success.R", "R")), Nil))),
      Nil,
      layout = Layout(specsDir = Paths.get("spec"), featuresDir = Paths.get("src", "test", "features")),
      specOrder = SpecOrder.any,
    )
    assertEquals(
      shown(r),
      List(
        "spec/x.allium: rule-success.R — verify rule-success.R: no test is tagged obligation:rule-success.R " +
          "(@obligation:rule-success.R on a scenario in src/test/features/x/)",
      ),
    )
    val moved = Coverage.reconcile(
      Nil,
      Nil,
      Exclusions(pending = List(pending(A, "rule-success.R"))),
      Layout(specsDir = Paths.get("allium")),
    )
    assertEquals(
      shown(moved),
      List("allium/plan/pending.json: 001-a/rule-success.R: there is no spec allium/001-a.allium"),
    )
    assert(SpecOrder.any.isLater(SpecName("a"), SpecName("b")))
    assert(!SpecOrder.numericPrefix.isLater(SpecName("a"), SpecName("001-b")))
    assert(SpecOrder.numericPrefix.isLater(SpecName("010-a"), SpecName("009-b")))
  }

  private def pending(spec: SpecName, id: String): Pending = Pending(spec, ObligationId(id), "no test yet")

  private val withoutV = allTagged.filterNot(_.id.value == "value-equality.V")

  test("a pending obligation is reported but is not a problem; the line counts it") {
    val r = run(tags = withoutV, pending = List(pending(A, "value-equality.V")))
    assertEquals(r.problems, Nil)
    assertEquals(statusOf(r, A, "value-equality.V"), Status.Pending("no test yet"))
    assertEquals(
      r.reports.head.line,
      "001-a: 6 obligations, 3 covered, 3 uncovered (out of scope: 0, superseded: 2, pending: 1, missing: 0)",
    )
    assert(r.totalLine.contains("pending: 1, missing: 0"), r.totalLine)
  }

  test("a missing obligation that is not pending still fails the gate") {
    val r = run(tags = withoutV, pending = List(pending(A, "rule-failure.R.1")))
    assert(shown(r).exists(_.contains("value-equality.V")), shown(r))
  }

  test("a pending entry that is covered, superseded, unknown, duplicated or of an unknown spec is a problem") {
    val r = run(
      tags = allTagged,
      pending = List(
        pending(A, "rule-success.R"),
        pending(A, "rule-failure.Old.1"),
        pending(A, "rule-success.Gone"),
        pending(SpecName("009-x"), "rule-success.R"),
        pending(B, "rule-success.New"),
        pending(B, "rule-success.New"),
      ),
    )
    assertEquals(
      shown(r).filter(_.startsWith("specs/plan/pending.json")),
      List(
        "specs/plan/pending.json: 001-a/rule-success.R: covered by a test: remove it from the pending list",
        "specs/plan/pending.json: 001-a/rule-failure.Old.1: out of scope or superseded: remove it from the pending list",
        "specs/plan/pending.json: 001-a/rule-success.Gone: specs/001-a.allium has no obligation rule-success.Gone: remove the stale entry",
        "specs/plan/pending.json: 009-x/rule-success.R: there is no spec specs/009-x.allium",
        "specs/plan/pending.json: 002-b/rule-success.New: covered by a test: remove it from the pending list",
        "specs/plan/pending.json: 002-b/rule-success.New: covered by a test: remove it from the pending list",
        "specs/plan/pending.json: 002-b/rule-success.New: listed 2 times",
      ),
    )
  }

  test("a category entry that matches no obligation is stale; a category matches by category, not by id") {
    val r = run(
      tags = allTagged.filterNot(_.id.value == "value-equality.V"),
      outOfScope = List(
        OutOfScope.ForCategory(None, ObligationCategory.ValueEquality, "case class"),
        OutOfScope.ForCategory(Some(A), ObligationCategory.ConfigDefault, "no config"),
        OutOfScope.ForCategory(None, ObligationCategory.Other("value-equality"), "kebab"),
      ),
    )
    assertEquals(statusOf(r, A, "value-equality.V"), Status.OutOfScope("case class"))
    assertEquals(
      shown(r),
      List(
        "specs/plan/out-of-scope.json: 001-a/category:config_default: no obligation has this category: remove the stale entry",
        "specs/plan/out-of-scope.json: */category:value-equality: no obligation has this category: remove the stale entry",
      ),
    )
  }

  test("duplicate entries are problems in every data file; the first superseded entry counts") {
    val v = OutOfScope.ForObligation(A, ObligationId("value-equality.V"), "case class")
    val r = run(
      tags = allTagged.filterNot(_.id.value == "value-equality.V"),
      outOfScope = List(v, v.copy(reason = "again")),
      superseded = List(oldByB, Supersession(ref(A, "Old"), ::(ref(SpecName("003-c"), "Gone"), Nil))),
    )
    assertEquals(statusOf(r, A, "rule-failure.Old.1"), Status.Superseded(::(ref(B, "New"), Nil)))
    assert(shown(r).contains("specs/plan/out-of-scope.json: 001-a/value-equality.V: listed 2 times"), shown(r))
    assert(shown(r).contains("specs/plan/superseded.json: 001-a/Old: listed 2 times"), shown(r))
  }

}
