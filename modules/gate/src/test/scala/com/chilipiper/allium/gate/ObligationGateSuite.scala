package com.chilipiper.allium.gate

import com.chilipiper.allium.circe.AlliumJsonError
import com.chilipiper.allium.cli.{AlliumCliError, AlliumRunner}
import com.chilipiper.allium.coverage._
import com.chilipiper.allium.model._
import com.chilipiper.allium.model.syntax._

import java.nio.file.{Files, Path, Paths}
import scala.jdk.CollectionConverters._

/** The gate on small repositories in a temporary directory, with recorded CLI output ([[Recorded]]). */
class ObligationGateSuite extends munit.FunSuite {

  private val name = SpecName("001-orders")

  private val repo: FunFixture[Path] = FunFixture(
    _ => {
      val root = Files.createTempDirectory("allium-gate")
      Recorded.install(root, Recorded.orders)
      root
    },
    root => {
      val paths = Files.walk(root)
      try paths.iterator.asScala.toList.reverse.foreach(Files.deleteIfExists(_))
      finally paths.close()
    },
  )

  private def write(root: Path, file: String, text: String): Unit = {
    val p = root.resolve(file)
    Files.createDirectories(p.getParent)
    Files.writeString(p, text)
    ()
  }

  private def gate(root: Path): ObligationGate = ObligationGate(Recorded.Runner, root)

  private def run(root: Path, tags: List[Marker] = Nil, problems: List[Problem] = Nil): Reconciliation =
    gate(root).run(tags, problems).orThrow

  private def tag(id: String): Marker =
    Marker(name, ObligationId(id), Marker.DefaultPrefix, SourceLocation.Test("Suite", id))

  private def ids(r: Reconciliation): List[String] = r.reports.flatMap(_.obligations.map(_.obligation.id.value))

  private def shown(ps: List[Problem]): List[String] = ps.map(_.show)

  repo.test("without tags every obligation is missing; with them the gate is clean") { root =>
    val bare = run(root)
    assert(ids(bare).contains("rule-success.PlaceOrder"), ids(bare))
    assert(ids(bare).contains("surface-guarantee.Checkout.OneOrderPerPlacement"), ids(bare))
    assert(!bare.isClean)
    assertEquals(bare.problems.size, ids(bare).size, bare.summary)
    assert(bare.problems.forall(_.isInstanceOf[Problem.MissingObligation]), bare.problems)
    assert(shown(bare.problems).forall(_.startsWith("specs/001-orders.allium: ")), bare.problems)

    val covered = run(root, ids(bare).map(tag))
    assert(covered.isClean, covered.summary)
    assertEquals(covered.reports.map(_.spec), List(name))
    assertEquals(covered.reports.head.missing, 0)
  }

  repo.test("the data files are read; the caller's problems come first") { root =>
    val all = ids(run(root))
    val rest = all.filterNot(_.startsWith("entity-fields."))
    write(
      root,
      "specs/plan/out-of-scope.json",
      """[{ "category": "entity_fields", "reason": "case class" }]""",
    )
    val clean = run(root, rest.map(tag))
    assert(clean.isClean, clean.summary)
    assert(clean.reports.head.outOfScope > 0, clean.summary)

    write(
      root,
      "specs/plan/pending.json",
      """[{ "spec": "001-orders", "obligation": "rule-success.PlaceOrder", "reason": "later" }]""",
    )
    val own = Problem.Custom(Some(SourceLocation.File(Paths.get("features", "x.feature"))), "bad")
    val pending = run(root, rest.filterNot(_ == "rule-success.PlaceOrder").map(tag), List(own))
    assertEquals(pending.problems, List(own))
    assertEquals(gate(root).exclusions.orThrow.pending.map(_.id.value), List("rule-success.PlaceOrder"))
    assertEquals(pending.reports.head.pending, 1)
    assert(pending.summary.startsWith("features/x.feature: bad\n001-orders: "), pending.summary)
  }

  repo.test("the specs directory comes from the layout") { root =>
    Files.move(root.resolve("specs"), root.resolve("allium"))
    assertEquals(gate(root).run(Nil), Left(ObligationGateError.NoSpecs(Paths.get("specs"))))
    val result = gate(root).copy(layout = Layout(specsDir = Paths.get("allium"))).run(Nil).orThrow
    assert(
      result.problems.nonEmpty && shown(result.problems).forall(_.startsWith("allium/001-orders.allium: ")),
      result,
    )
  }

  repo.test("an invalid data file is an error that names it") { root =>
    write(root, "specs/plan/superseded.json", """[{ "spec": "001-orders" }]""")
    gate(root).run(Nil) match {
      case Left(ObligationGateError.BadJson(file, e: AlliumJsonError.BadDataFile)) =>
        assertEquals(file, Paths.get("specs", "plan", "superseded.json"))
        assert(e.getMessage.contains("construct"), e.getMessage)
      case other => fail(s"expected a bad data file, got $other")
    }
  }

  repo.test("an error diagnostic of a spec is a problem; a directory named like a spec is not a spec") { root =>
    Recorded.install(root, Recorded.broken)
    Files.createDirectory(root.resolve("specs/003-dir.allium"))
    val result = run(root)
    assertEquals(result.reports.map(_.spec.value), List("001-orders", "002-broken"))
    assert(
      result.problems.exists {
        case p @ Problem.SpecDiagnostic(d) =>
          p.location.exists {
            case SourceLocation.File(path, line, _) =>
              path == Paths.get("specs", "002-broken.allium") && line.contains(3)
            case _ => false
          } && d.isError
        case _ => false
      },
      result.summary,
    )
  }

  repo.test("a CLI that prints nothing is an error that names the spec") { root =>
    val silent = new AlliumRunner {
      private def failed(command: Command, spec: Path) =
        Left(AlliumCliError.CommandFailed(CliResult(List(command.name, spec.toString), 3, "", "")))
      def check(root: Path, specs: List[Path]): Either[AlliumCliError, CheckOutput] = failed(Command.Check, root)
      def plan(root: Path, spec: Path): Either[AlliumCliError, PlanOutput] = failed(Command.Plan, spec)
      def parse(root: Path, spec: Path): Either[AlliumCliError, ParseOutput] = failed(Command.Parse, spec)
    }
    ObligationGate(silent, root).run(Nil) match {
      case Left(e @ ObligationGateError.CliFailed(file, Command.Plan, _: AlliumCliError.CommandFailed)) =>
        assertEquals(file, Paths.get("specs", "001-orders.allium"))
        assert(e.getMessage.startsWith("specs/001-orders.allium: allium plan: "), e.getMessage)
      case other => fail(s"expected the CLI to fail, got $other")
    }
  }

  repo.test("lint: a clean spec has no problems") { root =>
    assertEquals(gate(root).lint.orThrow, Nil)
  }

  repo.test("lint: a reference into a used spec that it does not define, and error diagnostics, by spec") { root =>
    Recorded.install(root, Recorded.uses)
    val problems = gate(root).lint.orThrow
    assertEquals(
      shown(problems),
      List(
        "specs/002-uses.allium:6:29: allium.reference.unknownName: " +
          "Reference 'orders/config' names 'config', which imported module 'orders' does not define.",
      ),
    )

    Recorded.install(root, Recorded.broken)
    val broken = gate(root).lint.orThrow
    assert(shown(broken).exists(_.startsWith("specs/002-broken.allium:")), broken)
  }

  repo.test("lint: a warning fails only with a fatal code") { root =>
    Recorded.install(root, Recorded.config)
    val problems = gate(root).lint.orThrow
    val code = DiagnosticCode("allium.config.undefinedReference")
    assert(
      problems.exists {
        case Problem.SpecDiagnostic(d) => d.code.contains(code)
        case _                         => false
      },
      problems,
    )
    assertEquals(gate(root).copy(fatalCodes = Set.empty).lint.orThrow, Nil)
  }

  repo.test("each spec is planned once per gate") { root =>
    val g = gate(root)
    val first = g.run(Nil).orThrow
    assertEquals(g.lint.orThrow, Nil)
    Files.delete(root.resolve("specs/001-orders.allium"))
    // Memoized: the spec is gone, the plan is not.
    assertEquals(g.run(Nil).orThrow, first)
    assert(g.copy(specOrder = SpecOrder.any).run(Nil).isLeft)
    assert(gate(root).run(Nil).isLeft)
  }

  repo.test("a spec in a subdirectory is a problem of run and lint; it is not planned") { root =>
    write(root, "specs/nested/002-hidden.allium", Recorded.orders.text)
    val result = run(root)
    assertEquals(result.reports.map(_.spec.value), List("001-orders"))
    val nested = Problem.NestedSpec(Paths.get("specs", "nested", "002-hidden.allium"), "specs/<spec>.allium")
    assert(result.problems.contains(nested), result.summary)
    assert(gate(root).lint.orThrow.contains(nested))
  }

  private val perDirectory = Layout(specsDir = Paths.get("features"), specFiles = SpecFiles.PerDirectory)

  repo.test("with a directory per spec, the specs are `<spec>/<spec>.allium`; another file is a problem") { root =>
    write(root, "features/001-orders/001-orders.allium", Recorded.orders.text)
    write(root, "features/001-orders/002-hidden.allium", Recorded.orders.text)
    write(root, "features/003-top.allium", Recorded.orders.text)
    val g = gate(root).copy(layout = perDirectory)
    val result = g.run(Nil).orThrow
    assertEquals(result.reports.map(_.spec), List(name))
    val nested: List[Problem] = List(
      Problem.NestedSpec(Paths.get("features", "001-orders", "002-hidden.allium"), perDirectory.specPattern),
      Problem.NestedSpec(Paths.get("features", "003-top.allium"), perDirectory.specPattern),
    )
    assertEquals(result.problems.filter(_.isInstanceOf[Problem.NestedSpec]), nested)
    assert(
      shown(result.problems.diff(nested)).forall(_.startsWith("features/001-orders/001-orders.allium: ")),
      result.summary,
    )
    assertEquals(g.lint.orThrow, nested)
  }

  repo.test("without a spec in its place, the error names the misplaced files") { root =>
    def message(layout: Layout): String = gate(root).copy(layout = layout).lint.left.toOption.fold("")(_.getMessage)
    write(root, "features/001-orders/001-order.allium", Recorded.orders.text)
    assertEquals(
      message(perDirectory),
      """features: no .allium spec
        |features/001-orders/001-order.allium: not planned: a spec file is features/<spec>/<spec>.allium; move or rename it""".stripMargin,
    )
    assertEquals(
      message(perDirectory.copy(specFiles = SpecFiles.Flat)),
      """features: no .allium spec
        |features/001-orders/001-order.allium: not planned: a spec file is features/<spec>.allium; move or rename it""".stripMargin,
    )
  }

  repo.test("with a directory per spec, a bad spec name is an error with its reason") { root =>
    write(root, "features/001-orders/.allium", Recorded.orders.text)
    assertEquals(
      gate(root).copy(layout = perDirectory).run(Nil),
      Left(
        ObligationGateError.BadSpecName(Paths.get("features", "001-orders", ".allium"), "a spec name is not empty"),
      ),
    )
  }

  // The empty root is the working directory: the specs are in a temporary directory in it.
  FunFixture[Path](
    _ => Files.createTempDirectory(Paths.get(""), "allium-gate"),
    dir => {
      val paths = Files.walk(dir)
      try paths.iterator.asScala.toList.reverse.foreach(Files.deleteIfExists(_))
      finally paths.close()
    },
  ).test("the specs are found with the empty root and a specs directory that starts with `./`") { dir =>
    write(dir, "flat/001-orders.allium", Recorded.orders.text)
    write(dir, "own/001-orders/001-orders.allium", Recorded.orders.text)
    val here = Paths.get(".").resolve(dir)
    List(
      Layout(specsDir = here.resolve("flat")),
      Layout(specsDir = here.resolve("own"), specFiles = SpecFiles.PerDirectory),
    ).foreach { layout =>
      val result = gate(Paths.get("")).copy(layout = layout).run(Nil).orThrow
      assertEquals(result.reports.map(_.spec), List(name))
    }
  }

  repo.test("the root is the nearest directory up that has the specs directory") { root =>
    val module = root.resolve("app").resolve("module")
    Files.createDirectories(module)
    assertEquals(ObligationGate.findRoot(module), Right(root.toAbsolutePath.normalize))
    assert(
      ObligationGate
        .findRoot(module, Layout(specsDir = Paths.get("nowhere")))
        .left
        .exists(_.isInstanceOf[ObligationGateError.RootNotFound]),
    )
  }

  repo.test("lint problems are sorted by file") { root =>
    Recorded.install(root, Recorded.uses)
    Recorded.install(root, Recorded.broken)
    val files = gate(root).lint.orThrow.flatMap(_.location).map(_.show)
    assert(files.exists(_.startsWith("specs/002-broken.allium")) && files.exists(_.startsWith("specs/002-uses")), files)
    assertEquals(files, files.sorted)
  }

}
