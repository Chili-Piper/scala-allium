import org.typelevel.scalacoptions.*

ThisBuild / organization := "com.chilipiper"
ThisBuild / homepage := Some(url("https://github.com/Chili-Piper/scala-allium/"))
ThisBuild / licenses := List("Apache-2.0" -> url("http://www.apache.org/licenses/LICENSE-2.0"))
ThisBuild / developers := List(
  Developer(id = "chilipiper", name = "Chili Piper", email = "", url = url("https://chilipiper.com")),
)
ThisBuild / scmInfo := Some(
  ScmInfo(
    url("https://github.com/Chili-Piper/scala-allium"),
    "scm:git:https://github.com/Chili-Piper/scala-allium.git",
    Some("scm:git:git@github.com:Chili-Piper/scala-allium.git"),
  ),
)
ThisBuild / versionScheme := Some("early-semver")
ThisBuild / scalaVersion := "2.13.18"
ThisBuild / crossScalaVersions := List("2.13.18", "3.3.9")
ThisBuild / semanticdbEnabled := true
ThisBuild / semanticdbVersion := scalafixSemanticdb.revision

lazy val commonSettings = List(
  scalacOptions ++= {
    CrossVersion.partialVersion(scalaVersion.value) match {
      case Some((2, _)) => List("-Xsource:3", "-Wunused")
      case _            => Nil
    }
  },
  tpolecatDevModeOptions ~= { opts =>
    opts.filterNot(Set(ScalacOptions.warnError))
  },
  libraryDependencies += Dependencies.munit,
)

/** Allium data types: obligations, test plans, parse results, diagnostics, markers, problems. No dependencies. */
lazy val model = (project in file("modules/model"))
  .settings(commonSettings)
  .settings(
    name := "allium-model",
    description := "Allium data types: obligations, test plans, parse results, diagnostics, markers, problems. No dependencies.",
  )

/** Circe decoders for the JSON that the `allium` CLI prints (`check`, `plan`, `parse`) and for the data files. Tests
  * use recorded CLI output; allium-gate checks it against the pinned CLI.
  */
lazy val circe = (project in file("modules/circe"))
  .dependsOn(model)
  .settings(commonSettings)
  .settings(
    name := "allium-circe",
    description := "Circe decoders for the JSON of the allium CLI (check, plan, parse) and for the data files of the coverage gate.",
    libraryDependencies ++= List(Dependencies.circeCore, Dependencies.circeJawn),
  )

/** Downloads, verifies and runs the `allium` CLI. Depends only on `model` (the run and output types, `orThrow`). */
lazy val cli = (project in file("modules/cli"))
  .dependsOn(model)
  .settings(commonSettings)
  .settings(
    name := "allium-cli",
    description := "Downloads a pinned, checksum-verified allium CLI release and runs it.",
  )

/** Reconciles `allium plan` obligations with the tests that cover them. Pure, no I/O. */
lazy val coverage = (project in file("modules/coverage"))
  .dependsOn(model)
  .settings(commonSettings)
  .settings(
    name := "allium-coverage",
    description := "Reconciles allium plan obligations with the tests that cover them. Pure, no I/O.",
  )

/** The coverage gate: plans and parses every spec, reads the data files, reconciles; `allium check` and lint. */
lazy val gate = (project in file("modules/gate"))
  .dependsOn(
    cli % "compile->compile;test->test",
    circe % "compile->compile;test->test",
    coverage,
    lint,
  )
  .settings(commonSettings)
  .settings(
    name := "allium-gate",
    description := "The Allium coverage gate: plans and parses every spec, reads the data files, reconciles; allium check and lint.",
  )

/** Reads `@obligation:<id>` markers from Gherkin feature files. */
lazy val gherkin = (project in file("modules/gherkin"))
  .dependsOn(model)
  .settings(commonSettings)
  .settings(
    name := "allium-gherkin",
    description := "Reads @obligation:<id> markers from Gherkin feature files.",
    libraryDependencies += Dependencies.gherkin,
  )

/** Reads `obligation:<id>` markers from ScalaTest suites. ScalaTest is `Provided`: the consumer's version is used. */
lazy val scalatestModule = (project in file("modules/scalatest"))
  .dependsOn(model)
  .settings(commonSettings)
  .settings(
    name := "allium-scalatest",
    description := "Reads obligation:<id> markers from ScalaTest suites.",
    libraryDependencies += Dependencies.scalatest % Provided,
  )

/** Reads `obligation:<id>` markers from munit suites. munit is `Provided`: the consumer's version is used. */
lazy val munitModule = (project in file("modules/munit"))
  .dependsOn(model)
  .settings(commonSettings)
  .settings(
    name := "allium-munit",
    description := "Reads obligation:<id> markers from munit suites.",
    // Provided only: the Test entry of commonSettings would make the POM scope `test`.
    libraryDependencies ~= (_.filterNot(_.name == "munit")),
    libraryDependencies += Dependencies.munitCompile % Provided,
  )

/** ScalaCheck helpers: stateful properties that check an Allium `invariant` after every step. */
lazy val scalacheckModule = (project in file("modules/scalacheck"))
  .dependsOn(model)
  .settings(commonSettings)
  .settings(
    name := "allium-scalacheck",
    description := "ScalaCheck helpers: stateful properties that check an Allium invariant after every step.",
    libraryDependencies += Dependencies.scalacheck % Provided,
  )

/** Checks that the `allium` CLI does not make yet, on the typed `allium parse` result and `allium check` diagnostics.
  */
lazy val lint = (project in file("modules/lint"))
  .dependsOn(model, circe % Test, cli % "test->test")
  .settings(commonSettings)
  .settings(
    name := "allium-lint",
    description := "Checks that the allium CLI does not make yet: undeclared alias/config.param references, fatal warning codes.",
  )

/** The README example, end to end on a fixture repository with the real CLI. Not published. */
lazy val examples = (project in file("modules/examples"))
  .dependsOn(circe, cli, gate, gherkin, munitModule, lint)
  .settings(commonSettings)
  .settings(
    name := "allium-examples",
    publish / skip := true,
  )

lazy val root = (project in file("."))
  .aggregate(model, circe, cli, coverage, gate, gherkin, scalatestModule, munitModule, scalacheckModule, lint, examples)
  .settings(
    name := "scala-allium",
    publish / skip := true,
  )

addCommandAlias(
  "ci",
  "; scalafmtSbtCheck; scalafmtCheckAll; +compile; +test; scalafixAll --check",
)
