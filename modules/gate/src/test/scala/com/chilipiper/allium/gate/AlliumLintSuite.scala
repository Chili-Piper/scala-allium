package com.chilipiper.allium.gate

import com.chilipiper.allium.model._

import java.nio.file.Paths

class AlliumLintSuite extends munit.FunSuite {

  private val span = Span(0, 0)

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
  )

  test("a config parameter named like a clause keyword is declared") {
    assertEquals(a.configParams, Set("issuer", "timeout"))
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
          d(Severity.Warning, Some("allium.reference.unknownName")),
          d(Severity.Warning, Some("allium.rule.unreachableTrigger")),
          d(Severity.Info, Some("allium.use.unresolvedPath")),
        ),
      ),
    )
    assertEquals(AlliumLint.failing(reports).size, 4)
    assertEquals(AlliumLint.failing(reports).head.show, "specs/a.allium:1:1: m")
    assertEquals(AlliumLint.failing(reports, fatalCodes = Set.empty).size, 1)
  }

}
