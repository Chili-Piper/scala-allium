package com.chilipiper.allium.model

import java.nio.file.Path

/** The severities of allium-tools: error, warning, info. */
sealed trait Severity extends Product with Serializable

object Severity {
  case object Error extends Severity
  case object Warning extends Severity
  case object Info extends Severity

  /** A severity this library does not know, as printed by the CLI. */
  final case class Other(value: String) extends Severity

  /** Case-insensitive: `allium check` prints `error`, `allium parse` prints `Error`. */
  def parse(value: String): Severity =
    value.toLowerCase match {
      case "error"   => Error
      case "warning" => Warning
      case "info"    => Info
      case _         => Other(value)
    }
}

/** The code of a diagnostic, for example `allium.config.undefinedReference`. */
final case class DiagnosticCode(value: String) extends AnyVal {
  override def toString: String = value
}

/** A 1-based line and column of a spec file, as `allium check` and `allium plan` print them. */
final case class Location(file: Path, line: Int, column: Int)

/** Where a diagnostic is: `allium check` and `allium plan` give a [[Location]], `allium parse` a [[Span]]. */
sealed trait Position extends Product with Serializable

object Position {
  final case class At(location: Location) extends Position
  final case class In(span: Span) extends Position
}

/** A diagnostic of the `allium` CLI. */
final case class Diagnostic(code: Option[DiagnosticCode], severity: Severity, message: String, position: Position) {
  def isError: Boolean = severity == Severity.Error

  /** `code: message`, or the message alone. */
  def show: String = code.fold(message)(c => s"$c: $message")
}

/** The `allium check` result of one spec file. */
final case class CheckReport(specFile: Path, diagnostics: List[Diagnostic])
