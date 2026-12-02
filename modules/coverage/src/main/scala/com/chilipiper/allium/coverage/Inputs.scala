package com.chilipiper.allium.coverage

import com.chilipiper.allium.model._

/** The `allium plan` of one spec. */
final case class SpecPlan(spec: SpecName, plan: TestPlan) {
  lazy val byId: Map[ObligationId, Obligation] = plan.obligations.map(o => o.id -> o).toMap
  lazy val constructs: Set[ConstructName] = plan.obligations.map(_.sourceConstruct).toSet
}
