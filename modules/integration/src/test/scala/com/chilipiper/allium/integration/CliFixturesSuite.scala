package com.chilipiper.allium.integration

import com.chilipiper.allium.circe.CliFixtures
import com.chilipiper.allium.cli.TestCli

import java.nio.file.Files

/** The output recorded for allium-circe's tests is what the pinned CLI prints, as the decoders see it. */
class CliFixturesSuite extends munit.FunSuite {

  CliFixtures.all.foreach { fixture =>
    test(s"the recorded `allium ${fixture.args.mkString(" ")}` (${fixture.name}) matches the pinned CLI") {
      val dir = Files.createTempDirectory(s"allium-${fixture.name}")
      fixture.specs.foreach { path =>
        val file = dir.resolve(path)
        Files.createDirectories(file.getParent)
        Files.writeString(file, fixture.spec(path))
      }
      val actual = TestCli.cli.run(dir, fixture.args: _*).fold(e => fail(e.getMessage, e), identity)
      assertEquals(actual.exitCode, fixture.exitCode, actual.stderr)
      val decoded = CliFixtures.decode(fixture.command, actual)
      assert(decoded.isRight, decoded)
      assertEquals(decoded, fixture.decoded)
    }
  }
}
