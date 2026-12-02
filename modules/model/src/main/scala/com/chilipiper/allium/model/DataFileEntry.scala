package com.chilipiper.allium.model

/** A spec construct, shown as `<spec>/<Construct>`. */
final case class ConstructRef(spec: SpecName, construct: ConstructName) {
  def show: String = s"$spec/$construct"
}

object ConstructRef {
  implicit val ordering: Ordering[ConstructRef] = Ordering.by(r => (r.spec.value, r.construct.value))
}

/** An entry of a data file: out of scope, superseded or pending. */
sealed trait DataFileEntry extends Product with Serializable {
  def show: String
}

/** Obligations that are out of scope by decision: one obligation of a spec, or a category of one spec or of every spec.
  */
sealed trait OutOfScope extends DataFileEntry {
  def reason: String
  def matches(spec: SpecName, o: Obligation): Boolean
}

object OutOfScope {

  final case class ForObligation(spec: SpecName, id: ObligationId, reason: String) extends OutOfScope {
    def matches(s: SpecName, o: Obligation): Boolean = s == spec && o.id == id
    def show: String = s"$spec/$id"
  }

  /** `spec` is `None` for every spec. */
  final case class ForCategory(spec: Option[SpecName], category: ObligationCategory, reason: String)
      extends OutOfScope {
    def matches(s: SpecName, o: Obligation): Boolean = spec.forall(_ == s) && o.category == category
    def show: String = s"${spec.fold("*")(_.value)}/category:$category"
  }
}

/** `construct` is superseded by the rules `by` of later specs; there is at least one. */
final case class Supersession(construct: ConstructRef, by: ::[ConstructRef]) extends DataFileEntry {
  def show: String = construct.show
}

/** A known gap: an obligation without a test yet. The gate reports it but does not fail on it, so a stricter gate can
  * be adopted before every gap is closed. An entry that is no longer a gap is a problem, so the list only shrinks.
  */
final case class Pending(spec: SpecName, id: ObligationId, reason: String) extends DataFileEntry {
  def show: String = s"$spec/$id"
}

/** The entries of the data files: out of scope, superseded and pending (known gaps). */
final case class Exclusions(
    outOfScope: List[OutOfScope] = Nil,
    superseded: List[Supersession] = Nil,
    pending: List[Pending] = Nil,
)

object Exclusions {
  val none: Exclusions = Exclusions()
}
