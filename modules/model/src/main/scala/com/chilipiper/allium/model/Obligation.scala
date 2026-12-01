package com.chilipiper.allium.model

/** The id of an obligation, for example `rule-failure.RefreshAccessToken.3`. */
final case class ObligationId(value: String) extends AnyVal {

  /** The id up to its first dot: `rule-failure` for `rule-failure.RefreshAccessToken.3`. */
  def kind: ObligationKind = ObligationKind(value.takeWhile(_ != '.'))

  override def toString: String = value
}

object ObligationId {
  implicit val ordering: Ordering[ObligationId] = Ordering.by(_.value)
}

/** The kind of an obligation, the first part of its id: `rule-failure`, `entity-fields`, `surface-guarantee`, … */
final case class ObligationKind(value: String) extends AnyVal {
  override def toString: String = value
}

/** The name of a spec construct: a rule, an entity, a surface, `Surface.Guarantee`, … */
final case class ConstructName(value: String) extends AnyVal {
  override def toString: String = value
}

object ConstructName {
  implicit val ordering: Ordering[ConstructName] = Ordering.by(_.value)
}

/** An obligation of `allium plan`: a behaviour of the spec that a test must verify.
  *
  * @param category
  *   as printed by the CLI, for example `rule_failure`
  * @param construct
  *   the spec construct the obligation comes from (`source_construct`), for example a rule name
  * @param expression
  *   the text the obligation tests, without comments, for example the `requires` clause of a `rule-failure` obligation;
  *   only some obligations have one, and only from CLI 3.7.0
  */
final case class Obligation(
    id: ObligationId,
    category: String,
    construct: ConstructName,
    description: String,
    span: Option[Span],
    expression: Option[String] = None,
) {
  def kind: ObligationKind = id.kind
}

/** The output of `allium plan` for one spec. */
final case class Plan(obligations: List[Obligation], diagnostics: List[Diagnostic])
