package com.chilipiper.allium.gate

import com.chilipiper.allium.model._

/** Which diagnostics of `allium check` fail the gate. */
object AlliumLint {

  /** Warning codes that are as fatal as errors: a `config.x` or `alias/config.x` that the config block does not
    * declare, a qualified name (`alias/name`) that the imported spec does not define, and a `use` path that does not
    * resolve.
    */
  val DefaultFatalCodes: Set[DiagnosticCode] =
    Set(
      DiagnosticCode("allium.config.undefinedReference"),
      DiagnosticCode("allium.reference.unknownName"),
      DiagnosticCode("allium.use.unresolvedPath"),
    )

  /** The diagnostics of `allium check` that fail the gate: every error, and every diagnostic with a fatal code. */
  def failing(reports: List[CheckReport], fatalCodes: Set[DiagnosticCode] = DefaultFatalCodes): List[Problem] =
    reports
      .flatMap(_.diagnostics)
      .filter(d => d.isError || d.code.exists(fatalCodes.contains))
      .map(Problem.SpecDiagnostic(_))

}
