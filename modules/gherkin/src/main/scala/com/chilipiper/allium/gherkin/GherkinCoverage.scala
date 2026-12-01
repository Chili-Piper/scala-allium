package com.chilipiper.allium.gherkin

import com.chilipiper.allium.model.{Layout, Marker, ObligationId, Problem}

object GherkinCoverage {

  /** `@obligation:`: a Gherkin tag starts with `@`. */
  val DefaultPrefix: String = "@" + Marker.DefaultPrefix

  /** The `@obligation:<id>` markers of every scenario that runs, for `Coverage.reconcile`. A scenario belongs to the
    * spec of the first directory under `layout.featuresDir` (`Layout.specOfFeature`). A scenario that does not run (a
    * skip tag, an outline without example rows) covers nothing: see [[problems]].
    */
  def markers(
      features: List[Feature],
      layout: Layout = Layout.default,
      prefix: String = DefaultPrefix,
      skipTags: Set[String] = DefaultSkipTags,
  ): List[Marker] = {
    val skip = skipTags.map(_.toLowerCase)
    for {
      f <- features
      spec <- layout.specOfFeature(f.path).toList
      sc <- f.scenarios if sc.runs > 0 && !sc.tags.exists(t => skip.contains(t.toLowerCase))
      tag <- sc.tags if tag.startsWith(prefix)
      id <- ObligationId.parse(tag.stripPrefix(prefix)).toOption.toList
    } yield Marker(spec, id, prefix, f.location(sc))
  }

  /** Tags that keep a scenario from running. A tag that names an obligation must not be hidden behind one. */
  val DefaultSkipTags: Set[String] = Set("@wip", "@ignore", "@skip", "@disabled", "@pending")

  /** A problem for every scenario tagged with one of `skipTags` (case-insensitive). */
  def skippedScenarios(features: List[Feature], skipTags: Set[String] = DefaultSkipTags): List[Problem] = {
    val skip = skipTags.map(_.toLowerCase)
    for {
      f <- features
      sc <- f.scenarios
      tag <- sc.tags if skip.contains(tag.toLowerCase)
    } yield Problem.SkippedTest(f.location(sc), sc.name, tag)
  }

  /** The problems of the features themselves: parse and read errors, skipped scenarios, and outlines without example
    * rows.
    */
  def problems(features: List[Feature], skipTags: Set[String] = DefaultSkipTags): List[Problem] =
    features.flatMap(_.problems) ++ skippedScenarios(features, skipTags) ++
      features.flatMap(f => f.scenarios.filter(_.runs == 0).map(sc => Problem.NoExamples(f.location(sc), sc.name)))

}
