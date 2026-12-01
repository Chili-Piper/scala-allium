package com.chilipiper.allium.scalacheck

import org.scalacheck.Test
import org.scalacheck.util.Pretty

/** A property that did not pass: its name and the ScalaCheck result (counterexample, labels). */
final case class PropertyFailed(name: String, result: Test.Result)
    extends Exception(s"$name: ${Pretty.pretty(result, Pretty.Params(1))}")
