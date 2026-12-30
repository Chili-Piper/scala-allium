# scala-allium

Scala tools for [Allium](https://github.com/juxt/allium) specifications and the
[allium-tools](https://github.com/juxt/allium-tools) CLI. The main use: a test that fails when an obligation of
`allium plan` has no test that covers it.

Cross-built for Scala 2.13 and 3.

## Modules

| Module              | Depends on                         | What it does                                                        |
|---------------------|------------------------------------|---------------------------------------------------------------------|
| `allium-model`      | –                                  | Data types: `Obligation`, `TestPlan`, `ParseResult`, `Diagnostic`, `SourceLocation`, `Marker`, `Problem`, `Layout`, data file entries and `Exclusions`, CLI runs (`CliResult`, `PlanOutput`, `ParseOutput`, `CheckOutput`, `Command`); `orThrow` |
| `allium-cli`        | model                              | Downloads a pinned CLI release (SHA-256 verified) and runs it; `AlliumRunner`, the seam the gate calls |
| `allium-circe`      | model, circe                       | Decodes the output of `allium plan/parse/check` and the data files  |
| `allium-coverage`   | model                              | Reconciles obligations with test markers. Pure, no I/O              |
| `allium-gate`       | cli, circe, coverage               | The coverage gate: plans every spec, reads the data files, reconciles; `allium check` and its failing diagnostics (`AlliumLint`) |
| `allium-gherkin`    | model, gherkin                     | Reads `@obligation:<id>` markers from `.feature` files; skipped scenarios and empty outlines are problems |
| `allium-scalatest`  | model, scalatest (Provided)        | Reads `obligation:<id>` markers from ScalaTest suites (`Suite.tags`) |
| `allium-munit`      | model, munit (Provided)            | Reads `obligation:<id>` markers from munit suites (`munitTests()`)  |
| `allium-scalacheck` | model, scalacheck (Provided)       | `InvariantProperty`: checks an Allium `invariant` after every step of random operation sequences; `PropertyCheck.run`: runs a property anywhere and returns the verdict |

The published modules and their compile dependencies: a solid arrow is a module dependency (`dependsOn`), a dotted one
a third-party library. The unpublished `integration` module (the tests with the real CLI) is left out. ScalaTest, munit
and ScalaCheck are `Provided`: your build's version is used.

```mermaid
flowchart TD
  gate["allium-gate"] --> cli["allium-cli"]
  gate --> circe["allium-circe"]
  gate --> coverage["allium-coverage"]
  circe --> model["allium-model"]
  cli --> model
  coverage --> model
  gherkin["allium-gherkin"] --> model
  scalatest["allium-scalatest"] --> model
  munit["allium-munit"] --> model
  scalacheck["allium-scalacheck"] --> model

  circe -.-> circeLib[("circe-core, circe-jawn")]
  gherkin -.-> cucumber[("io.cucumber:gherkin")]
  scalatest -.-> scalatestLib[("scalatest (Provided)")]
  munit -.-> munitLib[("munit (Provided)")]
  scalacheck -.-> scalacheckLib[("scalacheck (Provided)")]

  classDef thirdParty fill:#f5f5f5,stroke:#999,stroke-dasharray:4 3,color:#555
  class circeLib,cucumber,scalatestLib,munitLib,scalacheckLib thirdParty
```

```scala
libraryDependencies ++= List(
  "com.chilipiper" %% "allium-gate" % version, // brings allium-cli, -circe, -coverage and -model
  "com.chilipiper" %% "allium-gherkin" % version,
).map(_ % Test)
```

## The coverage gate

Which kind of test fits which Allium construct (BDD, property, unit, boundary, structural):
[docs/testing-strategy.md](docs/testing-strategy.md).

How the gate checks a repository: the `allium` CLI reads the specs, `ObligationGate.run` reconciles the obligations with
the markers of the tests and the data files, and `ObligationGate.lint` checks the specs themselves.

```mermaid
flowchart LR
  subgraph repo["Repository (Layout)"]
    specs["Spec files: specsDir/NNN-name.allium<br/>entity · rule · config · surface · contract · invariant"]
    data["Data files: specsDir/plan/<br/>out-of-scope.json · superseded.json · pending.json"]
    tests["Tests<br/>Gherkin scenario: @obligation:id<br/>munit / ScalaTest test: obligation:id"]
  end

  subgraph cli["allium CLI (juxt/allium-tools)"]
    check["allium check"]
    plan["allium plan"]
  end

  specs --> check
  specs --> plan

  plan --> obligations["TestPlan: obligations by category<br/>rule_success · rule_failure · entity_fields<br/>config_default · surface_actor · invariant · …"]
  tests --> markers["Marker<br/>GherkinCoverage.markers · MunitCoverage.markers<br/>ScalaTestCoverage.markers"]
  data --> exclusions["Exclusions<br/>ObligationGate.exclusions"]
  property["InvariantProperty · PropertyCheck.run<br/>an invariant after every step"] -. "runs inside a marked test" .-> tests

  subgraph gate["ObligationGate"]
    run["run → Coverage.reconcile"]
    lint["lint → AlliumLint"]
  end

  obligations --> run
  markers --> run
  exclusions --> run
  check --> lint

  run --> statuses["Status of each obligation<br/>Covered · OutOfScope · Superseded · Pending · Missing"]
  run --> problems["Problem<br/>MissingObligation · UnknownObligation · InvalidEntry · SkippedTest · …"]
  lint --> problems
  statuses -. "Missing" .-> problems
```

Each obligation ends in exactly one status:

- **covered**: a test of its spec that runs carries the marker of the obligation: the tag `@obligation:<id>` on a
  Gherkin scenario, `obligation:<id>` on a munit or ScalaTest test (upstream calls this a marker);
- **superseded**: its construct is listed in `specs/plan/superseded.json`;
- **out of scope**: it is listed in `specs/plan/out-of-scope.json`;
- **pending**: it is listed in `specs/plan/pending.json` (a known gap, reported but not a problem);
- **missing**: none of the above. This is a problem.

A test that does not run covers nothing: a Gherkin scenario with a skip tag (`@wip`, `@ignore`, …), a Scenario Outline
without example rows, an ignored or pending munit test, an ignored ScalaTest test. A marker that names no obligation,
and a stale or duplicate entry in a data file, are problems too.

Problems are values of the sealed `Problem` (`allium-model`), one case per kind (`MissingObligation`,
`UnknownObligation`, `InvalidEntry`, `SkippedTest`, `NoExamples`, `SpecDiagnostic`, `NestedSpec`, …) with the spec
(`SpecRef`: name and file), obligation, construct and `SourceLocation` (file, line and column, or suite class and test) it is about.
A diagnostic that `allium parse` gives with a span only has no location. Filter, group and count problems by case;
`show` is the message, `Problem.summary(problems)` the message of a failing assertion. A missing obligation does not name
a test framework: the marker is `obligation:<id>`, with `@` before it on a Gherkin scenario.

From CLI 3.8.0, `allium plan` has an obligation for each named surface `@guarantee` and contract `@invariant`:
`surface-guarantee.<Surface>.<Name>` and `contract-invariant.<Contract>.<Name>` (categories `surface_guarantee`,
`contract_invariant`).

### Example (munit)

A tested version of this example, with a fixture repository, is
[`ObligationCoverageSuite`](modules/integration/src/test/scala/com/chilipiper/allium/integration/ObligationCoverageSuite.scala).

```scala
import java.nio.file.Paths

import com.chilipiper.allium.cli.{AlliumCli, Release}
import com.chilipiper.allium.gate.ObligationGate
import com.chilipiper.allium.gherkin.{Feature, GherkinCoverage}
import com.chilipiper.allium.model.Problem
import com.chilipiper.allium.model.syntax._

class ObligationCoverageSuite extends munit.FunSuite {
  private lazy val gate = {
    val root = ObligationGate.findRoot(Paths.get("")).orThrow
    ObligationGate(AlliumCli.download(Release.latest, root.resolve("target/allium-cli")).orThrow, root)
  }

  test("every obligation is covered") {
    val features = Feature.readAll(gate.root)
    val result = gate.run(GherkinCoverage.markers(features), GherkinCoverage.problems(features)).orThrow
    assert(result.isClean, result.summary)
  }

  test("the specs pass allium check and the lint checks") {
    val problems = gate.lint.orThrow
    assert(problems.isEmpty, Problem.summary(problems))
  }
}
```

`ObligationGate.findRoot(from)` walks up from `from` to the nearest directory that has the specs directory, so the test
finds the repository root also when the build runs it in a module directory.

The specs are the `*.allium` files directly in the specs directory, or, with `SpecFiles.PerDirectory`, the files
`<spec>/<spec>.allium` in it. A `.allium` file elsewhere under the specs directory is a `Problem.NestedSpec` of both
`run` and `lint`: the gate does not plan it.

`gate.run(markers, problems)` runs `allium plan` on every spec, reads the data files (`gate.exclusions`; a missing file has no entries) and calls
`Coverage.reconcile`. `problems` are the caller's own (here: unreadable feature files, skipped scenarios, outlines
without examples, `GherkinCoverage.problems`); they come first. The result is a `Reconciliation`: `isClean` when there
is no problem, `reportLines` (a line per spec, then the total line) and `summary` (the problems, then the report lines)
for messages.

`gate.lint` runs `allium check` on the specs and returns, sorted by file, its failing diagnostics
(`AlliumLint.failing`: errors, and the warning codes in `fatalCodes`) and the nested specs. By default the fatal
warnings are an undeclared `config.param` or `alias/config.param`, an `alias/name` that the used spec does not define,
and a `use` path that does not resolve. All specs are checked in one `allium check`, so the CLI checks the references
between them. It is a separate test: a spec that the CLI rejects is a different failure than a test that is missing.

A gate runs `allium plan` once per spec (a `copy` of the gate starts afresh). Keep one gate for the suite (a `lazy val`). A spec or data file that cannot be read is an
`ObligationGateError`.

`ObligationGate` is a case class; its options have defaults:

```scala
ObligationGate(
  cli,
  root,
  layout = Layout(specsDir = Paths.get("allium")), // Layout.default otherwise
  specOrder = SpecOrder.numericPrefix, // which specs are "later": `002-x` after `001-y`
  fatalCodes = AlliumLint.DefaultFatalCodes, // the warning codes that `lint` reports
)
```

`Layout` (`allium-model`) holds the paths relative to `root`, as `Path`: `specsDir` (`specs`; a spec file is
`<specsDir>/<spec>.allium`, built by `layout.spec(name)` and read back by `layout.specOf(file)`) and the three data
files (`outOfScope`, `superseded`, `pending`; by default in `<specsDir>/plan/`, so they move with the specs). Paths in
messages use `/` on every platform.

`specFiles = SpecFiles.PerDirectory` gives each spec its own directory, `<specsDir>/<spec>/<spec>.allium`. With
`specsDir = Paths.get("features")` a spec is next to its `.feature` files: `features/001-orders/001-orders.allium` and
`features/001-orders/orders.feature`. `findRoot` looks for the specs directory of its layout, so pass the same value to
both:

```scala
val layout = Layout(specsDir = Paths.get("features"), specFiles = SpecFiles.PerDirectory)
val root = ObligationGate.findRoot(Paths.get(""), layout).orThrow
ObligationGate(cli, root, layout)
```

The features directory is Gherkin's own (`allium-gherkin`): `GherkinCoverage.DefaultFeaturesDir` (`features`), where a
feature belongs to the spec of the first directory under it (`GherkinCoverage.specOf`). Another directory takes one
value, passed to both calls:

```scala
val featuresDir = Paths.get("app/src/test/resources/features")
val features = Feature.readAll(gate.root, featuresDir)
gate.run(GherkinCoverage.markers(features, featuresDir), GherkinCoverage.problems(features))
```

### Tests other than Gherkin scenarios

Unit, property and integration tests count too: give the test the tag `obligation:<id>` and add its suite to the gate.
The tags are read from the framework's model of the suite; the tests do not run and the source is not read.

```scala
// ScalaTest (allium-scalatest)
test("hash is lowercase hex", Tag("obligation:contract-invariant.CryptoOps.HashDefinition")) { … }
// munit (allium-munit)
test("hash is lowercase hex".tag(new munit.Tag("obligation:contract-invariant.CryptoOps.HashDefinition"))) { … }

val markers =
  GherkinCoverage.markers(features) ++
    ScalaTestCoverage.markers(new CryptoOpsSuite, SpecName("001-auth")) ++
    MunitCoverage.markers(new TokenStoreSuite, SpecName("001-auth"))
val problems =
  GherkinCoverage.problems(features) ++ ScalaTestCoverage.problems(new CryptoOpsSuite) ++
    MunitCoverage.problems(new TokenStoreSuite)
```

Every source takes the tests, then the spec (the features directory for Gherkin, which reads the spec from the
directory), then the `prefix` (default `Marker.DefaultPrefix`, `obligation:`; `@obligation:` for Gherkin). A `Marker` keeps its prefix and its `SourceLocation`, so a message shows the tag as written and where it is.

A top-level `invariant` must hold after every state-changing rule; `allium-scalacheck` checks that on random sequences
of operations, each generated from the current state:

```scala
test("invariant NonNegativeStock", Tag("obligation:invariant.NonNegativeStock")) {
  check(
    InvariantProperty(ConstructName("NonNegativeStock"))(Gen.const(Stock.empty), Stock.operations, Stock.apply)(
      _.count >= 0,
    ),
  )
}
```

A failure names the step and the operation that broke the invariant. Run it in memory on the pure rules, like a unit
test; an invariant that only the database enforces (a unique index) gets one slow test instead. Laws for
`value_equality` and `enum_comparable` obligations are in cats-kernel-laws (discipline).

Prefer Gherkin scenarios for every obligation, properties included: a "for any …" step runs a ScalaCheck property with
`PropertyCheck.run`. Which technique fits which construct, with a scenario for each:
[docs/testing-strategy.md](docs/testing-strategy.md).

### Data files

The files are JSON arrays, decoded by `AlliumJson.outOfScope`, `AlliumJson.superseded` and `AlliumJson.pending`, and
read together by `gate.exclusions` into one `Exclusions` value. An unknown field, an empty `reason` and an empty `by`
are errors, so a typo does not silently change an entry. The same entry twice is a problem.

`specs/plan/out-of-scope.json`: an obligation of a spec, or a `category` of one spec or, without `spec`, of every spec.
The category is written as `allium plan` prints it (`surface_exposure`, not the id prefix `surface-exposure`). A
category entry that matches no obligation is stale, a problem.

```json
[
  { "spec": "001-auth", "obligation": "value-equality.Token", "reason": "Scala case class: equality is structural" },
  { "category": "surface_exposure", "reason": "no UI" }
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

`Coverage.reconcile(plans, markers, exclusions, layout, specOrder)` is the pure step under the gate: `allium-coverage`
does no I/O. `exclusions` defaults to `Exclusions.none`, `layout` to `Layout.default`, `specOrder` to
`SpecOrder.numericPrefix`.

## Allium CLI

`AlliumCli.download(Release.latest, cacheDir)` downloads the release for this machine (Linux and macOS on x86_64 and
arm64, Windows on x86_64) and checks its SHA-256. The `SHA256SUMS.txt` of a `juxt/allium-tools` release does not cover
the CLI archives, so `Release` pins their checksums (`Sha256.parse` accepts either case). `Release.find(Version("3.10.0"))`
looks up a known release; for another version, pass your own `Release(version, checksums)`. `AlliumCli.at(path)` uses
a binary you already have.

The download has a connect and a request timeout (`downloadTimeout`, default 5 minutes); a CLI run that takes longer
than `timeout` (default 2 minutes) is killed. When two JVMs install the same binary at once, the second uses the first
one's. The cached binary is not hashed again: the pins cover the archives, not the binaries, and whoever can write the
cache can also replace a stored hash.

`cli.plan(root, spec)`, `cli.parse(root, spec)` and `cli.check(root, specs)` take paths relative to `root` (or absolute
under it) and return the run (`PlanOutput`, `ParseOutput`, `CheckOutput`) for `AlliumJson.plan`, `AlliumJson.parse`
and `AlliumJson.check`. These run types are in `allium-model`, so `allium-circe` decodes them without `allium-cli`.
The CLI exits non-zero on warnings and on error diagnostics, and still prints its JSON report, so only an empty stdout
is a CLI error. Output that does not decode keeps the exit code and stderr in its error.

`AlliumCli` implements `AlliumRunner` (`plan`, `parse`, `check`), which is what `ObligationGate` takes: a test of your
own gate setup can pass a runner that answers from recorded output instead of the binary.

### Errors

Every operation that can fail returns `Either[E, A]`, where `E` is the module's sealed error type, an `Exception`:

- `allium-cli`: `AlliumCliError` — `UnsupportedPlatform`, `NoChecksum`, `ChecksumMismatch`, `DownloadFailed`,
  `DownloadTimedOut`, `IoFailed`, `OutsideRoot`, `TimedOut`, `CommandFailed` (with the `CliResult`);
- `allium-circe`: `AlliumJsonError` — `BadCliOutput` (with the `CliResult`), `BadDataFile`; the jawn parsing or
  circe decoding failure is the cause;
- `allium-gate`: `ObligationGateError` — `CliFailed`, `BadJson`, `ReadFailed`, `NoSpecs`, `BadSpecName`,
  `RootNotFound`, each with the file it is about;
- `allium-gherkin` has no error type: a feature file that cannot be read or parsed is a `Problem` (`ReadFailed`,
  `TestParseError`) and the other files are still read. A file the gate needs (a spec, a data file) is an
  `ObligationGateError.ReadFailed`: the gate has no result without it;
- `allium-scalacheck`: `PropertyFailed`, with the ScalaCheck `Test.Result`.

`cli.plan(root, spec).flatMap(AlliumJson.plan)` is an `Either[Exception, TestPlan]`. In a test, take the value or throw
the error itself with `orThrow` (`import com.chilipiper.allium.model.syntax._`; in `allium-model`, which every module
depends on). It is `either.toTry.get` without a partial `get`, which linters (WartRemover `TryPartial`) and reviewers
reject.

## Names

The names follow upstream Allium where it has one: `TestPlan`, `ParseResult`, `Module`, `Declaration` (`Decl`),
`BlockKind`, `AnnotationKind`, `ObligationCategory`, `sourceConstruct`, `sourceSpan`, `Severity` (error, warning, info),
and `Marker` for what a test carries to name the obligation it covers.

## Development

```
./sbt ci
```

`./sbt` is a launcher script for local use; CI installs sbt with `sbt/setup-sbt`. The tests of `allium-cli` and
`integration` download the pinned CLI into `target/allium-cli`; the other tests run offline. The tests of
`allium-circe` and `allium-gate` decode CLI output recorded under `modules/circe/src/test/resources/cli` and
`modules/gate/src/test/resources/recorded`. `integration`'s `CliFixturesSuite` and `RecordedSuite` fail when the pinned
CLI prints something else: re-record the output with `allium <command> <specs>` as their doc comments describe.

## Publishing

`sbt-ci-release` publishes to Maven Central from CI:

- each push to `main` publishes a snapshot;
- each published GitHub release (tag `vX.Y.Z`) publishes that version.
