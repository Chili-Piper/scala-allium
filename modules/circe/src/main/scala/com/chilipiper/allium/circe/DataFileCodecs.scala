package com.chilipiper.allium.circe

import com.chilipiper.allium.model._
import io.circe.{ACursor, Decoder, DecodingFailure, HCursor}

/** Decoders for the data files of the coverage gate. People write these files by hand, so an unknown field is an error:
  * a misspelled `categroy` must not turn an entry into a different one.
  */
object DataFileCodecs {

  private def only(c: HCursor, allowed: Set[String]): Decoder.Result[Unit] =
    c.keys.map(_.filterNot(allowed).toList).getOrElse(Nil) match {
      case Nil     => Right(())
      case unknown =>
        Left(
          DecodingFailure(s"unknown fields ${unknown.mkString(", ")}; expected ${allowed.mkString(", ")}", c.history),
        )
    }

  private def spec(c: ACursor): Decoder.Result[SpecName] =
    c.as[String].flatMap(SpecName.parse(_).left.map(DecodingFailure(_, c.history)))

  private def id(c: ACursor): Decoder.Result[ObligationId] =
    c.as[String].flatMap(ObligationId.parse(_).left.map(DecodingFailure(_, c.history)))

  private def construct(c: ACursor): Decoder.Result[ConstructName] =
    c.as[String].flatMap { s =>
      if (s.nonEmpty) Right(ConstructName(s)) else Left(DecodingFailure("a construct is not empty", c.history))
    }

  private def reason(c: HCursor): Decoder.Result[String] =
    c.get[String]("reason").flatMap { r =>
      if (r.trim.nonEmpty) Right(r) else Left(DecodingFailure("a reason is not empty", c.history))
    }

  /** The category as `allium plan` prints it (`config_default`). The id prefix (`config-default`) is refused. */
  private def category(c: ACursor): Decoder.Result[ObligationCategory] =
    c.as[String].flatMap { s =>
      if (s.isEmpty) Left(DecodingFailure("a category is not empty", c.history))
      else if (s.contains('-'))
        Left(
          DecodingFailure(
            s"category $s: write the category as `allium plan` prints it, ${s.replace('-', '_')}",
            c.history,
          ),
        )
      else Right(ObligationCategory(s))
    }

  /** `{"spec": "001-a", "obligation": "value-equality.V", "reason": "…"}`, or `{"spec"?: …, "category":
    * "config_default", "reason": "…"}`. Without `spec`, a category applies to every spec; an obligation always needs a
    * spec.
    */
  implicit val outOfScopeDecoder: Decoder[OutOfScope] =
    (c: HCursor) =>
      for {
        _ <- only(c, Set("spec", "obligation", "category", "reason"))
        r <- reason(c)
        s <- c.downField("spec").success.fold[Decoder.Result[Option[SpecName]]](Right(None))(x => spec(x).map(Some(_)))
        hasObligation = c.downField("obligation").succeeded
        hasCategory = c.downField("category").succeeded
        entry <- (s, hasObligation, hasCategory) match {
          case (Some(sp), true, false) => id(c.downField("obligation")).map(OutOfScope.ForObligation(sp, _, r))
          case (None, true, false)     => Left(DecodingFailure("an obligation needs a spec", c.history))
          case (_, false, true)        => category(c.downField("category")).map(OutOfScope.ForCategory(s, _, r))
          case _ => Left(DecodingFailure("expected exactly one of obligation, category", c.history))
        }
      } yield entry

  private val constructRefDecoder: Decoder[ConstructRef] =
    (c: HCursor) =>
      for {
        _ <- only(c, Set("spec", "construct"))
        s <- spec(c.downField("spec"))
        n <- construct(c.downField("construct"))
      } yield ConstructRef(s, n)

  /** `{"spec": "001-a", "construct": "Old", "by": [{"spec": "002-b", "construct": "New"}]}`; `by` is not empty. */
  implicit val supersessionDecoder: Decoder[Supersession] =
    (c: HCursor) =>
      for {
        _ <- only(c, Set("spec", "construct", "by"))
        s <- spec(c.downField("spec"))
        n <- construct(c.downField("construct"))
        by <- c.get[List[ConstructRef]]("by")(Decoder.decodeList(constructRefDecoder))
        nonEmpty <- by match {
          case head :: tail => Right(::(head, tail))
          case Nil          => Left(DecodingFailure("`by` names no superseding rule", c.history))
        }
      } yield Supersession(ConstructRef(s, n), nonEmpty)

  /** `{"spec": "001-a", "obligation": "surface-guarantee.S.G", "reason": "…"}`: a known gap. */
  implicit val pendingDecoder: Decoder[Pending] =
    (c: HCursor) =>
      for {
        _ <- only(c, Set("spec", "obligation", "reason"))
        s <- spec(c.downField("spec"))
        o <- id(c.downField("obligation"))
        r <- reason(c)
      } yield Pending(s, o, r)

}
