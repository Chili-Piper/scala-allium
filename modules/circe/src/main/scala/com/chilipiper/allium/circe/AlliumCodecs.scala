package com.chilipiper.allium.circe

import com.chilipiper.allium.model._
import io.circe.{ACursor, Decoder, DecodingFailure, HCursor, Json}

import java.nio.file.Paths
import scala.util.Try

/** Decoders for the JSON that the `allium` CLI prints. They read only the fields this library models and ignore the
  * rest, so a newer CLI that adds fields still decodes.
  */
object AlliumCodecs {

  implicit val spanDecoder: Decoder[Span] =
    (c: HCursor) =>
      for {
        start <- c.get[Int]("start")
        end <- c.get[Int]("end")
        span <- Span.parse(start, end).left.map(DecodingFailure(_, c.history))
      } yield span

  implicit val severityDecoder: Decoder[Severity] = Decoder.decodeString.map(Severity.parse)

  /** `{"file": …, "line": …, "col": …}`: `allium check` and `allium plan` always print all three. */
  implicit val locationDecoder: Decoder[SourceLocation.File] =
    (c: HCursor) =>
      for {
        file <- c.get[String]("file")
        path <- Try(Paths.get(file)).toEither.left.map(e => DecodingFailure(s"not a path: $file: $e", c.history))
        line <- c.get[Int]("line")
        column <- c.get[Int]("col")
      } yield SourceLocation.File(path, Some(line), Some(column))

  /** `location` from `allium check` and `allium plan`, `span` from `allium parse`. */
  implicit val diagnosticDecoder: Decoder[Diagnostic] =
    (c: HCursor) =>
      for {
        code <- c.get[Option[String]]("code").map(_.map(DiagnosticCode(_)))
        severity <- c.get[Severity]("severity")
        message <- c.get[String]("message")
        location <- c.get[Option[SourceLocation.File]]("location")
        span <- c.get[Option[Span]]("span")
        position <- location
          .map(Position.At(_))
          .orElse(span.map(Position.In(_)))
          .toRight(DecodingFailure("a diagnostic has a location or a span", c.history))
      } yield Diagnostic(code, severity, message, position)

  implicit val obligationIdDecoder: Decoder[ObligationId] =
    Decoder.decodeString.emap(ObligationId.parse)

  /** A `source_span` with a missing `start` or `end` is no span. */
  private val optionalSpan: Decoder[Option[Span]] =
    (c: HCursor) =>
      for {
        start <- c.get[Option[Int]]("start")
        end <- c.get[Option[Int]]("end")
        span <- start.zip(end) match {
          case Some((s, e)) => Span.parse(s, e).map(Some(_)).left.map(DecodingFailure(_, c.history))
          case None         => Right(None)
        }
      } yield span

  implicit val obligationDecoder: Decoder[Obligation] =
    (c: HCursor) =>
      for {
        id <- c.get[ObligationId]("id")
        category <- c.get[String]("category").map(ObligationCategory(_))
        description <- c.get[String]("description")
        construct <- c.get[String]("source_construct").map(ConstructName(_))
        span <- c.downField("source_span").success.fold[Decoder.Result[Option[Span]]](Right(None))(optionalSpan(_))
        expression <- c.get[Option[String]]("expression")
      } yield Obligation(id, category, description, construct, span, expression)

  private def diagnostics(c: HCursor): Decoder.Result[List[Diagnostic]] =
    c.get[Option[List[Diagnostic]]]("diagnostics").map(_.getOrElse(Nil))

  /** `allium plan <spec>`. */
  implicit val testPlanDecoder: Decoder[TestPlan] =
    (c: HCursor) =>
      for {
        version <- c.get[Option[Int]]("version")
        obligations <- c.get[List[Obligation]]("obligations")
        ds <- diagnostics(c)
      } yield TestPlan(version, obligations, ds)

  /** One object of `allium check <specs>`: it prints one per spec file. */
  implicit val checkReportDecoder: Decoder[CheckReport] =
    (c: HCursor) =>
      for {
        file <- c.get[String]("spec_file")
        path <- Try(Paths.get(file)).toEither.left.map(e => DecodingFailure(s"not a path: $file: $e", c.history))
        ds <- diagnostics(c)
      } yield CheckReport(path, ds)

  private val blockKind: String => BlockKind = {
    case "Entity"         => BlockKind.Entity
    case "ExternalEntity" => BlockKind.ExternalEntity
    case "Value"          => BlockKind.Value
    case "Enum"           => BlockKind.Enum
    case "Given"          => BlockKind.Given
    case "Config"         => BlockKind.Config
    case "Rule"           => BlockKind.Rule
    case "Surface"        => BlockKind.Surface
    case "Actor"          => BlockKind.Actor
    case "Contract"       => BlockKind.Contract
    case "Invariant"      => BlockKind.Invariant
    case other            => BlockKind.Other(other)
  }

  private val annotationKind: String => AnnotationKind = {
    case "Invariant" => AnnotationKind.Invariant
    case "Guidance"  => AnnotationKind.Guidance
    case "Guarantee" => AnnotationKind.Guarantee
    case other       => AnnotationKind.Other(other)
  }

  /** A `{"name": …}` object; absent or `null` (a `config` block has no name) is no name. */
  private def name(c: ACursor): Decoder.Result[Option[String]] =
    c.success.filterNot(_.value.isNull).fold[Decoder.Result[Option[String]]](Right(None))(_.get[Option[String]]("name"))

  private def required(c: ACursor, what: String): Decoder.Result[String] =
    name(c).flatMap(_.toRight(DecodingFailure(s"$what has no name", c.history)))

  /** The text of a `{"parts": [{"Text": …}, …]}` string literal, without interpolations. */
  private def text(c: ACursor): Decoder.Result[String] =
    c.get[List[Json]]("parts").map(_.flatMap(_.hcursor.get[String]("Text").toOption).mkString)

  /** `{"Clause": …}`, `{"Assignment": …}`, `{"Annotation": …}`, … */
  private val blockItemDecoder: Decoder[BlockItem] =
    (c: HCursor) => {
      val kind = c.downField("kind")
      kind.keys.flatMap(_.headOption) match {
        case Some("Assignment") =>
          val a = kind.downField("Assignment")
          for {
            n <- required(a.downField("name"), "an assignment")
            span <- c.get[Span]("span")
          } yield BlockItem.Assignment(n, span)
        case Some("Clause") =>
          for {
            keyword <- kind.downField("Clause").get[String]("keyword")
            span <- c.get[Span]("span")
          } yield BlockItem.Clause(keyword, span)
        case Some("Annotation") =>
          val a = kind.downField("Annotation")
          for {
            k <- a.get[String]("kind")
            n <- name(a.downField("name"))
            body <- a.get[Option[List[String]]]("body")
            span <- a.get[Span]("span")
          } yield BlockItem.Annotation(
            Annotation(annotationKind(k), n.map(ConstructName(_)), body.getOrElse(Nil), span),
          )
        case Some(other) => Right(BlockItem.Other(other))
        case None        => Left(DecodingFailure("expected a block item", c.history))
      }
    }

  /** One element of `module.declarations`: `{"Block": …}`, `{"Use": …}`, … */
  private val declarationDecoder: Decoder[Declaration] =
    (c: HCursor) =>
      c.keys.flatMap(_.headOption) match {
        case Some(key) =>
          val d = c.downField(key)
          key match {
            case "Block" =>
              for {
                kind <- d.get[String]("kind")
                n <- name(d.downField("name"))
                span <- d.get[Span]("span")
                items <- d.get[Option[List[BlockItem]]]("items")(
                  Decoder.decodeOption(Decoder.decodeList(blockItemDecoder)),
                )
              } yield Declaration.Block(blockKind(kind), n.map(ConstructName(_)), items.getOrElse(Nil), span)
            case "Use" =>
              for {
                path <- text(d.downField("path"))
                alias <- name(d.downField("alias"))
                span <- d.get[Span]("span")
              } yield Declaration.Use(path, alias, span)
            case "Default" =>
              for {
                n <- required(d.downField("name"), "a default")
                span <- d.get[Span]("span")
              } yield Declaration.Default(n, span)
            case "Variant" =>
              for {
                n <- required(d.downField("name"), "a variant")
                span <- d.get[Span]("span")
              } yield Declaration.Variant(ConstructName(n), span)
            case "Deferred"     => d.get[Span]("span").map(Declaration.Deferred(_))
            case "OpenQuestion" =>
              for {
                t <- text(d.downField("text"))
                span <- d.get[Span]("span")
              } yield Declaration.OpenQuestion(t, span)
            case "Invariant" =>
              for {
                n <- required(d.downField("name"), "an invariant")
                span <- d.get[Span]("span")
              } yield Declaration.Invariant(ConstructName(n), span)
            case other => Right(Declaration.Other(other))
          }
        case None => Left(DecodingFailure("expected a declaration object", c.history))
      }

  /** Every `alias/config.param` in `json`: a `MemberAccess` on the `QualifiedName` `alias/config`. */
  private def configReferences(json: Json): List[ConfigReference] = {
    def all(j: Json): List[Json] =
      j.fold(
        Nil,
        _ => Nil,
        _ => Nil,
        _ => Nil,
        _.toList.flatMap(all),
        o => o("MemberAccess").toList ++ o.values.toList.flatMap(all),
      )
    all(json).flatMap { m =>
      val c = m.hcursor
      val obj = c.downField("object").downField("QualifiedName")
      for {
        alias <- obj.get[Option[String]]("qualifier").toOption.flatten
        if obj.get[String]("name").toOption.contains("config")
        param <- c.downField("field").get[String]("name").toOption
        span <- c.get[Span]("span").toOption
      } yield ConfigReference(alias, param, span)
    }
  }

  /** `allium parse <spec>`: `module` is required, so the output of another command does not decode. */
  implicit val parseResultDecoder: Decoder[ParseResult] =
    (c: HCursor) => {
      val module = c.downField("module")
      for {
        json <- module.as[Json]
        version <- module.get[Option[Int]]("version")
        declarations <- module.get[List[Declaration]]("declarations")(Decoder.decodeList(declarationDecoder))
        ds <- diagnostics(c)
      } yield ParseResult(Module(version, declarations, configReferences(json)), ds)
    }

}
