package com.chilipiper.allium.circe

import com.chilipiper.allium.cli.{AlliumCli, CheckOutput, ParseOutput, PlanOutput}
import com.chilipiper.allium.model.{CheckReport, OutOfScope, Outline, Pending, Plan, Supersession}
import io.circe.jawn.CirceSupportParser
import io.circe.{Decoder, Json}
import org.typelevel.jawn.AsyncParser

import AlliumCodecs._

/** Reads the output of the `allium` CLI and the data files. */
object AlliumJson {

  /** `allium plan <spec>`. */
  def plan(output: PlanOutput): Either[AlliumJsonError, Plan] = cli(output.result)(single(_).flatMap(decode[Plan]))

  /** `allium parse <spec>`. */
  def parse(output: ParseOutput): Either[AlliumJsonError, Outline] =
    cli(output.result)(single(_).flatMap(decode[Outline]))

  /** `allium check <specs>`: one report per spec file. */
  def check(output: CheckOutput): Either[AlliumJsonError, List[CheckReport]] =
    cli(output.result)(values(_).flatMap(traverse(_)(decode[CheckReport])))

  /** The `allium parse` AST, for the lint. */
  private[allium] def ast(output: ParseOutput): Either[AlliumJsonError, Json] = cli(output.result)(single)

  /** An out-of-scope file: a JSON array of entries (see [[DataFileCodecs]]). */
  def outOfScope(text: String): Either[AlliumJsonError, List[OutOfScope]] =
    dataFile(text)(Decoder.decodeList(DataFileCodecs.outOfScopeDecoder))

  /** A superseded file: a JSON array of entries (see [[DataFileCodecs]]). */
  def superseded(text: String): Either[AlliumJsonError, List[Supersession]] =
    dataFile(text)(Decoder.decodeList(DataFileCodecs.supersessionDecoder))

  /** A pending file (known gaps): a JSON array of entries (see [[DataFileCodecs]]). */
  def pending(text: String): Either[AlliumJsonError, List[Pending]] =
    dataFile(text)(Decoder.decodeList(DataFileCodecs.pendingDecoder))

  /** A failure: its reason and its cause. */
  private type Failure = (String, Throwable)

  private def cli[A](result: AlliumCli.Result)(read: String => Either[Failure, A]): Either[AlliumJsonError, A] =
    read(result.stdout).left.map { case (reason, cause) => AlliumJsonError.BadCliOutput(result, reason, Some(cause)) }

  private def dataFile[A](text: String)(decoder: Decoder[A]): Either[AlliumJsonError, A] =
    single(text).flatMap(decode(_)(decoder)).left.map { case (reason, cause) =>
      AlliumJsonError.BadDataFile(reason, Some(cause))
    }

  /** Every JSON value of `text`. `allium check` prints one object per spec file; the other commands print one. */
  private def values(text: String): Either[Failure, List[Json]] = {
    val parser = CirceSupportParser.async(AsyncParser.ValueStream)
    (for {
      a <- parser.absorb(text)(CirceSupportParser.facade)
      b <- parser.finish()(CirceSupportParser.facade)
    } yield (a ++ b).toList).left.map(e => (e.getMessage, e))
  }

  private def single(text: String): Either[Failure, Json] =
    values(text).flatMap {
      case one :: Nil => Right(one)
      case other      =>
        val e = new IllegalArgumentException(s"expected one JSON value, got ${other.size}")
        Left((e.getMessage, e))
    }

  private def decode[A](json: Json)(implicit d: Decoder[A]): Either[Failure, A] =
    json.as[A].left.map(e => (e.getMessage, e))

  private def traverse[A, B](as: List[A])(f: A => Either[Failure, B]): Either[Failure, List[B]] =
    as.foldRight[Either[Failure, List[B]]](Right(Nil))((a, acc) => f(a).flatMap(b => acc.map(b :: _)))

}
