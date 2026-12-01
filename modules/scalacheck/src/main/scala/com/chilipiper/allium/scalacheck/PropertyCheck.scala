package com.chilipiper.allium.scalacheck

import org.scalacheck.{Prop, Test}

/** Runs a ScalaCheck property anywhere: in a Cucumber step ("for any …"), a ScalaTest or munit test. The verdict is a
  * value; the caller decides how to fail.
  *
  * {{{
  * Then("""it is a Super Admin's, an ordinary user's, or manages at least one workspace""") { () =>
  *   PropertyCheck.run("WorkspaceManagerGrantsHaveWorkspaces", prop).orThrow
  * }
  * }}}
  */
object PropertyCheck {

  /** Cases per property when the caller does not say: in memory, many cases are cheap. */
  val DefaultMinSuccessfulTests: Int = 500

  /** `Right(())` when the property passed, else `Left` with the name, the counterexample and its labels. */
  def run(
      name: String,
      prop: Prop,
      minSuccessfulTests: Int = DefaultMinSuccessfulTests,
  ): Either[PropertyFailed, Unit] = {
    val result = Test.check(Test.Parameters.default.withMinSuccessfulTests(minSuccessfulTests), prop)
    Either.cond(result.passed, (), PropertyFailed(name, result))
  }

}
