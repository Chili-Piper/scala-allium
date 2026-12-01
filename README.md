# scala-allium

Scala tools for [Allium](https://github.com/juxt/allium-tools) specifications. The main use: a test that fails when
an obligation of `allium plan` has no test that covers it.

Cross-built for Scala 2.13 and 3.

## Modules

| Module            | Depends on          | What it does                                                                          |
|-------------------|---------------------|---------------------------------------------------------------------------------------|
| `allium-model`    | –                   | Data types: `Obligation`, `Plan`, `Diagnostic`, `Outline`, data file entries; `orThrow` |
| `allium-circe`    | model, circe        | Decodes the JSON of `allium plan/parse/check` and the data files                      |
| `allium-cli`      | model               | Downloads a pinned CLI release (SHA-256 verified) and runs it                         |
| `allium-coverage` | model               | Reconciles obligations with test tags. Pure, no I/O                                   |
| `allium-gate`     | cli, circe, coverage, lint | The gate in one call: plans every spec, reads the data files, reconciles; `allium check` and lint |
| `allium-gherkin`  | coverage, gherkin   | Reads `@obligation:<id>` tags from `.feature` files; bans skip tags                   |
| `allium-scalatest` | coverage, scalatest | Reads `obligation:<id>` tags from ScalaTest suites (`Suite.tags`)                     |
| `allium-munit`    | coverage, munit     | Reads `obligation:<id>` tags from munit suites (`munitTests()`)                       |
| `allium-scalacheck` | model, scalacheck | `InvariantProperty`: checks an Allium `invariant` after every step of random operation sequences; `PropertyCheck`: runs a property anywhere (a Cucumber step, a test) and returns the verdict |
| `allium-lint`     | model, circe        | Checks the CLI does not make yet: undeclared `alias/config.param`, fatal warning codes |

```scala
libraryDependencies ++= List(
  "com.chilipiper" %% "allium-gate" % version, // brings allium-cli, -circe, -coverage, -lint and -model
  "com.chilipiper" %% "allium-gherkin" % version,
).map(_ % Test)
```

## The coverage gate

Which kind of test fits which Allium construct (BDD, property, unit, boundary, structural): [docs/testing-strategy.md](docs/testing-strategy.md).

Each obligation ends in exactly one status:

- **covered**: a test of its spec carries the tag `@obligation:<id>`;
- **superseded**: its construct is listed in `specs/plan/superseded.json`;
- **out of scope**: it is listed in `specs/plan/out-of-scope.json`;
- **missing**: none of the above. This is a problem.

A tag that names no obligation, and a stale entry in a data file, are problems too.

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
    val features = Feature.readAll(root.resolve("features"), root)
    val result = gate
      .run(
        GherkinCoverage.tags(features),
        features.flatMap(_.problems) ++ GherkinCoverage.skippedScenarios(features),
      )
      .orThrow
    assert(result.isClean, result.summary)
  }

  test("the specs pass allium check and the lint checks") {
    val problems = gate.lint.orThrow
    assert(problems.isEmpty, problems.mkString("\n"))
  }
}
```

`gate.run(tags, problems)` runs `allium plan` and `allium parse` on every `*.allium` file in `specs/`, adds the
obligations of `AnnotationObligations`, reads the data files (a missing file has no entries) and calls
`Coverage.reconcile`. `problems` are the caller's own (here: unreadable feature files, skipped scenarios); they come
first. The result is a `Reconciliation`: `isClean` when there is no problem, `summary` for the message (the problems,
a line per spec, the total line).

`gate.lint` runs `allium check` on `specs/` and returns its failing diagnostics (`AlliumLint.failing`; the fatal warning
codes are set with `withFatalCodes`), then the undeclared `alias/config.param` references. It is a separate test: a
spec that the CLI rejects is a different failure than a test that is missing.

A gate runs `allium plan` and `allium parse` once per spec, and `run` and `lint` share the output. Keep one gate for
the suite (a `lazy val`). A spec or data file that cannot be read is an `ObligationGateError`.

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
    ScalaTestCoverage.tags(SpecName("001-auth"), new CryptoOpsSuite) ++
    MunitCoverage.tags(SpecName("001-auth"), new TokenStoreSuite)
```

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

Both files are JSON arrays, decoded by `AlliumJson.outOfScope` and `AlliumJson.superseded`. An unknown field is an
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
out of scope, superseded or not in the plan is a problem, so the list only shrinks. The gate reads it; with
`Coverage.reconcile`, pass it as the last argument (decoded by `AlliumJson.pending`).

```json
[
  { "spec": "001-auth", "obligation": "surface-guarantee.Discovery.IssuerMatchesConfig", "reason": "no boundary test yet" }
]
```

### Settings

`Coverage.reconcile` takes `Settings`, and so does the gate (`ObligationGate(cli, root).withSettings(settings)`):

- `layout`: the paths in messages (spec files, test directories, data files); the gate also reads the data files and
  the specs directory (`specsDir`, default `specs`) of the layout;
- `specOrder`: which specs are "later" (default: by the number the spec name starts with, `002-x` after `001-y`);
- `tagPrefix`: default `@obligation:`.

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
