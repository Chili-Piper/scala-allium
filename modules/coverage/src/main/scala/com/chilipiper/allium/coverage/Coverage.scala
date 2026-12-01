package com.chilipiper.allium.coverage

import com.chilipiper.allium.model._

import java.nio.file.Path

/** Reconciles the obligations of `allium plan` with the markers of the tests.
  *
  * Every obligation ends in exactly one [[Status]]: covered (a test of its spec carries its marker), superseded (its
  * construct is in the superseded file), out of scope (the out-of-scope file), pending (a known gap, in the pending
  * file) or missing. Missing obligations, markers that name no obligation, and stale or duplicate data file entries are
  * problems.
  */
object Coverage {

  def reconcile(
      plans: List[SpecPlan],
      markers: List[Marker],
      exclusions: Exclusions = Exclusions.none,
      layout: Layout = Layout.default,
      specOrder: SpecOrder = SpecOrder.numericPrefix,
  ): Reconciliation = {
    val Exclusions(outOfScope, superseded, pending) = exclusions
    val planOf = plans.map(p => p.spec -> p).toMap
    val supersededBy: Map[ConstructRef, Supersession] =
      superseded.groupBy(_.construct).map { case (c, ss) => c -> ss.head }
    def spec(name: SpecName) = layout.spec(name)

    val planProblems: List[Problem] = plans.flatMap { p =>
      val errors = p.plan.diagnostics.filter(_.isError).map(Problem.SpecDiagnostic(_))
      val ids = p.plan.obligations.map(_.id)
      val dupes = ids.diff(ids.distinct).distinct.map(Problem.DuplicateObligation(spec(p.spec), _))
      errors ++ dupes
    }

    val markerProblems: List[Problem] = markers.flatMap { m =>
      planOf.get(m.spec) match {
        case None       => List(Problem.UnknownSpec(m, spec(m.spec)))
        case Some(plan) =>
          plan.byId.get(m.id) match {
            case None => List(Problem.UnknownObligation(m, spec(m.spec)))
            case Some(o) if supersededBy.contains(ConstructRef(m.spec, o.sourceConstruct)) =>
              List(Problem.SupersededMarker(m, ConstructRef(m.spec, o.sourceConstruct)))
            case Some(_) => Nil
          }
      }
    }
    val marked: Set[(SpecName, ObligationId)] = markers.map(m => m.spec -> m.id).toSet

    def invalid(file: Path, entry: Exclusion)(issue: EntryIssue): Problem = Problem.InvalidEntry(file, entry, issue)

    def duplicates[E <: Exclusion, K](file: Path, entries: List[E])(key: E => K): List[Problem] =
      entries
        .groupBy(key)
        .collect { case (_, es) if es.size > 1 => invalid(file, es.head)(EntryIssue.Duplicate(es.size)) }
        .toList
        .sortBy(_.show)

    val outOfScopeProblems = outOfScope.flatMap { e =>
      val problem = invalid(layout.outOfScopeFile, e) _
      e match {
        case OutOfScope.ForObligation(s, _, _) if !planOf.contains(s) => List(problem(EntryIssue.NoSpec(spec(s))))
        case OutOfScope.ForObligation(s, id, _) if !planOf(s).byId.contains(id) =>
          List(problem(EntryIssue.NoObligation(spec(s), id)))
        case OutOfScope.ForObligation(s, id, _) if marked.contains(s -> id) => List(problem(EntryIssue.Covered))
        case OutOfScope.ForCategory(Some(s), _, _) if !planOf.contains(s)   => List(problem(EntryIssue.NoSpec(spec(s))))
        case c: OutOfScope.ForCategory if !plans.exists(p => p.plan.obligations.exists(c.matches(p.spec, _))) =>
          List(problem(EntryIssue.NoMatch))
        case _ => Nil
      }
    } ++ duplicates(layout.outOfScopeFile, outOfScope)(identityOf)

    val supersededProblems =
      superseded.flatMap { s =>
        val problem = invalid(layout.supersededFile, s) _
        val c = s.construct
        val key =
          if (!planOf.contains(c.spec))
            List(problem(EntryIssue.NoSpec(spec(c.spec))))
          else if (!planOf(c.spec).constructs.contains(c.construct))
            List(problem(EntryIssue.NoConstruct(spec(c.spec), c.construct)))
          else
            Nil
        val successors = s.by.flatMap { b =>
          if (!specOrder.isLater(b.spec, c.spec))
            List(problem(EntryIssue.NotLater(b)))
          else if (!planOf.get(b.spec).exists(_.byId.contains(ObligationId(s"rule-success.${b.construct}"))))
            List(problem(EntryIssue.NotARule(b, spec(b.spec))))
          else if (supersededBy.contains(b))
            List(problem(EntryIssue.SupersededSuccessor(b)))
          else
            Nil
        }
        key ++ successors
      } ++ duplicates(layout.supersededFile, superseded)(_.construct)

    val pendingOf = pending.map(p => (p.spec, p.id) -> p).toMap

    val reports = plans.sortBy(_.spec).map { plan =>
      SpecReport(
        plan.spec,
        plan.plan.obligations.map { o =>
          val status: Status =
            if (marked.contains(plan.spec -> o.id))
              Status.Covered
            else
              supersededBy.get(ConstructRef(plan.spec, o.sourceConstruct)) match {
                case Some(s) => Status.Superseded(s.by)
                case None    =>
                  outOfScope.find(_.matches(plan.spec, o)) match {
                    case Some(e) => Status.OutOfScope(e.reason)
                    case None    =>
                      pendingOf.get(plan.spec -> o.id).fold[Status](Status.Missing)(p => Status.Pending(p.reason))
                  }
              }
          ObligationStatus(o, status)
        },
      )
    }

    val missing: List[Problem] = reports.flatMap { r =>
      r.obligations.collect { case ObligationStatus(o, Status.Missing) =>
        Problem.MissingObligation(spec(r.spec), o, layout.featuresOf(r.spec))
      }
    }
    val statusOf: Map[(SpecName, ObligationId), Status] =
      reports.flatMap(r => r.obligations.map(s => (r.spec, s.obligation.id) -> s.status)).toMap
    val pendingProblems = pending.flatMap { p =>
      val problem = invalid(layout.pendingFile, p) _
      statusOf.get(p.spec -> p.id) match {
        case _ if !planOf.contains(p.spec) => List(problem(EntryIssue.NoSpec(spec(p.spec))))
        case None                          => List(problem(EntryIssue.NoObligation(spec(p.spec), p.id)))
        case Some(Status.Pending(_))       => Nil
        case Some(Status.Covered)          => List(problem(EntryIssue.Covered))
        case Some(_)                       => List(problem(EntryIssue.Excluded))
      }
    } ++ duplicates(layout.pendingFile, pending)(p => (p.spec, p.id))

    Reconciliation(
      reports,
      planProblems ++ markerProblems ++ outOfScopeProblems ++ supersededProblems ++ pendingProblems ++ missing,
    )
  }

  /** What makes two out-of-scope entries the same, whatever their reasons. */
  private def identityOf(e: OutOfScope): (Option[SpecName], Either[ObligationId, ObligationCategory]) =
    e match {
      case OutOfScope.ForObligation(s, id, _) => (Some(s), Left(id))
      case OutOfScope.ForCategory(s, c, _)    => (s, Right(c))
    }

}
