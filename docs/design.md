# Design

Origin: the Allium ↔ Gherkin traceability gate of `Chili-Piper/edge-fire-service`
(`project/Allium.scala`, `app/src/test/scala/com/chilipiper/edge/bdd/Allium*.scala`), extracted on 2026-11-20.

## Goals

- A library that other Scala projects can use for the "every `allium plan` obligation is covered by a test" gate.
- Small modules with few dependencies. Users take only what they need.
- Public (Apache-2.0, Maven Central).

## Modules

| Module            | Depends on                 | Contents                                                            |
|-------------------|----------------------------|---------------------------------------------------------------------|
| `allium-model`    | –                          | Case classes: `Obligation`, `TestPlan`, `ParseResult`, `Diagnostic`, `Marker`, `Problem`, `Layout`, data file entries, CLI runs (`CliResult`, `PlanOutput`, `ParseOutput`, `CheckOutput`); `syntax.orThrow` |
| `allium-circe`    | model, circe-core/jawn     | Decoders for the `allium plan/parse/check` outputs and the data files |
| `allium-cli`      | model (JDK only otherwise) | Download + SHA-256 check + run the CLI                              |
| `allium-coverage` | model                      | Pure reconciliation engine                                          |
| `allium-gate`     | cli, circe, coverage, lint | The gate in one call (`ObligationGate`): the I/O around `allium-coverage`; `allium check` + lint |
| `allium-gherkin`  | model, io.cucumber:gherkin | Feature parsing, `@obligation:` markers, skip tags, outlines without examples |
| `allium-scalatest` | model, scalatest (Provided) | `obligation:<id>` markers of ScalaTest suites; ignored tests      |
| `allium-munit`    | model, munit (Provided)    | `obligation:<id>` markers of munit suites; ignored and pending tests |
| `allium-scalacheck` | model, scalacheck        | `InvariantProperty`: an invariant checked after every step; `PropertyCheck.run`: a property's verdict as a value |
| `allium-lint`     | model                      | Undeclared `alias/config.param` (on the typed parse result); fatal warning codes |
| `examples`        | all (not published)        | The README example, end to end, on a fixture repository             |

Scala 2.13 and 3.3 (LTS). No sbt plugin: the build-time generation of edge-fire (`Test/alliumGenerate`) is replaced by
calling `allium-cli` from the test itself.

## Decisions

| Item from edge-fire                                    | Decision                                                             |
|--------------------------------------------------------|----------------------------------------------------------------------|
| `@obligation:<id>` coverage, `out-of-scope.json`, `superseded.json` | Library (`allium-coverage`, `allium-gherkin`)              |
| `undeclaredConfigReferences` (CLI gap)                 | Library (`allium-lint`); reported upstream: https://github.com/juxt/allium-tools/issues/135 |
| `-- @superseded` markers read from source              | Dropped: `superseded.json` is the only record; no source scanning  |
| Section headings (`-- ── X ──` banners)                | Dropped: only the naming layer used them                             |
| Scenario/Feature naming layer (`rule X — …`, `specs/X.allium § S`) | Dropped from the library; to be removed from edge-fire too (`@obligation` tags cover it) |
| Skip-tag ban (`@wip`, `@ignore`, …)                    | Library, configurable (`GherkinCoverage.skippedScenarios`)           |
| Fatal warning codes                                    | Library, configurable (`AlliumLint.failing`)                         |
| "Later spec" = higher `NNN-` prefix                    | Library, configurable (`SpecOrder`)                                  |
| Paths (`specs/…`, `features/…`, data files)            | Library, configurable (`Layout` in `allium-model`, typed `Path`s; a spec file is always `<specsDir>/<spec>.allium`); shown with `/` on every platform |
| Problems as `List[String]`                             | One sealed `Problem` in `allium-model`, a case per kind with its spec, obligation, construct and `SourceLocation`; every module (coverage, gherkin, lint, gate) returns it |
| Tag prefix in `Settings`                               | Removed: each `Marker` carries its prefix and location; each source has its own prefix |
| Options and config                                     | Plain case classes with defaults (`ObligationGate`, `Layout`, `Exclusions`) and default parameters (`Coverage.reconcile`); no binary-compatibility machinery before 1.0 |
| Strings from outside (spec names, ids, categories, checksums, positions) | Typed and validated where they enter (`SpecName.parse`, `ObligationId.parse`, `ObligationCategory`, `Sha256.parse`, `Position`); illegal states are not representable (`OutOfScope.ForObligation`/`ForCategory`, a non-empty `Supersession.by`, `SpecRef` built only by `Layout.spec`) |
| Names                                                  | Upstream's where it has one: `TestPlan`, `ParseResult`, `Module`, `BlockKind`, `AnnotationKind`, `ObligationCategory`, `sourceConstruct`, `sourceSpan`, `Marker` |
| `BddSuites` check (every feature dir has a runner)     | Stays in edge-fire (edge's own runner)                               |
| README glue (list specs, plan + parse, data files, reconcile) | Library (`allium-gate`); test tags and extra problems are inputs, so no Gherkin or test-framework dependency |
| CLI runs (args, exit code, stdout, stderr) and the typed `plan`/`parse`/`check` outputs | Plain data in `allium-model`: `allium-cli` makes them, `allium-circe` decodes them, so JSON decoding does not pull in the process runner and downloader. `allium-circe` tests decode recorded output; `allium-gate` checks the recordings against the pinned CLI |
| Errors as `Either[String, _]`                          | One error type per module, an `Exception` (`AlliumCliError`, `AlliumJsonError`, `ObligationGateError`, `PropertyFailed`); no shared base type. `orThrow` (in `allium-model`, which every module depends on) keeps call sites short |

## Not done yet

- Move edge-fire from 0.0.2 to 0.1.0 and the one-call gate (trial: https://github.com/Chili-Piper/edge-fire-service/pull/2726).
- A one-call wrapper per test framework (reading the markers too). Today the caller reads the markers (Gherkin,
  ScalaTest, munit) and passes them to `ObligationGate`. See [testing-strategy.md](testing-strategy.md).
