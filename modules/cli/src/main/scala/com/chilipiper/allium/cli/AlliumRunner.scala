package com.chilipiper.allium.cli

import com.chilipiper.allium.model.{CheckOutput, ParseOutput, PlanOutput}

import java.nio.file.Path

/** The `allium` commands that the gate runs. [[AlliumCli]] runs the real binary; a test can answer from recorded
  * output. Paths are relative to `root`, or absolute under it.
  */
trait AlliumRunner {

  /** `allium check <specs>`: one JSON object per spec file. */
  def check(root: Path, specs: List[Path]): Either[AlliumCliError, CheckOutput]

  /** `allium plan <spec>`: the obligations of one spec. */
  def plan(root: Path, spec: Path): Either[AlliumCliError, PlanOutput]

  /** `allium parse <spec>`: the AST of one spec. */
  def parse(root: Path, spec: Path): Either[AlliumCliError, ParseOutput]
}
