package com.chilipiper.allium.examples

import com.chilipiper.allium.circe.AlliumJson
import com.chilipiper.allium.cli.{AlliumCli, Release}
import com.chilipiper.allium.coverage.{Reconciliation, Tag}
import com.chilipiper.allium.gate.ObligationGate
import com.chilipiper.allium.gherkin.{Feature, GherkinCoverage}
import com.chilipiper.allium.lint.AlliumLint
import com.chilipiper.allium.model.SpecName

import java.nio.file.{Files, Path, Paths}
import scala.jdk.CollectionConverters._

/** The README example on `modules/examples/fixture`, a small repository with specs, features and data files. */
class ObligationCoverageSuite extends munit.FunSuite {

  private val build: Path = Paths.get(sys.props("user.dir")).toAbsolutePath
  private val root: Path = build.resolve("modules/examples/fixture")

  private lazy val cli: AlliumCli =
    AlliumCli.download(Release.latest, build.resolve("target/allium-cli")).fold(e => fail(e.getMessage, e), identity)

  private lazy val specs: List[Path] =
    Files.list(root.resolve("specs")).iterator.asScala.filter(_.toString.endsWith(".allium")).toList.sorted

  private def gate(tagFilter: Tag => Boolean): Reconciliation = {
    val features = Feature.readAll(root.resolve("features"), root)
    val problems = features.flatMap(_.problems) ++ GherkinCoverage.skippedScenarios(features)
    ObligationGate(cli, root)
      .run(GherkinCoverage.tags(features).filter(tagFilter), problems)
      .fold(e => fail(e.getMessage, e), identity)
  }

  test("every obligation of the fixture is covered, superseded or out of scope") {
    // As in the README.
    val features = Feature.readAll(root.resolve("features"), root)
    val result = AlliumCli
      .download(Release.latest, build.resolve("target/allium-cli"))
      .flatMap(
        ObligationGate(_, root).run(
          GherkinCoverage.tags(features),
          features.flatMap(_.problems) ++ GherkinCoverage.skippedScenarios(features),
        ),
      )
      .fold(e => fail(e.getMessage, e), identity)
    assert(result.isClean, result.summary)
    assertEquals(
      result.reports.map(_.line),
      List(
        "001-orders: 6 obligations, 2 covered, 4 uncovered (out of scope: 2, superseded: 2, missing: 0)",
        "002-orders-v2: 6 obligations, 6 covered, 0 uncovered (out of scope: 0, superseded: 0, missing: 0)",
      ),
    )
  }

  test("a removed tag makes its obligation missing") {
    val problems = gate(_.id.value != "rule-failure.PlaceOrderChecked.2").problems
    assertEquals(problems.size, 1, problems)
    assert(problems.head.startsWith("specs/002-orders-v2.allium: rule-failure.PlaceOrderChecked.2 — "), problems)
    assert(
      problems.head.endsWith("no test in features/002-orders-v2/ carries @obligation:rule-failure.PlaceOrderChecked.2"),
    )
  }

  test("a surface guarantee without a tag is missing") {
    val problems = gate(_.id.value != "surface-guarantee.Checkout.OneOrderPerPlacement").problems
    assertEquals(problems.size, 1, problems)
    assert(
      problems.head.startsWith("specs/002-orders-v2.allium: surface-guarantee.Checkout.OneOrderPerPlacement — "),
      problems,
    )
  }

  test("the fixture passes the lint checks") {
    val rels = specs.map(p => SpecName(p.getFileName.toString.stripSuffix(".allium")) -> root.relativize(p).toString)
    val asts = rels.map { case (n, rel) =>
      n -> cli.parse(root, rel).flatMap(AlliumJson.single).fold(e => fail(e.getMessage, e), identity)
    }.toMap
    val reports = cli.check(root, "specs/").flatMap(AlliumJson.check).fold(e => fail(e.getMessage, e), identity)
    assertEquals(AlliumLint.failing(reports), Nil)
    assertEquals(asts.toList.flatMap { case (n, ast) => AlliumLint.undeclaredConfigReferences(n, ast, asts.get) }, Nil)
  }

}
