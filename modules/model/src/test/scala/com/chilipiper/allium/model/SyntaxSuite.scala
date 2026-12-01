package com.chilipiper.allium.model

import com.chilipiper.allium.model.syntax._

class SyntaxSuite extends munit.FunSuite {

  test("orThrow returns the value of a Right") {
    val right: Either[IllegalStateException, Int] = Right(1)
    assertEquals(right.orThrow, 1)
  }

  test("orThrow throws the error of a Left itself") {
    val error = new IllegalStateException("boom")
    val left: Either[IllegalStateException, Int] = Left(error)
    val thrown = intercept[IllegalStateException](left.orThrow)
    assert(thrown eq error)
  }

}
