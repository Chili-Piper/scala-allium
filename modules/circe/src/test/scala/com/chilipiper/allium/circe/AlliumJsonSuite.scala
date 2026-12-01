package com.chilipiper.allium.circe

import com.chilipiper.allium.cli.{AlliumCli, ParseOutput, PlanOutput, TestCli}
import com.chilipiper.allium.model._
import com.chilipiper.allium.model.syntax._

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Paths}

/** The decoders on the real output of the pinned CLI. */
class AlliumJsonSuite extends munit.FunSuite {

  private val spec =
    """-- allium: 3
      |
      |config {
      |    limit: Integer = 3
      |}
      |
      |contract Store {
      |    @invariant UniqueHash
      |        -- every hash is unique
      |    @invariant OldHash
      |        -- @superseded by spec 002
      |}
      |
      |invariant TopLevel {
      |    true
      |}
      |
      |surface S {
      |    facing x: Thing
      |    @guarantee G
      |        -- g
      |}
      |
      |entity Thing {
      |    name: String
      |}
      |
      |rule Later {
      |    -- @superseded by spec 002
      |    when: X(t)
      |    requires: t.name != "x"
      |    ensures: Done()
      |}
      |
      |rule Kept {
      |    when: Y()
      |    if true:
      |        -- @superseded only a branch
      |        ensures: Done()
      |}
      |""".stripMargin

  private def parsed(text: String): ParseResult =
    TestCli.parseText(text).flatMap(AlliumJson.parse).orThrow

  private def nameOf(d: Declaration): Option[String] =
    d match {
      case b: Declaration.Block     => b.name.map(_.value)
      case i: Declaration.Invariant => Some(i.name.value)
      case _                        => None
    }

  test("`allium parse` decodes to declarations with kinds, names, spans and annotations") {
    val p = parsed(spec)
    assertEquals(p.diagnostics.filter(_.isError), Nil)
    assertEquals(p.module.version, Some(3))
    assertEquals(
      p.module.declarations.map {
        case b: Declaration.Block => b.kind.toString -> nameOf(b)
        case d                    => d.productPrefix -> nameOf(d)
      },
      List(
        "Config" -> None,
        "Contract" -> Some("Store"),
        "Invariant" -> Some("TopLevel"),
        "Surface" -> Some("S"),
        "Entity" -> Some("Thing"),
        "Rule" -> Some("Later"),
        "Rule" -> Some("Kept"),
      ),
    )
    val store = p.module.declarations.collectFirst {
      case b: Declaration.Block if b.kind == BlockKind.Contract => b
    }.get
    assertEquals(
      store.annotations.map(a => (a.kind, a.name.map(_.value), a.body)),
      List(
        (AnnotationKind.Invariant, Some("UniqueHash"), List("every hash is unique")),
        (AnnotationKind.Invariant, Some("OldHash"), List("@superseded by spec 002")),
      ),
    )
    assertEquals(p.module.configParams, Set("limit"))
    val later = p.module.declarations.collectFirst { case b: Declaration.Block if nameOf(b).contains("Later") => b }.get
    val bytes = spec.getBytes(UTF_8)
    assert(new String(bytes.slice(later.span.start, later.span.end), UTF_8).startsWith("rule Later {"))
  }

  test("`allium parse` reads uses, config parameters named like keywords, and alias/config references") {
    val p = parsed(
      """-- allium: 3
        |use "./a.allium" as a
        |
        |config {
        |    timeout: Duration = 5.minutes
        |    limit: Integer = 3
        |}
        |
        |default Integer answer = 42
        |
        |open question "why?"
        |
        |rule R {
        |    when: X(t)
        |    requires: t = a/config.issuer
        |    ensures: Done()
        |}
        |""".stripMargin,
    )
    assertEquals(p.diagnostics.filter(_.isError), Nil, p.diagnostics)
    assertEquals(p.module.uses.map(u => (u.path, u.alias)), List(("./a.allium", Some("a"))))
    assertEquals(p.module.configParams, Set("timeout", "limit"))
    assertEquals(p.module.configReferences.map(r => (r.alias, r.param)), List(("a", "issuer")))
    assert(p.module.declarations.exists(_.isInstanceOf[Declaration.Default]), p.module.declarations)
    assert(p.module.declarations.exists(_.isInstanceOf[Declaration.OpenQuestion]), p.module.declarations)
  }

  test("`allium parse` of a broken spec decodes with its error diagnostic at a span") {
    val p = parsed("-- allium: 3\nrule A {\n    when: X()\n")
    assert(p.diagnostics.exists(d => d.isError && d.message.contains("expected '}'")), p.diagnostics)
    assert(p.diagnostics.forall(_.position.isInstanceOf[Position.In]))
  }

  test("`allium plan` decodes to obligations with their categories and spans") {
    val dir = Files.createTempDirectory("allium")
    Files.writeString(dir.resolve("x.allium"), spec)
    val plan = TestCli.cli.plan(dir, Paths.get("x.allium")).flatMap(AlliumJson.plan).orThrow
    assertEquals(plan.version, Some(3))
    val later = plan.obligations.filter(_.sourceConstruct == ConstructName("Later"))
    assert(later.exists(_.id == ObligationId("rule-success.Later")), later)
    assert(later.exists(_.category == ObligationCategory.RuleFailure), later)
    assert(plan.obligations.forall(o => !o.category.isInstanceOf[ObligationCategory.Other]), plan.obligations)
    assert(later.forall(_.sourceSpan.isDefined))
    assertEquals(
      later.find(_.id == ObligationId("rule-failure.Later.1")).flatMap(_.expression),
      Some("t.name != \"x\""),
    )
    assertEquals(plan.obligations.map(_.id).distinct.size, plan.obligations.size)
  }

  test("`allium check` prints one report per spec file") {
    val dir = Files.createTempDirectory("allium")
    Files.createDirectory(dir.resolve("specs"))
    Files.writeString(dir.resolve("specs/a.allium"), spec)
    Files.writeString(dir.resolve("specs/b.allium"), "rule B {\n")
    val reports = TestCli.cli
      .check(dir, List(Paths.get("specs", "a.allium"), Paths.get("specs", "b.allium")))
      .flatMap(AlliumJson.check)
      .orThrow
    assertEquals(reports.map(_.specFile).toSet, Set(Paths.get("specs", "a.allium"), Paths.get("specs", "b.allium")))
    val b = reports.find(_.specFile == Paths.get("specs", "b.allium")).get
    assert(
      b.diagnostics.exists(d =>
        d.isError && (d.position match {
          case Position.At(l) => l.line == 2 && l.file == Paths.get("specs", "b.allium")
          case Position.In(_) => false
        }),
      ),
      b,
    )
  }

  private def planOf(stdout: String): PlanOutput = PlanOutput(
    AlliumCli.Result(List("plan", "x.allium"), 1, stdout, "boom"),
  )

  test("a plan without obligations or with a malformed obligation is an error") {
    assert(AlliumJson.plan(planOf("""{"diagnostics": []}""")).isLeft)
    assert(AlliumJson.plan(planOf("""{"obligations": [{"id": "x"}]}""")).isLeft)
    assert(AlliumJson.plan(planOf("{} {}")).isLeft)
    assertEquals(
      AlliumJson.plan(
        planOf("""{"obligations": [{"id": "a.B", "category": "c", "source_construct": "B", "description": "d"}]}"""),
      ),
      Right(
        TestPlan(
          None,
          List(Obligation(ObligationId("a.B"), ObligationCategory.Other("c"), "d", ConstructName("B"), None)),
          Nil,
        ),
      ),
    )
  }

  test("an error keeps the run, and the parsing or decoding failure as its cause") {
    AlliumJson.plan(planOf("{")) match {
      case Left(e: AlliumJsonError.BadCliOutput) =>
        assertEquals(e.result.exitCode, 1)
        assert(e.getMessage.startsWith("allium plan x.allium (exit 1): "), e.getMessage)
        assert(e.getMessage.endsWith("\nboom"), e.getMessage)
        assert(e.getCause.isInstanceOf[org.typelevel.jawn.ParseException])
      case other => fail(s"expected a bad CLI output, got $other")
    }
    assert(
      AlliumJson.plan(planOf("""{"diagnostics": []}""")).left.exists(_.getCause.isInstanceOf[io.circe.DecodingFailure]),
    )
    assert(AlliumJson.plan(planOf("{} {}")).left.exists(_.getMessage.contains("expected one JSON value, got 2")))
  }

  test("the output of another command does not decode as a parse") {
    val plan = TestCli.parseText("-- allium: 3\nrule A {\n    when: X()\n    ensures: Done()\n}\n").orThrow
    val dir = Files.createTempDirectory("allium-wrong")
    Files.writeString(dir.resolve("x.allium"), "-- allium: 3\nrule A {\n    when: X()\n    ensures: Done()\n}\n")
    val planOutput = TestCli.cli.plan(dir, Paths.get("x.allium")).orThrow
    assert(AlliumJson.parse(plan).isRight)
    assert(AlliumJson.parse(ParseOutput(planOutput.result)).isLeft)
  }

}
