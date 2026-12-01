package com.chilipiper.allium.model

/** One run of the `allium` CLI: its arguments (without the binary), exit code, stdout and stderr. */
final case class CliResult(args: List[String], exitCode: Int, stdout: String, stderr: String)

/** The run of `allium plan <spec>`. allium-cli makes it, `AlliumJson.plan` (allium-circe) decodes it. */
final case class PlanOutput(result: CliResult)

/** The run of `allium parse <spec>`. `AlliumCli.parse` makes it, `AlliumJson.parse` decodes it. */
final case class ParseOutput(result: CliResult)

/** The run of `allium check <specs>`. `AlliumCli.check` makes it, `AlliumJson.check` decodes it. */
final case class CheckOutput(result: CliResult)
