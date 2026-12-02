package com.chilipiper.allium.model

/** The id of an obligation, for example `rule-failure.RefreshAccessToken.3`. Not empty. */
final case class ObligationId(value: String) {
  require(value.nonEmpty, "an obligation id is not empty")
  override def toString: String = value
}

object ObligationId {
  implicit val ordering: Ordering[ObligationId] = Ordering.by(_.value)

  def parse(value: String): Either[String, ObligationId] =
    if (value.nonEmpty) Right(ObligationId(value)) else Left("an obligation id is not empty")
}

/** The name of a spec construct: a rule, an entity, a surface, `Surface.Guarantee`, … */
final case class ConstructName(value: String) extends AnyVal {
  override def toString: String = value
}

object ConstructName {
  implicit val ordering: Ordering[ConstructName] = Ordering.by(_.value)
}

/** The `category` of an obligation, as `allium plan` prints it (`rule_failure`). The cases of `ObligationCategory` in
  * allium-tools `test_plan.rs`, the two this library adds for annotations, and `Other` for a newer CLI.
  */
sealed abstract class ObligationCategory(val value: String) extends Product with Serializable {
  override def toString: String = value
}

object ObligationCategory {
  case object EntityFields extends ObligationCategory("entity_fields")
  case object EntityOptional extends ObligationCategory("entity_optional")
  case object EntityRelationship extends ObligationCategory("entity_relationship")
  case object ValueEquality extends ObligationCategory("value_equality")
  case object EnumComparable extends ObligationCategory("enum_comparable")
  case object SumTypeVariant extends ObligationCategory("sum_type_variant")
  case object Derived extends ObligationCategory("derived")
  case object Projection extends ObligationCategory("projection")
  case object ConfigDefault extends ObligationCategory("config_default")
  case object Invariant extends ObligationCategory("invariant")
  case object RuleSuccess extends ObligationCategory("rule_success")
  case object RuleFailure extends ObligationCategory("rule_failure")
  case object RuleEntityCreation extends ObligationCategory("rule_entity_creation")
  case object TransitionEdge extends ObligationCategory("transition_edge")
  case object TransitionRejected extends ObligationCategory("transition_rejected")
  case object TransitionTerminal extends ObligationCategory("transition_terminal")
  case object WhenPresence extends ObligationCategory("when_presence")
  case object WhenSet extends ObligationCategory("when_set")
  case object WhenClear extends ObligationCategory("when_clear")
  case object Temporal extends ObligationCategory("temporal")
  case object SurfaceExposure extends ObligationCategory("surface_exposure")
  case object SurfaceProvides extends ObligationCategory("surface_provides")
  case object SurfaceActor extends ObligationCategory("surface_actor")
  case object ContractSignature extends ObligationCategory("contract_signature")

  /** Not printed by `allium plan`: derived from a surface `@guarantee` of `allium parse`. */
  case object SurfaceGuarantee extends ObligationCategory("surface_guarantee")

  /** Not printed by `allium plan`: derived from a contract `@invariant` of `allium parse`. */
  case object ContractInvariant extends ObligationCategory("contract_invariant")

  /** A category this library does not know. */
  final case class Other(name: String) extends ObligationCategory(name)

  val known: List[ObligationCategory] = List(
    EntityFields,
    EntityOptional,
    EntityRelationship,
    ValueEquality,
    EnumComparable,
    SumTypeVariant,
    Derived,
    Projection,
    ConfigDefault,
    Invariant,
    RuleSuccess,
    RuleFailure,
    RuleEntityCreation,
    TransitionEdge,
    TransitionRejected,
    TransitionTerminal,
    WhenPresence,
    WhenSet,
    WhenClear,
    Temporal,
    SurfaceExposure,
    SurfaceProvides,
    SurfaceActor,
    ContractSignature,
    SurfaceGuarantee,
    ContractInvariant,
  )

  private val byValue: Map[String, ObligationCategory] = known.map(c => c.value -> c).toMap

  /** The category of `value`, as `allium plan` prints it; `Other` for one this library does not know. */
  def apply(value: String): ObligationCategory = byValue.getOrElse(value, Other(value))
}

/** An obligation of `allium plan`: a behaviour of the spec that a test must verify.
  *
  * @param sourceConstruct
  *   the construct the obligation comes from (`source_construct`), for example a rule name
  * @param sourceSpan
  *   where the construct is (`source_span`)
  * @param expression
  *   the text the obligation tests, without comments, for example the `requires` clause of a `rule-failure` obligation;
  *   only some obligations have one, and only from CLI 3.7.0
  */
final case class Obligation(
    id: ObligationId,
    category: ObligationCategory,
    description: String,
    sourceConstruct: ConstructName,
    sourceSpan: Option[Span],
    expression: Option[String] = None,
)

/** The output of `allium plan` for one spec (upstream `TestPlan`).
  *
  * @param version
  *   the spec's language version, from its `-- allium: N` line; `None` without one (the CLI then warns)
  */
final case class TestPlan(version: Option[Int], obligations: List[Obligation], diagnostics: List[Diagnostic])
