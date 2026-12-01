package com.chilipiper.allium.model

/** The output of `allium parse` for one spec (upstream `ParseResult`). It keeps the declarations, their names, kinds,
  * annotations and spans, and the `alias/config.param` references; not the expressions.
  */
final case class ParseResult(module: Module, diagnostics: List[Diagnostic])

/** A parsed spec (upstream `Module`).
  *
  * @param version
  *   from `-- allium: N`
  * @param configReferences
  *   every `alias/config.param` in the spec
  */
final case class Module(
    version: Option[Int],
    declarations: List[Declaration],
    configReferences: List[ConfigReference],
) {

  /** The parameters of the spec's `config` blocks. */
  def configParams: Set[String] =
    declarations.flatMap {
      case Declaration.Block(BlockKind.Config, _, items, _) =>
        items.collect {
          case BlockItem.Assignment(name, _) => name
          case BlockItem.Clause(keyword, _)  => keyword
        }
      case _ => Nil
    }.toSet

  /** The `use` declarations with an alias. */
  def uses: List[Declaration.Use] = declarations.collect { case u: Declaration.Use => u }
}

/** `alias/config.param`. */
final case class ConfigReference(alias: String, param: String, span: Span)

/** A top-level declaration (upstream `Decl`). */
sealed trait Declaration extends Product with Serializable

object Declaration {

  /** `use "path" as alias` */
  final case class Use(path: String, alias: Option[String], span: Span) extends Declaration

  /** `entity User { … }`, `config { … }`, … `name` is `None` for `given` and local `config` blocks. */
  final case class Block(kind: BlockKind, name: Option[ConstructName], items: List[BlockItem], span: Span)
      extends Declaration {
    def annotations: List[Annotation] = items.collect { case BlockItem.Annotation(a) => a }
  }

  /** `default [Type] name = value` */
  final case class Default(name: String, span: Span) extends Declaration

  /** `variant Name : Type { … }` */
  final case class Variant(name: ConstructName, span: Span) extends Declaration

  /** `deferred Name.field` */
  final case class Deferred(span: Span) extends Declaration

  /** `open question "text"` */
  final case class OpenQuestion(text: String, span: Span) extends Declaration

  /** `invariant Name { expr }` */
  final case class Invariant(name: ConstructName, span: Span) extends Declaration

  /** A declaration this library does not know, by its JSON key. */
  final case class Other(key: String) extends Declaration
}

/** Upstream `BlockKind`. */
sealed trait BlockKind extends Product with Serializable

object BlockKind {
  case object Entity extends BlockKind
  case object ExternalEntity extends BlockKind
  case object Value extends BlockKind
  case object Enum extends BlockKind
  case object Given extends BlockKind
  case object Config extends BlockKind
  case object Rule extends BlockKind
  case object Surface extends BlockKind
  case object Actor extends BlockKind
  case object Contract extends BlockKind
  case object Invariant extends BlockKind

  /** A kind this library does not know, as printed by the CLI. */
  final case class Other(value: String) extends BlockKind
}

/** An item of a block (upstream `BlockItemKind`), as far as this library reads it. */
sealed trait BlockItem extends Product with Serializable

object BlockItem {

  /** `name: value`: a field, relationship, derived value, config parameter. */
  final case class Assignment(name: String, span: Span) extends BlockItem

  /** `keyword: value`: `when:`, `requires:`, …; also a config parameter named like a keyword (`timeout`). */
  final case class Clause(keyword: String, span: Span) extends BlockItem

  final case class Annotation(annotation: com.chilipiper.allium.model.Annotation) extends BlockItem

  /** Another item, by its JSON key. */
  final case class Other(key: String) extends BlockItem
}

/** `@invariant Name`, `@guarantee Name` or `@guidance`.
  *
  * @param body
  *   the comment lines under the annotation, without `--`
  */
final case class Annotation(kind: AnnotationKind, name: Option[ConstructName], body: List[String], span: Span)

/** Upstream `AnnotationKind`. */
sealed trait AnnotationKind extends Product with Serializable

object AnnotationKind {
  case object Invariant extends AnnotationKind
  case object Guidance extends AnnotationKind
  case object Guarantee extends AnnotationKind
  final case class Other(value: String) extends AnnotationKind
}
