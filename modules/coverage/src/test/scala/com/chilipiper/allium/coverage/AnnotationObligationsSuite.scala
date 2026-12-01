package com.chilipiper.allium.coverage

import com.chilipiper.allium.model._

class AnnotationObligationsSuite extends munit.FunSuite {

  private val span = Span(0, 1)

  private def annotation(kind: AnnotationKind, name: Option[String], body: String*): BlockItem =
    BlockItem.Annotation(Annotation(kind, name.map(ConstructName(_)), body.toList, span))

  private def block(kind: BlockKind, name: String, items: BlockItem*): Declaration =
    Declaration.Block(kind, Some(ConstructName(name)), items.toList, span)

  private val outline = ParseResult(
    Module(
      Some(3),
      List(
        block(
          BlockKind.Surface,
          "OAuthDiscovery",
          annotation(AnnotationKind.Guarantee, Some("IssuerMatchesConfig"), "Responses use", "config.issuer."),
          annotation(AnnotationKind.Guarantee, Some("ReadOnly")),
          annotation(AnnotationKind.Guidance, None, "GET /.well-known/…"),
        ),
        block(
          BlockKind.Contract,
          "CryptoOps",
          annotation(AnnotationKind.Invariant, Some("HashDefinition"), "SHA-256, lowercase hex."),
        ),
        // An @invariant outside a contract and a @guarantee outside a surface are not obligations.
        block(BlockKind.Entity, "Client", annotation(AnnotationKind.Invariant, Some("X"))),
        block(BlockKind.Rule, "R", annotation(AnnotationKind.Guarantee, Some("Y"))),
      ),
      Nil,
    ),
    Nil,
  )

  test("a guarantee of a surface and an invariant of a contract are obligations, with the upstream ids") {
    assertEquals(
      AnnotationObligations.of(outline).map(o => (o.id.value, o.category.value, o.sourceConstruct.value)),
      List(
        (
          "surface-guarantee.OAuthDiscovery.IssuerMatchesConfig",
          "surface_guarantee",
          "OAuthDiscovery.IssuerMatchesConfig",
        ),
        ("surface-guarantee.OAuthDiscovery.ReadOnly", "surface_guarantee", "OAuthDiscovery.ReadOnly"),
        ("contract-invariant.CryptoOps.HashDefinition", "contract_invariant", "CryptoOps.HashDefinition"),
      ),
    )
  }

  test("the body of the annotation is the expression; an annotation without a body has none") {
    assertEquals(
      AnnotationObligations.of(outline).map(_.expression),
      List(Some("Responses use config.issuer."), None, Some("SHA-256, lowercase hex.")),
    )
  }

  test("add keeps the obligations the plan already has, so a CLI that emits them changes nothing") {
    val fromCli = Obligation(
      ObligationId("surface-guarantee.OAuthDiscovery.ReadOnly"),
      ObligationCategory.SurfaceGuarantee,
      "from the CLI",
      ConstructName("OAuthDiscovery.ReadOnly"),
      None,
    )
    val plan = AnnotationObligations.add(TestPlan(Some(3), List(fromCli), Nil), outline)
    assertEquals(plan.obligations.map(_.id.value).sorted, AnnotationObligations.of(outline).map(_.id.value).sorted)
    assertEquals(plan.obligations.find(_.id == fromCli.id).map(_.description), Some("from the CLI"))
  }

  test("a missing guarantee is missing; a tagged one is covered") {
    val plan = SpecPlan(SpecName("001-a"), AnnotationObligations.add(TestPlan(Some(3), Nil, Nil), outline))
    val id = "surface-guarantee.OAuthDiscovery.ReadOnly"
    val marker = Marker(SpecName("001-a"), ObligationId(id), "obligation:", SourceLocation.Test("Suite", "t"))
    val result = Coverage.reconcile(List(plan), List(marker))
    assertEquals(result.reports.map(r => (r.covered, r.missing)), List((1, 2)))
  }
}
