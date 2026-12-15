package org.tangowiz.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OrchestraLabelsTest {
 @Test fun shortNamesAndEquivalentCredits() {
  val c=Candidate("1", "Fulvio Salamanca y su Orq. Tip.", "", metadataAlternatives=mapOf("orchestra" to listOf("Fulvio Salamanca", "Orquesta Fulvio Salamanca")))
  assertEquals("Fulvio Salamanca", c.display("orchestra"))
  assertEquals("fulvio salamanca", MetadataLabels.orchestraKey(c))
  assertEquals("Fulvio Salamanca y su Orq. Tip.", c.orchestra)
 }
 @Test fun fullSuffixAndDistinctFormations() {
  assertEquals("Juan D’Arienzo", Candidate("1", "Juan D’Arienzo y su Orquesta Típica", "").display("orchestra"))
  assertEquals("Sexteto Fulvio Salamanca", Candidate("2", "Sexteto Fulvio Salamanca", "").display("orchestra"))
  assertEquals("Fulvio Salamanca y su Trío", Candidate("3", "Fulvio Salamanca y su Trío", "").display("orchestra"))
 }
 @Test fun apostropheVariantsResolveToOneOrchestraCredit() {
  val variants=listOf("Juan D Arienzo", "Juan D'Arienzo", "Juan D’Arienzo", "Juan DʼArienzo", "Juan D´Arienzo", "Juan D`Arienzo")
  val c=Candidate("1", variants.first(), "El Huracán", metadataAlternatives=mapOf("orchestra" to variants))
  assertEquals(1, MetadataLabels.resolve(c,"orchestra").size)
  val displayed=c.display("orchestra")
  assertTrue(displayed in variants.drop(1))
  assertEquals("juan d arienzo", MetadataLabels.orchestraKey(c))
  variants.forEach { assertEquals("juan d arienzo", MetadataLabels.orchestraKey(Candidate("1", it, "El Huracán"))) }
  assertEquals(variants, c.labels("orchestra"))
  assertEquals(
   listOf(displayed, "La Juan D’Arienzo"),
   MetadataLabels.resolve(c.copy(metadataAlternatives=mapOf("orchestra" to
    (variants + "La Juan D’Arienzo"))),"orchestra")
  )
 }
 @Test fun singerApostropheVariantsCollapseAndDistinctCreditsRemain() {
  val c=Candidate("1", "Orchestra", "Title", singer="D Angelo", metadataAlternatives=mapOf(
   "singer" to listOf("D Angelo", "D'Angelo", "Del Angelo")
  ))
  assertEquals("D'Angelo / Del Angelo ?", c.display("singer"))
 }
 @Test fun instrumentalSingerIsNotDisplayed() {
  assertEquals("", Candidate("1", "Pedro Laurenz", "Abandono", singer="Instrumental").display("singer"))
  assertEquals("Héctor Farrel", Candidate("2", "Pedro Laurenz", "Abandono", singer="Héctor Farrel").display("singer"))
 }
}
