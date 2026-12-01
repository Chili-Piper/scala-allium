package com.chilipiper.allium.model

/** A byte range `[start, end)` of a spec file, as the `allium` CLI reports it. */
final case class Span(start: Int, end: Int) {
  require(0 <= start && start <= end, s"a span has 0 <= start <= end: [$start, $end)")
}

object Span {
  def parse(start: Int, end: Int): Either[String, Span] =
    if (0 <= start && start <= end) Right(Span(start, end)) else Left(s"a span has 0 <= start <= end: [$start, $end)")
}
