package com.chilipiper.allium.gherkin

import com.chilipiper.allium.model.{Marker, ObligationId, Problem, SpecName}

import java.nio.file.{Path, Paths}

object GherkinCoverage {

  /** `@obligation:`: a Gherkin tag starts with `@`. */
  val DefaultPrefix: String = "@" + Marker.DefaultPrefix

  /** Where the features are, relative to the repository root: the `.feature` files of `<spec>` in
    * `<featuresDir>/<spec>/`.
    */
  val DefaultFeaturesDir: Path = Paths.get("features")

  /** The spec a feature file tests: the first directory under `featuresDir` (`features/001-a/sub/x.feature` → `001-a`).
    * `None` for a file outside `featuresDir` or directly in it.
    */
  def specOf(file: Path, featuresDir: Path = DefaultFeaturesDir): Option[SpecName] =
    if (!file.normalize.startsWith(featuresDir.normalize)) None
    else {
      val rest = featuresDir.normalize.relativize(file.normalize)
      if (rest.getNameCount < 2) None else SpecName.parse(rest.getName(0).toString).toOption
    }

  /** The `@obligation:<id>` markers of every scenario that runs, for `Coverage.reconcile`. A scenario belongs to the
    * spec of the first directory under `featuresDir` ([[specOf]]). A scenario that does not run (a skip tag, an outline
    * without example rows) covers nothing: see [[problems]].
    */
  def markers(
      features: List[Feature],
      featuresDir: Path = DefaultFeaturesDir,
      prefix: String = DefaultPrefix,
      skipTags: Set[String] = DefaultSkipTags,
  ): List[Marker] = {
    val skip = skipTags.map(_.toLowerCase)
    for {
      f <- features
      spec <- specOf(f.path, featuresDir).toList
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
