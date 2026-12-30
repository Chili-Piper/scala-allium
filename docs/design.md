# Design

Origin: the Allium ↔ Gherkin traceability gate of `Chili-Piper/edge-fire-service`
(`project/Allium.scala`, `app/src/test/scala/com/chilipiper/edge/bdd/Allium*.scala`), extracted on 2026-11-20.

## Goals

- A library that other Scala projects can use for the "every `allium plan` obligation is covered by a test" gate.
- Small modules with few dependencies. Users take only what they need.
- Public (Apache-2.0, Maven Central).

## Modules

| Module            | Depends on (compile)         | Contents                                                          |
|-------------------|------------------------------|-------------------------------------------------------------------|
| `allium-model`    | –                            | Case classes: `Obligation`, `TestPlan`, `ParseResult`, `Diagnostic`, `SourceLocation`, `Marker`, `Problem`, `Layout`, data file entries and `Exclusions`, CLI runs (`CliResult`, `PlanOutput`, `ParseOutput`, `CheckOutput`, `Command`); `syntax.orThrow` |
| `allium-cli`      | model (JDK only otherwise)   | Download + SHA-256 check + run the CLI; `AlliumRunner`, the seam the gate calls |
| `allium-circe`    | model, circe-core/jawn       | Decoders for the `allium plan/parse/check` outputs and the data files |
| `allium-coverage` | model                        | Pure reconciliation engine                                        |
| `allium-gate`     | cli, circe, coverage         | The gate in one call (`ObligationGate`): the I/O around `allium-coverage`; `allium check` and its failing diagnostics (`AlliumLint`) |
| `allium-gherkin`  | model, io.cucumber:gherkin   | Feature parsing, the features directory, `@obligation:` markers, skip tags, outlines without examples |
| `allium-scalatest` | model, scalatest (Provided) | `obligation:<id>` markers of ScalaTest suites; ignored tests      |
| `allium-munit`    | model, munit (Provided)      | `obligation:<id>` markers of munit suites; ignored and pending tests |
| `allium-scalacheck` | model, scalacheck (Provided) | `InvariantProperty`: an invariant checked after every step; `PropertyCheck.run`: a property's verdict as a value |
| `integration`     | cli, circe, gate, gherkin (tests only; not published) | The tests with the real CLI: the README example on a fixture repository, and the recorded CLI output of the circe and gate tests checked against the pinned CLI |

Scala 2.13 and 3.3 (LTS). No sbt plugin: the build-time generation of edge-fire (`Test/alliumGenerate`) is replaced by
calling `allium-cli` from the test itself.

## Decisions

| Item from edge-fire                                    | Decision                                                             |
|--------------------------------------------------------|----------------------------------------------------------------------|
| `@obligation:<id>` coverage, `out-of-scope.json`, `superseded.json` | Library: markers in `allium-gherkin` (and munit, ScalaTest), data files decoded in `allium-circe` and read in `allium-gate`, reconciled in `allium-coverage` |
| `undeclaredConfigReferences` (CLI gap)                 | Removed: `allium check` reports it from 3.8.0 (https://github.com/juxt/allium-tools/issues/135); `allium.reference.unknownName` is fatal by default too |
| Surface `@guarantee`, contract `@invariant` obligations derived from `allium parse` | Removed: `allium plan` emits them from 3.8.0 (https://github.com/juxt/allium-tools/pull/139) |
| `-- @superseded` markers read from source              | Dropped: `superseded.json` is the only record; no source scanning  |
| Section headings (`-- ── X ──` banners)                | Dropped: only the naming layer used them                             |
| Scenario/Feature naming layer (`rule X — …`, `specs/X.allium § S`) | Dropped from the library; to be removed from edge-fire too (`@obligation` tags cover it) |
| Skip-tag ban (`@wip`, `@ignore`, …)                    | Library, configurable (`GherkinCoverage.skippedScenarios`)           |
| Fatal warning codes                                    | Library, configurable (`AlliumLint.failing`)                         |
| "Later spec" = higher `NNN-` prefix                    | Library, configurable (`SpecOrder`)                                  |
| Paths (`specs/…`, `features/…`, data files)            | Library, configurable, typed `Path`s shown with `/` on every platform: `Layout` in `allium-model` for the specs and data files (a spec file is `<specsDir>/<spec>.allium`, or `<specsDir>/<spec>/<spec>.allium` with `SpecFiles.PerDirectory`); the features directory in `allium-gherkin` (`GherkinCoverage.DefaultFeaturesDir`) |
| Problems as `List[String]`                             | One sealed `Problem` in `allium-model`, a case per kind with its spec, obligation, construct and `SourceLocation`; every module (coverage, gherkin, munit, scalatest, gate) returns it. Sealed for exhaustive matching, so it lists the kinds of the higher modules; their names do not name a test framework (`TestParseError`, `SkippedTest`, a `MissingObligation` without a features path) unless the concept only exists in one and a neutral name would be vague (`NoExamples`: a Scenario Outline) |
| Tag prefix in `Settings`                               | Removed: each `Marker` carries its prefix and location; each source takes a prefix, by default `Marker.DefaultPrefix` (`obligation:`; `@` before it for Gherkin) |
| Options and config                                     | Plain case classes with defaults (`ObligationGate`, `Layout`, `Exclusions`) and default parameters (`Coverage.reconcile`); no binary-compatibility machinery before 1.0 |
| Strings from outside (spec names, ids, categories, checksums, positions) | Typed and validated where they enter (`SpecName.parse`, `ObligationId.parse`, `ObligationCategory`, `Sha256.parse`, `Position`); illegal states are not representable (`OutOfScope.ForObligation`/`ForCategory`, a non-empty `Supersession.by`, `SpecRef` built only by `Layout.spec`) |
| Names                                                  | Upstream's where it has one: `TestPlan`, `ParseResult`, `Module`, `BlockKind`, `AnnotationKind`, `ObligationCategory`, `sourceConstruct`, `sourceSpan`, `Marker` |
| `BddSuites` check (every feature dir has a runner)     | Stays in edge-fire (edge's own runner)                               |
| README glue (list specs, plan + parse, data files, reconcile) | Library (`allium-gate`); test tags and extra problems are inputs, so no Gherkin or test-framework dependency |
| CLI runs (args, exit code, stdout, stderr) and the typed `plan`/`parse`/`check` outputs | Plain data in `allium-model`: `allium-cli` makes them, `allium-circe` decodes them, so JSON decoding does not pull in the process runner and downloader. `allium-circe` and `allium-gate` tests decode recorded output; `integration` checks the recordings against the pinned CLI |
| Errors as `Either[String, _]`                          | One error type per module, an `Exception` (`AlliumCliError`, `AlliumJsonError`, `ObligationGateError`, `PropertyFailed`); no shared base type. `orThrow` (in `allium-model`, which every module depends on) keeps call sites short |
| A file that cannot be read                             | `ReadFailed` in both places it can happen: an `ObligationGateError` when the gate has no result without the file (a spec, a data file); a `Problem` when the other files still give a result (one feature file) |
| Module boundaries                                      | A module depends only on what its compile code uses; lower modules do not name higher ones, not even in doc comments. Test-only needs (the real CLI, recorded output) live in the unpublished `integration` module, so no published module has a test edge on another module's tests |

## Not done yet

- Move edge-fire from 0.0.2 to 0.1.0 and the one-call gate (trial: https://github.com/Chili-Piper/edge-fire-service/pull/2726).
- A one-call wrapper per test framework (reading the markers too). Today the caller reads the markers (Gherkin,
  ScalaTest, munit) and passes them to `ObligationGate`. See [testing-strategy.md](testing-strategy.md).
