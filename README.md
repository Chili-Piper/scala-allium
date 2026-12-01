# scala-allium

Scala tools for [Allium](https://github.com/juxt/allium-tools) specifications. The main use: a test that fails when
an obligation of `allium plan` has no test that covers it.

Cross-built for Scala 2.13 and 3.

## Modules

| Module            | Depends on          | What it does                                                                          |
|-------------------|---------------------|---------------------------------------------------------------------------------------|
| `allium-model`    | –                   | Data types: `Obligation`, `Plan`, `Diagnostic`, `Problem`, `Tag`, `Layout`, data file entries; `orThrow` |
| `allium-circe`    | model, circe        | Decodes the JSON of `allium plan/parse/check` and the data files                      |
| `allium-cli`      | model               | Downloads a pinned CLI release (SHA-256 verified) and runs it                         |
| `allium-coverage` | model               | Reconciles obligations with test tags. Pure, no I/O                                   |
| `allium-gate`     | cli, circe, coverage, lint | The gate in one call: plans every spec, reads the data files, reconciles; `allium check` and lint |
| `allium-gherkin`  | model, gherkin      | Reads `@obligation:<id>` tags from `.feature` files; bans skip tags                   |
| `allium-scalatest` | model, scalatest   | Reads `obligation:<id>` tags from ScalaTest suites (`Suite.tags`)                     |
| `allium-munit`    | model, munit        | Reads `obligation:<id>` tags from munit suites (`munitTests()`)                       |
| `allium-scalacheck` | model, scalacheck | `InvariantProperty`: checks an Allium `invariant` after every step of random operation sequences; `PropertyCheck`: runs a property anywhere (a Cucumber step, a test) and returns the verdict |
| `allium-lint`     | model, circe        | Checks the CLI does not make yet: undeclared `alias/config.param`, fatal warning codes |

The published modules: a solid arrow is a module dependency (`dependsOn`), a dotted one a third-party library. The
unpublished `examples` module is left out.

```mermaid
flowchart TD
  gate["allium-gate"] --> cli["allium-cli"]
  gate --> circe["allium-circe"]
  gate --> coverage["allium-coverage"]
  gate --> lint["allium-lint"]
  lint --> circe
  lint --> model["allium-model"]
  circe --> model
  cli --> model
  coverage --> model
  gherkin["allium-gherkin"] --> model
  scalatest["allium-scalatest"] --> model
  munit["allium-munit"] --> model
  scalacheck["allium-scalacheck"] --> model

  circe -.-> circeLib[("circe-core, circe-jawn")]
  lint -.-> circeCore[("circe-core")]
  gherkin -.-> cucumber[("io.cucumber:gherkin")]
  scalatest -.-> scalatestLib[("scalatest")]
  munit -.-> munitLib[("munit")]
  scalacheck -.-> scalacheckLib[("scalacheck")]

  classDef thirdParty fill:#f5f5f5,stroke:#999,stroke-dasharray:4 3,color:#555
  class circeLib,circeCore,cucumber,scalatestLib,munitLib,scalacheckLib thirdParty
```

```scala
libraryDependencies ++= List(
  "com.chilipiper" %% "allium-gate" % version, // brings allium-cli, -circe, -coverage, -lint and -model
  "com.chilipiper" %% "allium-gherkin" % version,
).map(_ % Test)
```

## The coverage gate

Which kind of test fits which Allium construct (BDD, property, unit, boundary, structural): [docs/testing-strategy.md](docs/testing-strategy.md).

How the gate checks a repository: the `allium` CLI reads the specs, `ObligationGate.run` reconciles the obligations with
the tags of the tests and the data files, and `ObligationGate.lint` checks the specs themselves.

```mermaid
flowchart LR
  subgraph repo["Repository"]
    specs["Spec files: specs/NNN-name.allium<br/>entity · rule · config · surface · contract · invariant"]
    data["Data files: specs/plan/<br/>out-of-scope.json · superseded.json · pending.json"]
    tests["Tests<br/>Gherkin scenario: @obligation:id<br/>munit / ScalaTest test: obligation:id"]
  end

  subgraph cli["allium CLI (juxt/allium-tools)"]
    check["allium check"]
    plan["allium plan"]
    parse["allium parse"]
  end

  specs --> check
  specs --> plan
  specs --> parse

  plan --> obligations["Obligations by kind<br/>rule-success · rule-failure · entity-fields<br/>config-default · surface-actor · invariant · …"]
  parse --> annotations["AnnotationObligations<br/>surface @guarantee → surface-guarantee.S.G<br/>contract @invariant → contract-invariant.C.I"]
  tests --> tags["Tag<br/>GherkinCoverage.tags · MunitCoverage.tags<br/>ScalaTestCoverage.tags"]
  data --> exclusions["Exclusions<br/>ObligationGate.exclusions"]
  property["InvariantProperty · PropertyCheck.run<br/>an invariant after every step"] -. "runs inside a tagged test" .-> tests

  subgraph gate["ObligationGate"]
    run["run → Coverage.reconcile"]
    lint["lint → AlliumLint"]
  end

  obligations --> run
  annotations --> run
  tags --> run
  exclusions --> run
  check --> lint
  parse --> lint

  run --> statuses["Status of each obligation<br/>Covered · OutOfScope · Superseded · Pending · Missing"]
  run --> problems["Problem<br/>MissingObligation · UnknownObligation · InvalidEntry · …"]
  lint --> problems
  statuses -. "Missing" .-> problems
```

Each obligation ends in exactly one status:

- **covered**: a test of its spec carries the tag of the obligation: `@obligation:<id>` on a Gherkin scenario,
  `obligation:<id>` on a munit or ScalaTest test;
- **superseded**: its construct is listed in `specs/plan/superseded.json`;
- **out of scope**: it is listed in `specs/plan/out-of-scope.json`;
- **pending**: it is listed in `specs/plan/pending.json` (a known gap, reported but not a problem);
- **missing**: none of the above. This is a problem.

A tag that names no obligation, and a stale entry in a data file, are problems too. Problems are values of the sealed
`Problem` (`allium-model`), one case per kind (`MissingObligation`, `UnknownObligation`, `InvalidEntry`,
`SkippedScenario`, `SpecDiagnostic`, …) with the spec, obligation, construct and `SourceLocation` (file and line, or
suite and test) it is about; a diagnostic that the CLI gives without a file has no location. Filter, group and
count them by case; `show` is the message. A missing obligation names
both tag forms, since the gate cannot know which framework will test it.

`allium plan` has no obligation for a surface `@guarantee` or a contract `@invariant`. `AnnotationObligations.add`
(called by the gate) derives them from `allium parse`: `surface-guarantee.<Surface>.<Name>` and `contract-invariant.<Contract>.<Name>`
(categories `surface_guarantee`, `contract_invariant`), the ids proposed upstream for `allium plan`. When the CLI emits
them, `add` keeps the CLI's and the tags stay the same. Which kind of test fits them:
[docs/testing-strategy.md](docs/testing-strategy.md).

### Example (munit)

A tested version of this example, with a fixture repository, is
[`ObligationCoverageSuite`](modules/examples/src/test/scala/com/chilipiper/allium/examples/ObligationCoverageSuite.scala).

```scala
import java.nio.file.Paths

import com.chilipiper.allium.cli.{AlliumCli, Release}
import com.chilipiper.allium.gate.ObligationGate
import com.chilipiper.allium.gherkin.{Feature, GherkinCoverage}
import com.chilipiper.allium.model.syntax._

class ObligationCoverageSuite extends munit.FunSuite {
  private val root = Paths.get(".").toAbsolutePath.normalize
  private lazy val gate =
    ObligationGate(AlliumCli.download(Release.latest, root.resolve("target/allium-cli")).orThrow, root)

  test("every obligation is covered") {
    val features = Feature.readAll(root.resolve(gate.layout.featuresDir), root)
    val result = gate.run(GherkinCoverage.tags(features), GherkinCoverage.problems(features)).orThrow
    assert(result.isClean, result.summary)
  }

  test("the specs pass allium check and the lint checks") {
    val problems = gate.lint.orThrow
    assert(problems.isEmpty, problems.map(_.show).mkString("\n"))
  }
}
```

`gate.run(tags, problems)` runs `allium plan` and `allium parse` on every `*.allium` file in `specs/`, adds the
obligations of `AnnotationObligations`, reads the data files (`gate.exclusions`; a missing file has no entries) and
calls `Coverage.reconcile`. `problems` are the caller's own (here: unreadable feature files and skipped scenarios,
`GherkinCoverage.problems`); they come first. The result is a `Reconciliation`: `isClean` when there is no problem,
`reportLines` (a line per spec, then the total line) and `summary` (the problems, then the report lines) for messages.

`gate.lint` runs `allium check` on `specs/` and returns its failing diagnostics (`AlliumLint.failing`: errors, and the
warning codes in `fatalCodes`), then the undeclared `alias/config.param` references. It is a separate test: a spec that
the CLI rejects is a different failure than a test that is missing.

A gate runs `allium plan` and `allium parse` once per spec, and `run` and `lint` share the output (a `copy` of the gate
starts afresh). Keep one gate for the suite (a `lazy val`). A spec or data file that cannot be read is an
`ObligationGateError`.

`ObligationGate` is a case class; its options have defaults:

```scala
ObligationGate(
  cli,
  root,
  layout = Layout(featuresDir = Paths.get("app/src/test/resources/features")), // Layout.default otherwise
  specOrder = SpecOrder.numericPrefix, // which specs are "later": `002-x` after `001-y`
  fatalCodes = AlliumLint.DefaultFatalCodes, // the warning codes that `lint` reports
)
```

`Layout` (`allium-model`) holds the paths relative to `root`, as `Path`: `specsDir` (`specs`; the spec files are
`<specsDir>/<spec>.allium`), `featuresDir` (`features`; one directory per spec) and the three data files
(`outOfScope`, `superseded`, `pending`; by default in `<specsDir>/plan/`, so they move with the specs). Paths in
messages use `/` on every platform.

### Tests other than Gherkin scenarios

Unit, property and integration tests count too: give the test the tag `obligation:<id>` and add its suite to the gate.
The tags are read from the framework's model of the suite; the tests do not run and the source is not read.

```scala
// ScalaTest (allium-scalatest)
test("hash is lowercase hex", Tag("obligation:contract-invariant.CryptoOps.HashDefinition")) { … }
// munit (allium-munit)
test("hash is lowercase hex".tag(new munit.Tag("obligation:contract-invariant.CryptoOps.HashDefinition"))) { … }

val tags =
  GherkinCoverage.tags(features) ++
    ScalaTestCoverage.tags(new CryptoOpsSuite, SpecName("001-auth")) ++
    MunitCoverage.tags(new TokenStoreSuite, SpecName("001-auth"))
```

Every tag source takes the tests, then the spec (`specOf` for Gherkin, which reads it from the directory), then the
`prefix`. A `Tag` keeps its label as written and its `SourceLocation`, so a message about it shows both.

A top-level `invariant` must hold after every state-changing rule; `allium-scalacheck` checks that on random sequences
of operations, each generated from the current state:

```scala
test("invariant NonNegativeStock", Tag("obligation:invariant.NonNegativeStock")) {
  check(InvariantProperty("NonNegativeStock")(Gen.const(Stock.empty), Stock.operations, Stock.apply)(_.count >= 0))
}
```

A failure names the step and the operation that broke the invariant. Run it in memory on the pure rules, like a unit
test; an invariant that only the database enforces (a unique index) gets one slow test instead. Laws for `value-equality` and `enum-comparable`
are in cats-kernel-laws (discipline).

Prefer Gherkin scenarios for every obligation, properties included: a "for any …" step runs a ScalaCheck property with
`PropertyCheck.run`. Which technique fits which construct, with a scenario for each:
[docs/testing-strategy.md](docs/testing-strategy.md).

### Data files

The files are JSON arrays, decoded by `AlliumJson.outOfScope`, `AlliumJson.superseded` and `AlliumJson.pending`, and
read together by `gate.exclusions` into one `Exclusions` value. An unknown field is an
error, so a typo does not silently change an entry.

`specs/plan/out-of-scope.json`: an obligation of a spec, or a category (the id up to its first dot) of one spec or,
without `spec`, of every spec.

```json
[
  { "spec": "001-auth", "obligation": "value-equality.Token", "reason": "Scala case class: equality is structural" },
  { "category": "surface-exposure", "reason": "no UI" }
]
```

`specs/plan/superseded.json`: a construct, then the rules of later specs that supersede it.

```json
[
  {
    "spec": "001-auth",
    "construct": "Refresh",
    "by": [{ "spec": "004-auth-v2", "construct": "RefreshRotating" }]
  }
]
```

The construct must have obligations, and each superseding rule must be a live rule of a later spec. Comments in the
spec are not read: this file is the only record of what is superseded.

`specs/plan/pending.json` (optional): known gaps. A pending obligation is reported (`pending: N` in the report line)
but does not fail the gate, so a stricter gate can be adopted before every gap is closed. An entry that is covered,
out of scope, superseded or not in the plan is a problem, so the list only shrinks.

```json
[
  { "spec": "001-auth", "obligation": "surface-guarantee.Discovery.IssuerMatchesConfig", "reason": "no boundary test yet" }
]
```

### Without the gate

`Coverage.reconcile(plans, tags, exclusions, settings)` is the pure step under the gate: `allium-coverage` does no I/O.
`Settings(layout, specOrder)` defaults to `Settings.default`, `Exclusions(outOfScope, superseded, pending)` to
`Exclusions.none`.

## Allium CLI

`AlliumCli.download(Release.latest, cacheDir)` downloads the release for this machine (Linux and macOS on x86_64 and
arm64, Windows on x86_64) and checks its SHA-256. The `SHA256SUMS.txt` of a `juxt/allium-tools` release does not cover
the CLI archives, so `Release` pins their checksums (`Sha256`). `Release.find(Version("3.6.1"))` looks up a known
release; for another version, pass your own `Release(version, checksums)`.
`AlliumCli.at(path)` uses a binary you already have.

The CLI exits non-zero on warnings and on error diagnostics, and still prints its JSON report. So only an empty stdout
is an error.

### Errors

Every operation that can fail returns `Either[E, A]`, where `E` is the module's error type, an `Exception`:

- `allium-cli`: `AlliumCliError` — `UnsupportedPlatform`, `NoChecksum`, `ChecksumMismatch`, `DownloadFailed`,
  `IoFailed`, `CommandFailed` (with the CLI's `Result`);
- `allium-circe`: `AlliumJsonError`, with the jawn parsing or circe decoding failure as its cause;
- `allium-gate`: `ObligationGateError`, with the file in its message and the `AlliumCliError`, `AlliumJsonError` or
  I/O failure as its cause;
- `allium-scalacheck`: `PropertyFailed`, with the ScalaCheck `Test.Result`.

`cli.plan(root, file).flatMap(AlliumJson.plan)` is an `Either[Exception, Plan]`. In a test, take the value or throw the
error itself with `orThrow` (`import com.chilipiper.allium.model.syntax._`; in `allium-model`, which every module
depends on). It is `either.toTry.get` without a partial `get`, which linters (WartRemover `TryPartial`) and reviewers
reject.

## Development

```
./sbt ci
```

The tests of `allium-cli`, `allium-circe`, `allium-gate` and `allium-lint` download the pinned CLI into `target/allium-cli`.

## Publishing

`sbt-ci-release` publishes to Maven Central from CI:

- each push to `main` publishes a snapshot;
- each published GitHub release (tag `vX.Y.Z`) publishes that version.
