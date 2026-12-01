package com.chilipiper.allium.coverage

import com.chilipiper.allium.model._

/** Reconciles the obligations of `allium plan` with the tags of the tests.
  *
  * Every obligation ends in exactly one [[Status]]: covered (a test of its spec carries its tag), superseded (its
  * construct is in the superseded file), out of scope (the out-of-scope file), pending (a known gap, in the pending
  * file) or missing. Missing obligations, tags that name no obligation, and stale data file entries are problems.
  */
object Coverage {

  def reconcile(
      plans: List[SpecPlan],
      tags: List[Tag],
      exclusions: Exclusions = Exclusions.none,
      settings: Settings = Settings.default,
  ): Reconciliation = {
    val layout = settings.layout
    val Exclusions(outOfScope, superseded, pending) = exclusions
    val planOf = plans.map(p => p.spec -> p).toMap
    val supersededBy = superseded.map(s => s.construct -> s).toMap
    def specFile(spec: SpecName) = layout.specFile(spec)

    val planProblems: List[Problem] = plans.flatMap { p =>
      val errors = p.plan.diagnostics
        .filter(_.isError)
        .map(d => Problem.SpecDiagnostic(Some(SourceLocation.File(specFile(p.spec))), d))
      val ids = p.plan.obligations.map(_.id)
      val dupes = ids.diff(ids.distinct).distinct.map(Problem.DuplicateObligation(p.spec, specFile(p.spec), _))
      errors ++ dupes
    }

    val tagProblems: List[Problem] = tags.flatMap { t =>
      planOf.get(t.spec) match {
        case None       => List(Problem.UnknownSpec(t, specFile(t.spec)))
        case Some(plan) =>
          plan.byId.get(t.id) match {
            case None => List(Problem.UnknownObligation(t, specFile(t.spec)))
            case Some(o) if supersededBy.contains(ConstructRef(t.spec, o.construct)) =>
              List(Problem.SupersededTag(t, ConstructRef(t.spec, o.construct)))
            case Some(_) => Nil
          }
      }
    }
    val tagged: Set[(SpecName, ObligationId)] = tags.map(t => t.spec -> t.id).toSet

    def invalid(file: java.nio.file.Path, entry: Exclusion)(issue: EntryIssue): Problem =
      Problem.InvalidEntry(file, entry, issue)

    val outOfScopeProblems = outOfScope.flatMap { e =>
      val problem = invalid(layout.outOfScopeFile, e) _
      (e.spec, e.selector) match {
        case (Some(spec), _) if !planOf.contains(spec) => List(problem(EntryIssue.NoSpec(specFile(spec))))
        case (Some(spec), Selector.Id(id)) if !planOf(spec).byId.contains(id) =>
          List(problem(EntryIssue.NoObligation(specFile(spec), id)))
        case (Some(spec), Selector.Id(id)) if tagged.contains(spec -> id) => List(problem(EntryIssue.Covered))
        case _                                                            => Nil
      }
    }

    val supersededProblems =
      superseded.flatMap { s =>
        val problem = invalid(layout.supersededFile, s) _
        val c = s.construct
        val key =
          if (!planOf.contains(c.spec))
            List(problem(EntryIssue.NoSpec(specFile(c.spec))))
          else if (!planOf(c.spec).constructs.contains(c.construct))
            List(problem(EntryIssue.NoConstruct(specFile(c.spec), c.construct)))
          else
            Nil
        val successors = s.by.flatMap { b =>
          if (!settings.specOrder.isLater(b.spec, c.spec))
            List(problem(EntryIssue.NotLater(b)))
          else if (!planOf.get(b.spec).exists(_.byId.contains(ObligationId(s"rule-success.${b.construct}"))))
            List(problem(EntryIssue.NotARule(b, specFile(b.spec))))
          else if (supersededBy.contains(b))
            List(problem(EntryIssue.SupersededSuccessor(b)))
          else
            Nil
        }
        key ++ successors
      }

    val pendingOf = pending.map(p => (p.spec, p.obligation) -> p).toMap

    val reports = plans.sortBy(_.spec).map { plan =>
      SpecReport(
        plan.spec,
        plan.plan.obligations.map { o =>
          val status: Status =
            if (tagged.contains(plan.spec -> o.id))
              Status.Covered
            else
              supersededBy.get(ConstructRef(plan.spec, o.construct)) match {
                case Some(s) => Status.Superseded(s.by)
                case None    =>
                  outOfScope.find(e => e.spec.forall(_ == plan.spec) && e.selector.matches(o)) match {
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
        Problem.MissingObligation(r.spec, specFile(r.spec), o, layout.featuresOf(r.spec))
      }
    }
    val statusOf: Map[(SpecName, ObligationId), Status] =
      reports.flatMap(r => r.obligations.map(s => (r.spec, s.obligation.id) -> s.status)).toMap
    val pendingProblems = pending.flatMap { p =>
      val problem = invalid(layout.pendingFile, p) _
      statusOf.get(p.spec -> p.obligation) match {
        case _ if !planOf.contains(p.spec) => List(problem(EntryIssue.NoSpec(specFile(p.spec))))
        case None                          => List(problem(EntryIssue.NoObligation(specFile(p.spec), p.obligation)))
        case Some(Status.Pending(_))       => Nil
        case Some(Status.Covered)          => List(problem(EntryIssue.Covered))
        case Some(_)                       => List(problem(EntryIssue.Excluded))
      }
    }
    val duplicatePending =
      pending
        .groupBy(p => p.spec -> p.obligation)
        .collect {
          case (_, ps) if ps.size > 1 => invalid(layout.pendingFile, ps.head)(EntryIssue.Duplicate(ps.size))
        }
        .toList
        .sortBy(_.show)

    Reconciliation(
      reports,
      planProblems ++ tagProblems ++ outOfScopeProblems ++ supersededProblems ++ pendingProblems ++ duplicatePending ++
        missing,
    )
  }

}
