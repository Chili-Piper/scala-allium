package com.chilipiper.allium.lint

import com.chilipiper.allium.circe.AlliumJson
import com.chilipiper.allium.cli.TestCli
import com.chilipiper.allium.model._
import com.chilipiper.allium.model.syntax._

import java.nio.file.Paths

class AlliumLintSuite extends munit.FunSuite {

  private def module(text: String): Module =
    TestCli.parseText(text).flatMap(AlliumJson.parse).orThrow.module

  private def spec(name: String): SpecRef = Layout.default.spec(SpecName(name))

  private val a = module("-- allium: 3\nconfig {\n    issuer: String\n    timeout: Duration = 5.minutes\n}\n")

  private def user(path: String): Module =
    module(
      s"""-- allium: 3
        |use "$path" as a
        |
        |rule R {
        |    when: X(t)
        |    requires: t = a/config.issuer
        |    requires: t = a/config.isuer
        |    requires: t = a/config.timeout
        |    ensures: Done()
        |}
        |""".stripMargin,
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
    assert(a.configParams.contains("timeout"), a.configParams)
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
