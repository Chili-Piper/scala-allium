package com.chilipiper.allium.lint

import com.chilipiper.allium.model._

/** Checks that the `allium` CLI does not make (yet). */
object AlliumLint {

  /** Warning codes that are as fatal as errors: a bare `config.x` that the spec's own config block does not declare,
    * and a `use` path that does not resolve.
    */
  val DefaultFatalCodes: Set[DiagnosticCode] =
    Set(DiagnosticCode("allium.config.undefinedReference"), DiagnosticCode("allium.use.unresolvedPath"))

  /** The diagnostics of `allium check` that fail the gate: every error, and every diagnostic with a fatal code. */
  def failing(reports: List[CheckReport], fatalCodes: Set[DiagnosticCode] = DefaultFatalCodes): List[Problem] =
    reports
      .flatMap(_.diagnostics)
      .filter(d => d.isError || d.code.exists(fatalCodes.contains))
      .map(Problem.SpecDiagnostic(_))

  /** Every `alias/config.param` whose `param` the `config` block of the aliased spec does not declare. The CLI checks
    * only the alias (https://github.com/juxt/allium-tools/issues/135). A `use` path resolves against the directory of
    * the spec that has it; a target that is not one of `specs` is not checked (the CLI reports an unresolved path).
    */
  def undeclaredConfigReferences(specs: List[(SpecRef, Module)]): List[Problem] = {
    val byFile: Map[java.nio.file.Path, (SpecRef, Module)] = specs.map { case s @ (ref, _) =>
      ref.file.normalize -> s
    }.toMap
    specs.sortBy(_._1).flatMap { case (spec, module) =>
      val targets: Map[String, (SpecRef, Module)] =
        module.uses.flatMap { u =>
          val dir = Option(spec.file.getParent)
          val file = dir.fold(java.nio.file.Paths.get(u.path))(_.resolve(u.path)).normalize
          for {
            alias <- u.alias
            target <- byFile.get(file)
          } yield alias -> target
        }.toMap
      module.configReferences
        .flatMap { r =>
          targets.get(r.alias).toList.collect {
            case (target, t) if !t.configParams.contains(r.param) => Problem.UndeclaredConfigReference(spec, r, target)
          }
        }
        .distinctBy(r => (r.reference.alias, r.reference.param))
    }
  }

}
