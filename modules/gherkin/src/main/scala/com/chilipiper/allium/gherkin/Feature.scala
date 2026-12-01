package com.chilipiper.allium.gherkin

import com.chilipiper.allium.model.{Problem, SourceLocation}
import io.cucumber.gherkin.GherkinParser
import io.cucumber.messages.types.{Scenario => GherkinScenario, Tag => GherkinTag}

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path}
import scala.jdk.CollectionConverters._
import scala.jdk.OptionConverters._

/** A scenario (or example, or scenario outline) with every tag it runs with, as written (`@wip`). */
final case class Scenario(name: String, line: Int, tags: List[String])

/** A feature file, read with Cucumber's own Gherkin parser.
  *
  * @param path
  *   relative to the repository root
  * @param problems
  *   parse errors; a file Gherkin cannot parse has no name, no scenarios and at least one problem
  */
final case class Feature(path: Path, name: String, scenarios: List[Scenario], problems: List[Problem]) {
  def location(scenario: Scenario): SourceLocation.File = SourceLocation.File(path, Some(scenario.line))
}

object Feature {

  private val parser = GherkinParser.builder().includeSource(false).includePickles(false).build()

  def read(path: Path, relativeTo: Path): Feature =
    parse(relativeTo.relativize(path), Files.readString(path))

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
    val feature = envelopes.flatMap(_.getGherkinDocument.toScala).flatMap(_.getFeature.toScala).headOption
    def tags(ts: java.util.List[GherkinTag]): List[String] = ts.asScala.toList.map(_.getName)
    def scenario(sc: GherkinScenario, inherited: List[String]): Scenario =
      Scenario(
        sc.getName,
        sc.getLocation.getLine.intValue,
        (tags(sc.getTags) ++ inherited ++ sc.getExamples.asScala.toList.flatMap(e => tags(e.getTags))).distinct,
      )
    feature match {
      case None =>
        Feature(
          path,
          "",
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
        Feature(path, f.getName, scenarios, errors)
    }
  }

  /** Every `*.feature` file under `dir`, sorted by path. */
  def readAll(dir: Path, relativeTo: Path): List[Feature] =
    if (!Files.isDirectory(dir))
      Nil
    else {
      val stream = Files.walk(dir)
      try
        stream
          .iterator()
          .asScala
          .filter(p => Files.isRegularFile(p) && p.toString.endsWith(".feature"))
          .toList
          .sorted
          .map(read(_, relativeTo))
      finally stream.close()
    }

}
