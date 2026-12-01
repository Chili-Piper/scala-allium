package com.chilipiper.allium.gate

import com.chilipiper.allium.circe.AlliumJsonError
import com.chilipiper.allium.cli.{AlliumCli, AlliumCliError, TestCli}
import com.chilipiper.allium.coverage._
import com.chilipiper.allium.model._
import com.chilipiper.allium.model.syntax._

import java.nio.file.{Files, Path, Paths}
import scala.jdk.CollectionConverters._

/** The gate with the pinned CLI on small repositories in a temporary directory. */
class ObligationGateSuite extends munit.FunSuite {

  private val spec =
    """-- allium: 3
      |
      |entity Order {
      |    status: open | placed
      |}
      |
      |rule PlaceOrder {
      |    when: Place(order)
      |    requires: order.status = open
      |    ensures: order.status = placed
      |}
      |
      |surface Checkout {
      |    facing order: Order
      |    @guarantee OneOrderPerPlacement
      |        -- placing twice creates one order
      |}
      |""".stripMargin

  private val name = SpecName("001-orders")

  private val repo: FunFixture[Path] = FunFixture(
    _ => {
      val root = Files.createTempDirectory("allium-gate")
      write(root, "specs/001-orders.allium", spec)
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

  private def gate(root: Path): ObligationGate = ObligationGate(TestCli.cli, root)

  private def run(root: Path, tags: List[Tag] = Nil, problems: List[Problem] = Nil): Reconciliation =
    gate(root).run(tags, problems).orThrow

  private def tag(id: String): Tag = Tag(name, ObligationId(id), s"obligation:$id", SourceLocation.Test("Suite", id))

  private def ids(r: Reconciliation): List[String] = r.reports.flatMap(_.obligations.map(_.obligation.id.value))

  private def shown(ps: List[Problem]): List[String] = ps.map(_.show)

  repo.test("without tags every obligation is missing; with them the gate is clean") { root =>
    val bare = run(root)
    assert(ids(bare).contains("rule-success.PlaceOrder"), ids(bare))
    // From `allium parse`, not `allium plan`.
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
      """[{ "category": "entity-fields", "reason": "case class" }]""",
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
    assertEquals(gate(root).exclusions.orThrow.pending.map(_.obligation.value), List("rule-success.PlaceOrder"))
    assertEquals(pending.reports.head.pending, 1)
    assert(pending.summary.startsWith("features/x.feature: bad\n001-orders: "), pending.summary)
  }

  repo.test("the specs directory comes from the layout") { root =>
    Files.move(root.resolve("specs"), root.resolve("allium"))
    assert(gate(root).run(Nil).left.exists(_.getMessage.startsWith("specs: no .allium spec in ")))
    val result = gate(root).copy(layout = Layout(specsDir = Paths.get("allium"))).run(Nil).orThrow
    assert(
      result.problems.nonEmpty && shown(result.problems).forall(_.startsWith("allium/001-orders.allium: ")),
      result,
    )
  }

  repo.test("an invalid data file is an error that names it") { root =>
    write(root, "specs/plan/superseded.json", """[{ "spec": "001-orders" }]""")
    val error = gate(root).run(Nil).swap.getOrElse(fail("expected an error"))
    assert(error.getMessage.startsWith("specs/plan/superseded.json: "), error.getMessage)
    assert(error.getCause.isInstanceOf[AlliumJsonError], error.getCause)
  }

  repo.test("an error diagnostic of a spec is a problem; a directory named like a spec is not a spec") { root =>
    write(root, "specs/002-broken.allium", "-- allium: 3\n\ngarbage {{{\n")
    Files.createDirectory(root.resolve("specs/003-dir.allium"))
    val result = run(root)
    assertEquals(result.reports.map(_.spec.value), List("001-orders", "002-broken"))
    assert(
      result.problems.exists {
        case Problem.SpecDiagnostic(Some(SourceLocation.File(file, _)), d) =>
          file == Paths.get("specs", "002-broken.allium") && d.isError
        case _ => false
      },
      result.summary,
    )
  }

  repo.test("a CLI that prints nothing is an error that names the spec") { root =>
    assume(!sys.props("os.name").toLowerCase.contains("windows"), "the fake CLI is a shell script")
    val script = root.resolve("fake-allium")
    Files.writeString(script, "#!/bin/sh\nexit 3\n")
    assert(script.toFile.setExecutable(true))
    val cli = AlliumCli.at(script).orThrow
    val error = ObligationGate(cli, root).run(Nil).swap.getOrElse(fail("expected an error"))
    assert(error.getMessage.startsWith("specs/001-orders.allium: allium parse: "), error.getMessage)
    assert(error.getCause.isInstanceOf[AlliumCliError.CommandFailed], error.getCause)
  }

  repo.test("lint: a clean spec has no problems") { root =>
    assertEquals(gate(root).lint.orThrow, Nil)
  }

  repo.test("lint: undeclared config references and error diagnostics, by spec") { root =>
    write(
      root,
      "specs/002-uses.allium",
      """-- allium: 3
        |use "./001-orders.allium" as orders
        |
        |rule Ship {
        |    when: Ship(order)
        |    requires: order.items = orders/config.max_items
        |    ensures: Done()
        |}
        |""".stripMargin,
    )
    val problems = gate(root).lint.orThrow
    assert(
      shown(problems).contains(
        "specs/002-uses.allium: orders/config.max_items is not declared in the config block of specs/001-orders.allium",
      ),
      problems,
    )

    write(root, "specs/003-broken.allium", "-- allium: 3\n\ngarbage {{{\n")
    val broken = gate(root).lint.orThrow
    assert(shown(broken).exists(_.startsWith("specs/003-broken.allium:")), broken)
  }

  repo.test("lint: a warning fails only with a fatal code") { root =>
    write(
      root,
      "specs/002-config.allium",
      """-- allium: 3
        |
        |rule Ship {
        |    when: Ship(order)
        |    requires: order.items = config.max_items
        |    ensures: Done()
        |}
        |""".stripMargin,
    )
    val problems = gate(root).lint.orThrow
    val code = DiagnosticCode("allium.config.undefinedReference")
    assert(
      problems.exists {
        case Problem.SpecDiagnostic(_, d) => d.code.contains(code)
        case _                            => false
      },
      problems,
    )
    assertEquals(gate(root).copy(fatalCodes = Set.empty).lint.orThrow, Nil)
  }

  repo.test("each spec is planned and parsed once per gate") { root =>
    val g = gate(root)
    val first = g.run(Nil).orThrow
    assertEquals(g.lint.orThrow, Nil)
    Files.delete(root.resolve("specs/001-orders.allium"))
    // Memoized: the spec is gone, the plan is not.
    assertEquals(g.run(Nil).orThrow, first)
    assert(g.copy(specOrder = SpecOrder.any).run(Nil).isLeft)
    assert(gate(root).run(Nil).isLeft)
  }

}
