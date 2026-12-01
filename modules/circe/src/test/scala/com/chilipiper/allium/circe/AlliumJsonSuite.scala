package com.chilipiper.allium.circe

import com.chilipiper.allium.model._
import com.chilipiper.allium.model.syntax._

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.Paths

/** The decoders on output recorded from the pinned CLI (see [[CliFixtures]]). */
class AlliumJsonSuite extends munit.FunSuite {

  private def parsed(fixture: CliFixtures.Fixture): ParseResult =
    AlliumJson.parse(ParseOutput(fixture.result)).orThrow

  private def nameOf(d: Declaration): Option[String] =
    d match {
      case b: Declaration.Block     => b.name.map(_.value)
      case i: Declaration.Invariant => Some(i.name.value)
      case _                        => None
    }

  test("`allium parse` decodes to declarations with kinds, names, spans and annotations") {
    val p = parsed(CliFixtures.parse)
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
    val bytes = CliFixtures.parse.spec("spec.allium").getBytes(UTF_8)
    assert(new String(bytes.slice(later.span.start, later.span.end), UTF_8).startsWith("rule Later {"))
  }

  test("`allium parse` reads uses, config parameters named like keywords, and alias/config references") {
    val p = parsed(CliFixtures.parseUses)
    assertEquals(p.diagnostics.filter(_.isError), Nil, p.diagnostics)
    assertEquals(p.module.uses.map(u => (u.path, u.alias)), List(("./a.allium", Some("a"))))
    assertEquals(p.module.configParams, Set("timeout", "limit"))
    assertEquals(p.module.configReferences.map(r => (r.alias, r.param)), List(("a", "issuer")))
    assert(p.module.declarations.exists(_.isInstanceOf[Declaration.Default]), p.module.declarations)
    assert(p.module.declarations.exists(_.isInstanceOf[Declaration.OpenQuestion]), p.module.declarations)
  }

  test("`allium parse` of a broken spec decodes with its error diagnostic at a span") {
    val p = parsed(CliFixtures.parseBroken)
    assert(p.diagnostics.exists(d => d.isError && d.message.contains("expected '}'")), p.diagnostics)
    assert(p.diagnostics.forall(_.position.isInstanceOf[Position.In]))
  }

  test("`allium plan` decodes to obligations with their categories and spans") {
    val plan = AlliumJson.plan(PlanOutput(CliFixtures.plan.result)).orThrow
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
    val reports = AlliumJson.check(CheckOutput(CliFixtures.check.result)).orThrow
    assertEquals(reports.map(_.specFile).toSet, Set(Paths.get("specs", "a.allium"), Paths.get("specs", "b.allium")))
    val b = reports.find(_.specFile == Paths.get("specs", "b.allium")).get
    assert(
      b.diagnostics.exists(d =>
        d.isError && (d.position match {
          case Position.At(l) => l.line.contains(2) && l.path == Paths.get("specs", "b.allium")
          case Position.In(_) => false
        }),
      ),
      b,
    )
  }

  private def planOf(stdout: String): PlanOutput = PlanOutput(
    CliResult(List("plan", "x.allium"), 1, stdout, "boom"),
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
    assert(AlliumJson.parse(ParseOutput(CliFixtures.parse.result)).isRight)
    assert(AlliumJson.parse(ParseOutput(CliFixtures.plan.result)).isLeft)
  }

}
