package com.chilipiper.allium.gherkin

import com.chilipiper.allium.model.{Marker, ObligationId, Problem, SourceLocation, SpecName}

import java.nio.file.{Files, Path, Paths}

class GherkinSuite extends munit.FunSuite {

  private def feature(text: String, path: Path = Paths.get("features", "001-x", "y.feature")): Feature =
    Feature.parse(path, text.stripMargin)

  private def tagsOf(f: Feature, scenario: String): List[String] =
    f.scenarios.find(_.name == scenario).map(_.tags).getOrElse(fail(s"no scenario '$scenario' in ${f.scenarios}"))

  test("a scenario carries the tags of all its stacked tag lines, with comments and blank lines between them") {
    val f = feature("""Feature: F
        |
        |  @wip
        |  # parked until the fix lands
        |  @slow @db # a trailing comment
        |
        |  Scenario: stacked
        |    Given something
        |""")
    assertEquals(tagsOf(f, "stacked").toSet, Set("@wip", "@slow", "@db"))
  }

  test("a scenario does not pick up the tags of the scenario above it") {
    val f = feature("""Feature: F
        |
        |  @skip
        |  Scenario: first
        |    Given something
        |
        |  Scenario: second
        |    Given something
        |""")
    assertEquals(tagsOf(f, "first"), List("@skip"))
    assertEquals(tagsOf(f, "second"), Nil)
  }

  test("a scenario inherits the tags of its Feature and Rule") {
    val f = feature("""# language: en
        |@ignore
        |Feature: F
        |
        |  Scenario: before the rule
        |    Given something
        |
        |  @pending
        |  Rule: a rule
        |
        |    Scenario: inside the rule
        |      Given something
        |""")
    assertEquals(tagsOf(f, "before the rule"), List("@ignore"))
    assertEquals(tagsOf(f, "inside the rule").toSet, Set("@ignore", "@pending"))
  }

  test("a scenario outline carries the tags of its Examples blocks; an Example is a scenario") {
    val f = feature("""Feature: F
        |
        |  Scenario Outline: outline
        |    Given <x>
        |
        |    Examples: run
        |      | x |
        |      | 1 |
        |
        |    @disabled
        |    Examples: parked
        |      | x |
        |      | 2 |
        |
        |  Example: next
        |    Given something
        |""")
    assertEquals(f.scenarios.map(_.name), List("outline", "next"))
    assertEquals(tagsOf(f, "outline"), List("@disabled"))
    assertEquals(tagsOf(f, "next"), Nil)
  }

  test("keywords and tags inside doc strings are step data, not scenarios") {
    val f = feature("""Feature: F
        |
        |  Scenario: with doc strings
        |    Given the text
        |      '''
        |      Scenario: inside a doc string
        |      @wip
        |      Rule: not a rule
        |      '''
        |    And the markdown
        |      ```json
        |      Example: inside a backtick doc string
        |      ```
        |
        |  Scenario: after
        |    Given something
        |""".replace("'''", "\"\"\""))
    assertEquals(f.scenarios.map(s => s.name -> s.line), List("with doc strings" -> 3, "after" -> 15))
    assertEquals(tagsOf(f, "after"), Nil)
  }

  test("invalid Gherkin is a problem, not a silently empty feature") {
    val f = feature("""Feature: F
        |
        |  Scenario: first
        |    Given something
        |
        |Feature: a second feature in the same file
        |""")
    f.problems match {
      case List(Problem.FeatureParseError(SourceLocation.File(path, Some(6), _), message)) =>
        assertEquals(path, Paths.get("features", "001-x", "y.feature"))
        assert(message.contains("Feature"), message)
      case other => fail(s"expected one parse error on line 6, got $other")
    }
    assertEquals(feature("").problems.map(_.show), List("features/001-x/y.feature: no Feature"))
    assertEquals(GherkinCoverage.problems(List(f)), f.problems)
  }

  test("the @obligation markers of a feature belong to the spec of its directory") {
    val f = feature("""Feature: F
        |
        |  @obligation:rule-success.R @slow
        |  Scenario: covered
        |    Given something
        |""")
    assertEquals(
      GherkinCoverage.markers(List(f)),
      List(
        Marker(
          SpecName("001-x"),
          ObligationId("rule-success.R"),
          "@obligation:",
          SourceLocation.File(Paths.get("features", "001-x", "y.feature"), Some(4)),
        ),
      ),
    )
    assertEquals(
      GherkinCoverage.markers(List(f)).map(_.show),
      List("features/001-x/y.feature:4: @obligation:rule-success.R"),
    )
    assertEquals(GherkinCoverage.markers(List(f), Paths.get("other")), Nil)
    assertEquals(GherkinCoverage.markers(List(f), prefix = "@ob:"), Nil)
  }

  test("a feature in a subdirectory belongs to the spec of the first directory under the features directory") {
    val f = feature(
      """Feature: F
        |
        |  @obligation:rule-success.R
        |  Scenario: covered
        |    Given something
        |""",
      Paths.get("features", "001-x", "sub", "y.feature"),
    )
    assertEquals(GherkinCoverage.markers(List(f)).map(_.spec), List(SpecName("001-x")))
  }

  test("a scenario behind a skip tag is a problem") {
    val f = feature("""Feature: F
        |
        |  @WIP
        |  Scenario: parked
        |    Given something
        |""")
    assertEquals(
      GherkinCoverage.skippedScenarios(List(f)).map(_.show),
      List("features/001-x/y.feature:4: 'parked' is tagged @WIP"),
    )
    assertEquals(GherkinCoverage.problems(List(f)).map(_.productPrefix), List("SkippedTest"))
    assertEquals(GherkinCoverage.skippedScenarios(List(f), skipTags = Set.empty), Nil)
  }

  test("a skipped scenario covers nothing") {
    val f = feature("""Feature: F
        |
        |  @wip @obligation:rule-success.R
        |  Scenario: parked
        |    Given something
        |""")
    assertEquals(GherkinCoverage.markers(List(f)), Nil)
  }

  test("a Scenario Outline without example rows runs nothing, covers nothing and is a problem") {
    val f = feature("""Feature: F
        |
        |  @obligation:rule-success.R
        |  Scenario Outline: no examples
        |    Given <x>
        |
        |  @obligation:rule-success.S
        |  Scenario Outline: empty examples
        |    Given <x>
        |
        |    Examples:
        |      | x |
        |
        |  @obligation:rule-success.T
        |  Scenario Outline: two rows
        |    Given <x>
        |
        |    Examples:
        |      | x |
        |      | 1 |
        |      | 2 |
        |""")
    assertEquals(
      f.scenarios.map(s => s.name -> s.runs),
      List("no examples" -> 0, "empty examples" -> 0, "two rows" -> 2),
    )
    assertEquals(GherkinCoverage.markers(List(f)).map(_.id.value), List("rule-success.T"))
    assertEquals(
      GherkinCoverage.problems(List(f)).map(_.show),
      List(
        "features/001-x/y.feature:4: 'no examples' has no example rows, so it runs nothing",
        "features/001-x/y.feature:8: 'empty examples' has no example rows, so it runs nothing",
      ),
    )
  }

  test("a feature belongs to the spec of the first directory under the features directory") {
    val dir = Paths.get("app", "features")
    assertEquals(
      GherkinCoverage.specOf(Paths.get("app", "features", "001-a", "sub", "x.feature"), dir),
      Some(SpecName("001-a")),
    )
    assertEquals(
      GherkinCoverage.specOf(Paths.get("app", "features", "001-a", "x.feature"), dir),
      Some(SpecName("001-a")),
    )
    assertEquals(GherkinCoverage.specOf(Paths.get("app", "features", "x.feature"), dir), None)
    assertEquals(GherkinCoverage.specOf(Paths.get("features", "001-a", "x.feature"), dir), None)
    assertEquals(GherkinCoverage.specOf(Paths.get("features", "001-a", "x.feature")), Some(SpecName("001-a")))
  }

  test("an unreadable feature file is a problem; the features directory is a parameter") {
    val root = Files.createTempDirectory("allium-features")
    val dir = root.resolve("app").resolve("features").resolve("001-x")
    Files.createDirectories(dir)
    Files.writeString(dir.resolve("ok.feature"), "Feature: F\n\n  Scenario: s\n    Given x\n")
    Files.createDirectory(dir.resolve("dir.feature"))
    val features = Feature.readAll(root, Paths.get("app", "features"))
    assertEquals(features.map(_.path), List(Paths.get("app", "features", "001-x", "ok.feature")))
    assertEquals(features.map(_.name), List(Some("F")))
    val missing = Feature.read(root, Paths.get("app", "features", "001-x", "gone.feature"))
    assertEquals(missing.problems.map(_.productPrefix), List("UnreadableFile"))
    assertEquals(missing.name, None)
  }

}
