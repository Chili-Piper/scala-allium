package com.chilipiper.allium.model

/** What lets the gate find a test by obligation id (upstream calls it a marker): a tag `<prefix><id>` on a test, for
  * example `obligation:rule-success.R`.
  *
  * @param prefix
  *   the tag prefix of the test framework: [[Marker.DefaultPrefix]], `@` before it on a Gherkin scenario
  */
final case class Marker(spec: SpecName, id: ObligationId, prefix: String, location: SourceLocation) {

  /** The tag as written. */
  def label: String = prefix + id
  def show: String = s"${location.show}: $label"
}

object Marker {

  /** The tag prefix of a test: `obligation:<id>`. */
  val DefaultPrefix: String = "obligation:"
}
