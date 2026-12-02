package com.chilipiper.allium.gate

import com.chilipiper.allium.model._

import java.nio.file.Paths

class AlliumLintSuite extends munit.FunSuite {

  private val span = Span(0, 0)

  private def spec(name: String): SpecRef = Layout.default.spec(SpecName(name))

  /** `config { issuer: String; timeout: Duration = 5.minutes }`: `allium parse` makes `timeout` a clause. */
  private val a = Module(
    Some(3),
    List(
      Declaration.Block(
        BlockKind.Config,
        None,
        List(BlockItem.Assignment("issuer", span), BlockItem.Clause("timeout", span)),
        span,
      ),
    ),
    Nil,
  )

  /** `use "<path>" as a`, and a rule that reads `a/config.issuer`, `a/config.isuer` and `a/config.timeout`. */
  private def user(path: String): Module =
    Module(
      Some(3),
      List(
        Declaration.Use(path, Some("a"), span),
        Declaration.Block(BlockKind.Rule, Some(ConstructName("R")), Nil, span),
      ),
      List("issuer", "isuer", "timeout").map(ConfigReference("a", _, span)),
    )

  test("an `alias/config.param` must name a parameter of the aliased spec's config block") {
    val problems = AlliumLint.undeclaredConfigReferences(List(spec("a") -> a, spec("b") -> user("./a.allium")))
    assertEquals(
      problems.map(_.show),
      List("specs/b.allium: a/config.isuer is not declared in the config block of specs/a.allium"),
    )
    problems match {
      case List(p: Problem.UndeclaredConfigReference) =>
        assertEquals((p.reference.alias, p.reference.param, p.target.name), ("a", "isuer", SpecName("a")))
      case other => fail(s"expected one undeclared reference, got $other")
    }
  }

  test("a config parameter named like a clause keyword is declared") {
    assertEquals(a.configParams, Set("issuer", "timeout"))
  }

  test("a use path resolves against the spec's directory, not by file name") {
    assertEquals(AlliumLint.undeclaredConfigReferences(List(spec("a") -> a, spec("b") -> user("./sub/a.allium"))), Nil)
    assertEquals(AlliumLint.undeclaredConfigReferences(List(spec("b") -> user("./a.allium"))), Nil)
  }

  test("errors and fatal warning codes fail; other warnings do not") {
    def d(severity: Severity, code: Option[String]) =
      Diagnostic(
        code.map(DiagnosticCode(_)),
        severity,
        "m",
        Position.At(SourceLocation.File(Paths.get("specs", "a.allium"), Some(1), Some(1))),
      )
    val reports = List(
      CheckReport(
        Paths.get("specs", "a.allium"),
        List(
          d(Severity.Error, None),
          d(Severity.Warning, Some("allium.config.undefinedReference")),
          d(Severity.Warning, Some("allium.rule.unreachableTrigger")),
          d(Severity.Info, Some("allium.use.unresolvedPath")),
        ),
      ),
    )
    assertEquals(AlliumLint.failing(reports).size, 3)
    assertEquals(AlliumLint.failing(reports).head.show, "specs/a.allium:1:1: m")
    assertEquals(AlliumLint.failing(reports, fatalCodes = Set.empty).size, 1)
  }

}
