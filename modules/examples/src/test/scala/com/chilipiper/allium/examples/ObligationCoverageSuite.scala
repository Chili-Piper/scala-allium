package com.chilipiper.allium.examples

import com.chilipiper.allium.cli.{AlliumCli, Release}
import com.chilipiper.allium.coverage.Reconciliation
import com.chilipiper.allium.gate.ObligationGate
import com.chilipiper.allium.gherkin.{Feature, GherkinCoverage}
import com.chilipiper.allium.model.syntax._
import com.chilipiper.allium.model.{Marker, Problem}

import java.nio.file.{Path, Paths}

/** The README example on `modules/examples/fixture`, a small repository with specs, features and data files. */
class ObligationCoverageSuite extends munit.FunSuite {

  private val build: Path = Paths.get(sys.props("user.dir")).toAbsolutePath

  // As in the README, but from a directory inside the fixture, with the CLI cached in the build's target.
  private lazy val gate = {
    val root = ObligationGate.findRoot(build.resolve("modules/examples/fixture/features/001-orders")).orThrow
    ObligationGate(AlliumCli.download(Release.latest, build.resolve("target/allium-cli")).orThrow, root)
  }

  private def features: List[Feature] = Feature.readAll(gate.root, gate.layout)

  private def result(markerFilter: Marker => Boolean = _ => true): Reconciliation =
    gate
      .run(GherkinCoverage.markers(features, gate.layout).filter(markerFilter), GherkinCoverage.problems(features))
      .orThrow

  test("every obligation of the fixture is covered, superseded or out of scope") {
    val r = result()
    assert(r.isClean, r.summary)
    assertEquals(
      r.reports.map(_.line),
      List(
        "001-orders: 6 obligations, 2 covered, 4 uncovered (out of scope: 2, superseded: 2, missing: 0)",
        "002-orders-v2: 6 obligations, 6 covered, 0 uncovered (out of scope: 0, superseded: 0, missing: 0)",
      ),
    )
  }

  test("the specs of the fixture pass allium check and the lint checks") {
    val problems = gate.lint.orThrow
    assert(problems.isEmpty, Problem.summary(problems))
  }

  test("a removed tag makes its obligation missing") {
    val problems = result(_.id.value != "rule-failure.PlaceOrderChecked.2").problems.map(_.show)
    assertEquals(problems.size, 1, problems)
    assert(problems.head.startsWith("specs/002-orders-v2.allium: rule-failure.PlaceOrderChecked.2 — "), problems)
    assert(
      problems.head.endsWith(
        "no test is tagged obligation:rule-failure.PlaceOrderChecked.2 " +
          "(@obligation:rule-failure.PlaceOrderChecked.2 on a scenario in features/002-orders-v2/)",
      ),
      problems,
    )
  }

  test("a surface guarantee without a tag is missing") {
    val problems = result(_.id.value != "surface-guarantee.Checkout.OneOrderPerPlacement").problems.map(_.show)
    assertEquals(problems.size, 1, problems)
    assert(
      problems.head.startsWith("specs/002-orders-v2.allium: surface-guarantee.Checkout.OneOrderPerPlacement — "),
      problems,
    )
  }

}
