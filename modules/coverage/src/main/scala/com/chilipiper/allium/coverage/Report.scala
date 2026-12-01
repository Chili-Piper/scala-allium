package com.chilipiper.allium.coverage

import com.chilipiper.allium.model.{ConstructRef, Obligation, Problem, SpecName}

/** Each obligation ends in exactly one status. */
sealed trait Status extends Product with Serializable

object Status {
  case object Covered extends Status
  final case class OutOfScope(reason: String) extends Status
  final case class Superseded(by: List[ConstructRef]) extends Status

  /** A known gap, listed in the pending file: reported, not a problem. */
  final case class Pending(reason: String) extends Status
  case object Missing extends Status
}

final case class ObligationStatus(obligation: Obligation, status: Status)

final case class SpecReport(spec: SpecName, obligations: List[ObligationStatus]) {

  private def count(p: PartialFunction[Status, Unit]): Int = obligations.count(o => p.isDefinedAt(o.status))

  def total: Int = obligations.size
  def covered: Int = count { case Status.Covered => }
  def outOfScope: Int = count { case Status.OutOfScope(_) => }
  def superseded: Int = count { case Status.Superseded(_) => }
  def pending: Int = count { case Status.Pending(_) => }
  def missing: Int = count { case Status.Missing => }

  def line: String = SpecReport.line(spec.value, total, covered, outOfScope, superseded, missing, pending)
}

object SpecReport {

  /** `pending` is shown only when there is one, so the line of a gate without a pending file does not change. */
  private[coverage] def line(
      label: String,
      total: Int,
      covered: Int,
      outOfScope: Int,
      superseded: Int,
      missing: Int,
      pending: Int,
  ): String =
    s"$label: $total obligations, $covered covered, ${total - covered} uncovered " +
      s"(out of scope: $outOfScope, superseded: $superseded, " +
      (if (pending > 0) s"pending: $pending, " else "") +
      s"missing: $missing)"

}

/** The result of `Coverage.reconcile`. The gate passes when `problems` is empty. */
final case class Reconciliation(reports: List[SpecReport], problems: List[Problem]) {

  def isClean: Boolean = problems.isEmpty

  def totalLine: String =
    SpecReport.line(
      "total",
      reports.map(_.total).sum,
      reports.map(_.covered).sum,
      reports.map(_.outOfScope).sum,
      reports.map(_.superseded).sum,
      reports.map(_.missing).sum,
      reports.map(_.pending).sum,
    )

  /** A line per spec, then the total line. */
  def reportLines: List[String] = reports.map(_.line) :+ totalLine

  /** The problems, then the report lines: the message of a failing gate. */
  def summary: String = (problems.map(_.show) ++ reportLines).mkString("\n")

}
