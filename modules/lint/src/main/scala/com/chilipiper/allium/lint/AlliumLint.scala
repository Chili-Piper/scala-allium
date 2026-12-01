package com.chilipiper.allium.lint

import com.chilipiper.allium.model._
import io.circe.Json

import java.nio.file.Paths

/** Checks that the `allium` CLI does not make (yet). */
object AlliumLint {

  /** Warning codes that are as fatal as errors: a bare `config.x` that the spec's own config block does not declare,
    * and a `use` path that does not resolve.
    */
  val DefaultFatalCodes: Set[DiagnosticCode] =
    Set(DiagnosticCode("allium.config.undefinedReference"), DiagnosticCode("allium.use.unresolvedPath"))

  /** The diagnostics of `allium check` that fail the gate: every error, and every diagnostic with a fatal code. */
  def failing(reports: List[CheckReport], fatalCodes: Set[DiagnosticCode] = DefaultFatalCodes): List[Problem] =
    reports.flatMap { r =>
      r.diagnostics.filter(d => d.isError || d.code.exists(fatalCodes.contains)).map { d =>
        val file = d.location.flatMap(_.file).orElse(r.specFile).filter(_.nonEmpty)
        Problem.SpecDiagnostic(file.map(f => SourceLocation.File(Paths.get(f), d.location.flatMap(_.line))), d)
      }
    }

  /** Every `alias/config.param` in the `allium parse` AST of `spec` whose `param` the `config` block of the aliased
    * spec does not declare. The CLI checks only the alias (https://github.com/juxt/allium-tools/issues/135).
    *
    * @param astOf
    *   the `allium parse` AST of another spec, by name; a `use` target without an AST is not checked
    * @param layout
    *   where the spec files are, for messages
    */
  def undeclaredConfigReferences(
      spec: SpecName,
      ast: Json,
      astOf: SpecName => Option[Json],
      layout: Layout = Layout.default,
  ): List[Problem] = {
    def declarations(j: Json): List[Json] =
      j.hcursor.downField("module").downField("declarations").values.toList.flatten
    val aliases: Map[String, SpecName] =
      declarations(ast).flatMap { d =>
        val use = d.hcursor.downField("Use")
        for {
          alias <- use.downField("alias").get[String]("name").toOption
          path <- use.downField("path").downField("parts").downArray.get[String]("Text").toOption
        } yield alias -> SpecName(path.split('/').last.stripSuffix(".allium"))
      }.toMap
    def params(target: SpecName): Option[Set[String]] =
      astOf(target).map { t =>
        declarations(t)
          .map(_.hcursor.downField("Block"))
          .filter(_.get[String]("kind").toOption.contains("Config"))
          .flatMap(_.downField("items").values.toList.flatten)
          .flatMap(_.hcursor.downField("kind").downField("Assignment").downField("name").get[String]("name").toOption)
          .toSet
      }
    def memberAccesses(j: Json): List[Json] =
      j.fold(
        Nil,
        _ => Nil,
        _ => Nil,
        _ => Nil,
        _.toList.flatMap(memberAccesses),
        o => o("MemberAccess").toList ++ o.values.toList.flatMap(memberAccesses),
      )
    memberAccesses(ast).flatMap { m =>
      val c = m.hcursor
      val obj = c.downField("object").downField("QualifiedName")
      for {
        alias <- obj.get[String]("qualifier").toOption
        if obj.get[String]("name").toOption.contains("config")
        param <- c.downField("field").get[String]("name").toOption
        target <- aliases.get(alias)
        declared <- params(target)
        if !declared.contains(param)
      } yield Problem.UndeclaredConfigReference(
        spec,
        layout.specFile(spec),
        alias,
        param,
        target,
        layout.specFile(target),
      )
    }.distinct
  }

}
