package com.chilipiper.allium.gherkin

import com.chilipiper.allium.model.{Layout, Problem, SourceLocation}
import io.cucumber.gherkin.{GherkinDialects, GherkinParser}
import io.cucumber.messages.types.{Scenario => GherkinScenario, Tag => GherkinTag}

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path}
import scala.jdk.CollectionConverters._
import scala.jdk.OptionConverters._
import scala.util.control.NonFatal

/** A scenario (or scenario outline) with every tag it runs with, as written (`@wip`).
  *
  * @param line
  *   1-based
  * @param runs
  *   how many times it runs: 1 for a scenario, the number of example rows for an outline (0 without examples)
  */
final case class Scenario(name: String, line: Int, tags: List[String], runs: Int) {
  require(line >= 1, s"a line is 1-based: $line")
  require(runs >= 0, s"a scenario runs at least 0 times: $runs")
}

/** A feature file, read with Cucumber's own Gherkin parser.
  *
  * @param path
  *   relative to the repository root
  * @param name
  *   `None` when the file has no `Feature:` (it cannot be parsed or read)
  * @param problems
  *   parse and read errors; a file without a feature has no scenarios and at least one problem
  */
final case class Feature(path: Path, name: Option[String], scenarios: List[Scenario], problems: List[Problem]) {
  def location(scenario: Scenario): SourceLocation.File = SourceLocation.File(path, Some(scenario.line))
}

object Feature {

  private val parser = GherkinParser.builder().includeSource(false).includePickles(true).build()

  /** `file`, relative to `root`. A file that cannot be read is a feature with a problem. */
  def read(root: Path, file: Path): Feature = {
    val relative = if (file.isAbsolute) root.relativize(file) else file
    try parse(relative, Files.readString(root.resolve(relative)))
    catch {
      case NonFatal(e) => Feature(relative, None, Nil, List(Problem.UnreadableFile(relative, e.toString)))
    }
  }

  /** Every scenario carries the tags it runs with: its own, those of the `Feature:` and the enclosing `Rule:`
    * (inherited), and those of its `Examples:` blocks.
    */
  def parse(path: Path, text: String): Feature = {
    val uri = SourceLocation.show(path)
    val envelopes = parser.parse(uri, text.getBytes(UTF_8)).iterator().asScala.toList
    val errors: List[Problem] = envelopes.flatMap(_.getParseError.toScala).map { e =>
      val line = e.getSource.getLocation.toScala.map(_.getLine.intValue)
      Problem.FeatureParseError(SourceLocation.File(path, line), e.getMessage)
    }
    val runs: Map[String, Int] =
      envelopes
        .flatMap(_.getPickle.toScala)
        .flatMap(_.getAstNodeIds.asScala.headOption)
        .groupBy(identity)
        .map { case (id, ps) => id -> ps.size }
    val feature = envelopes.flatMap(_.getGherkinDocument.toScala).flatMap(_.getFeature.toScala).headOption
    def tags(ts: java.util.List[GherkinTag]): List[String] = ts.asScala.toList.map(_.getName)
    val outlineKeywords: Set[String] =
      feature
        .flatMap(f => GherkinDialects.getDialect(f.getLanguage).toScala)
        .fold(Set.empty[String])(_.getScenarioOutlineKeywords.asScala.map(_.trim).toSet)
    def scenario(sc: GherkinScenario, inherited: List[String]): Scenario = {
      // Gherkin compiles an outline without `Examples:` to one scenario with its `<placeholders>` unfilled.
      val outlineWithoutExamples = sc.getExamples.isEmpty && outlineKeywords.contains(sc.getKeyword.trim)
      Scenario(
        sc.getName,
        sc.getLocation.getLine.intValue,
        (tags(sc.getTags) ++ inherited ++ sc.getExamples.asScala.toList.flatMap(e => tags(e.getTags))).distinct,
        if (outlineWithoutExamples) 0 else runs.getOrElse(sc.getId, 0),
      )
    }
    feature match {
      case None =>
        Feature(
          path,
          None,
          Nil,
          if (errors.isEmpty) List(Problem.FeatureParseError(SourceLocation.File(path), "no Feature")) else errors,
        )
      case Some(f) =>
        val featureTags = tags(f.getTags)
        val scenarios = f.getChildren.asScala.toList.flatMap { child =>
          child.getScenario.toScala.map(scenario(_, featureTags)).toList ++
            child.getRule.toScala.toList.flatMap { rule =>
              rule.getChildren.asScala.toList
                .flatMap(_.getScenario.toScala)
                .map(scenario(_, featureTags ++ tags(rule.getTags)))
            }
        }
        Feature(path, Some(f.getName), scenarios, errors)
    }
  }

  /** Every `*.feature` file under `layout.featuresDir` of the repository at `root`, sorted by path. */
  def readAll(root: Path, layout: Layout = Layout.default): List[Feature] = {
    val dir = root.resolve(layout.featuresDir)
    if (!Files.isDirectory(dir))
      Nil
    else
      try {
        val stream = Files.walk(dir)
        try
          stream
            .iterator()
            .asScala
            .filter(p => Files.isRegularFile(p) && p.toString.endsWith(".feature"))
            .toList
            .sorted
            .map(read(root, _))
        finally stream.close()
      } catch {
        case NonFatal(e) =>
          List(Feature(layout.featuresDir, None, Nil, List(Problem.UnreadableFile(layout.featuresDir, e.toString))))
      }
  }

}
