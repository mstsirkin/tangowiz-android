package org.tangowiz.app

import org.junit.Assert.assertEquals
import org.junit.Test

class DisplayLabelNormalizationTest {
 @Test fun displayShortensTheCuartetoCreditAndItsGenericTipicoForm() {
  val plain = Candidate("recording", "Roberto Firpo y su Cuarteto", "Noche calurosa")
  assertEquals("Roberto Firpo", plain.display("orchestra"))
  assertEquals("roberto firpo y su cuarteto", MetadataLabels.orchestraKey(plain))
  assertEquals(listOf("Roberto Firpo y su Cuarteto"), plain.labels("orchestra"))
  val alternatives = plain.copy(metadataAlternatives = mapOf(
   "orchestra" to listOf("Roberto Firpo", "Roberto Firpo Y SU QUARTETTO")
  ))
  assertEquals("Roberto Firpo", alternatives.display("orchestra"))
  assertEquals("Roberto Firpo", plain.copy(orchestra = "Roberto Firpo y su Cuarteto Típico").display("orchestra"))
  assertEquals("Roberto Firpo", plain.copy(orchestra = "Orquesta Típica Roberto Firpo").display("orchestra"))
  for (suffix in listOf("y su Nuevo Cuarteto", "(Cuarteto)", "y su Cuarteto de Antes")) {
   val credit = "Roberto Firpo $suffix"
   assertEquals(credit, plain.copy(orchestra = credit).display("orchestra"))
  }
 }

 @Test fun displayDropsStandaloneTipicoFromOtherOrchestraCredits() {
  for ((credit, displayed) in listOf(
   "Cuarteto Típico Roberto Firpo" to "Cuarteto Roberto Firpo",
   "Roberto Firpo y su Nuevo Cuarteto Típico" to "Roberto Firpo y su Nuevo Cuarteto",
   "Roberto Firpo (Tipica)" to "Roberto Firpo",
   "Cuarteto Típ. Roberto Firpo" to "Cuarteto Roberto Firpo",
   "Cuarteto TÍP. Roberto Firpo" to "Cuarteto Roberto Firpo",
   "Cuarteto tip Roberto Firpo" to "Cuarteto Roberto Firpo",
   "Roberto Firpo y su Cuarteto tip." to "Roberto Firpo",
   "Los Tipicones" to "Los Tipicones"
  )) {
   val candidate = Candidate("recording", credit, "Noche calurosa")
   assertEquals(displayed, candidate.display("orchestra"))
   assertEquals(listOf(credit), candidate.labels("orchestra"))
  }
 }

 private fun watchTitle(vararg titles:String)=Candidate(
  "recording","Orchestra",titles.first(),metadataAlternatives=mapOf("title" to titles.toList())
 ).watchTitle()

 @Test fun phoneUsesTheWatchTitleRule() {
  for (titles in listOf(
   listOf("Gran Hotel Victoria", "Gran Hotel Victoria (Hotel Victoria)"),
   listOf("Cacareando [Milonga]", "Cacareando"),
   listOf("Desde el alma", "Desde el Alma (En Vivo)")
  )) {
   val candidate = Candidate(
    "recording", "Orchestra", titles.first(), metadataAlternatives = mapOf("title" to titles)
   )
   assertEquals(candidate.watchTitle(), candidate.display("title"))
  }
 }

 @Test fun displayHidesStandaloneLiveNotesAndPreservesTheSourceTitle() {
  val original = "Desde el Alma (En Vivo)"
  val candidate = Candidate(
   "recording", "Orchestra", original,
   metadataAlternatives = mapOf("title" to listOf("Desde el alma", original))
  )
  assertEquals("Desde el alma", candidate.display("title"))
  assertEquals("Desde el Alma", watchTitle("Desde el Alma [En Vivo]"))
  assertEquals(original, candidate.title)
  assertEquals("Desde el Alma", watchTitle("Desde el Alma (En Vivo 2008)"))
 }

 @Test fun trailingGenreWordsRemainWhenTheBaseTitleIsPresent() {
  for (genre in listOf("Milonga", "Tango", "Vals", "Tango Vals")) {
   assertEquals("Cacareando $genre / Cacareando ?", watchTitle("Cacareando ${genre}", "Cacareando"))
  }
 }

 @Test fun trailingGenreWordsRemainInStandaloneTitles() {
  assertEquals("El último tango", watchTitle("El último tango"))
  assertEquals("Milonga", watchTitle("Milonga"))
 }

 @Test fun standaloneAlternateNameCollapsesIntoTheAnnotatedTitle() {
  assertEquals(
   "Gran Hotel Victoria (Hotel Victoria)",
   watchTitle("Hotel Victoria", "Gran Hotel Victoria", "Gran Hotel Victoria (Hotel Victoria)")
  )
  assertEquals("Title [Alternate]", watchTitle("Title [Alternate]", "Alternate"))
 }

 @Test fun sharedAlternateNamesAndVersionNotesDoNotMergeDistinctLabels() {
  assertEquals("Shared / First (Shared) / Second (Shared) ?", watchTitle("Shared", "First (Shared)", "Second (Shared)"))
  assertEquals("1951 / Pasional ?", watchTitle("1951", "Pasional (1951)"))
 }

 @Test fun watchShowsOneTitleForAnAlternateNameAndDropsGenreTags() {
  assertEquals("Argañaraz (Aquellas farras)",watchTitle("Argañaraz","Argañaraz (Aquellas farras)"))
  assertEquals("Más allá",watchTitle("Más allá (tango)"))
  assertEquals("Más allá",watchTitle("Más allá [TANGO]","Más allá"))
 }

 @Test fun watchHidesYearAnnotationsAndKeepsDistinctWorkClaims() {
  assertEquals("Pasional",watchTitle("Pasional (1951)"))
  assertEquals("Desde el alma",watchTitle("Desde el alma (Vals 1970)","Desde el alma"))
  assertEquals("Depuis",watchTitle("Depuis","Depuis (En Vivo 2008)"))
  assertEquals("Argañaraz (Aquellas farras) / Sombras ?",watchTitle("Argañaraz (Aquellas farras)","Sombras"))
 }

 @Test fun phoneAndWatchShowOneTitleWhenTheRecordingYearIsAlreadyListed() {
  val titles=listOf("Quema Esas Cartas (Vals 1974)", "Quemá esas cartas")
  val candidate=Candidate("recording", "Donato Racciatti", titles.first(), year="1974",
   metadataAlternatives=mapOf("title" to titles))
  assertEquals("Quemá esas cartas", candidate.display("title"))
  assertEquals("Quemá esas cartas", candidate.watchTitle())
  assertEquals("1974", candidate.display("year"))
  assertEquals(titles, candidate.labels("title"))
 }

 @Test fun yearNotesAreHiddenEvenWithoutARecordingDate() {
  val original="Café 1900 [versión 1946] del Sur (Remastered 2000)"
  val candidate=Candidate("recording","Orchestra",original)
  assertEquals("Café 1900 del Sur",candidate.watchTitle())
  assertEquals("Café 1900 del Sur",candidate.display("title"))
  assertEquals("",candidate.display("year"))
  assertEquals(listOf(original),candidate.labels("title"))
  assertEquals("La Cachilla",watchTitle("La Cachilla-(1932)"))
  assertEquals("Pasional",watchTitle("Pasional [1951] (tango)"))
  assertEquals("Año 1943",watchTitle("Año 1943"))
 }

 @Test fun workEquivalentTitlesShowOnceAlongsideDistinctTitles() {
  assertEquals("Tema A [Take 2] / Tema B ?", watchTitle("Tema A", "Tema A [Take 2]", "Tema B"))
  assertEquals("Tema 1,2 / Tema 12 ?", watchTitle("Tema 1,2", "Tema 12"))
 }

 @Test fun watchKeepsTitleOrderWhenAnAlternateNameAppearsLater() {
  assertEquals("Argañaraz (Aquellas farras) / Sombras ?",watchTitle("Argañaraz","Sombras","Argañaraz (Aquellas farras)"))
 }

 private fun labels(a:String,b:String)=MetadataLabels.resolve(
  Candidate("recording", "Orchestra", a, metadataAlternatives=mapOf("title" to listOf(a,b))),"title")

 @Test fun equivalentDisplayFormattingCollapses() {
  for((a,b) in listOf("C. T. V." to "CTV", "No te quiero más" to "Notequieromas",
   "María Remedios" to "MARIA REMEDIOS", "Cardo\u00a0azul" to "Cardo azul", "A, B" to "A B",
   "A-B" to "A B", "Anoche a las 4" to "Anoche a las cuatro", "De 6 a 7" to "De seis a siete")) {
   assertEquals("Expected equivalent display labels: $a / $b",1,labels(a,b).size)
  }
 }
 @Test fun differentNumbersAndWordsRemainDistinct() {
  for((a,b) in listOf("De 6 a 7" to "De 6 a 8", "No te quiero más" to "Te quiero más")) {
   assertEquals("Must retain distinct labels: $a / $b",2,labels(a,b).size)
  }
 }
 @Test fun otherPunctuationAndAnnotationsRemainDistinct() {
  for((a,b) in listOf("Tema 1,2" to "Tema 12", "A/B" to "A B",
   "Pasional (1951)" to "Pasional", "Desde el alma (Vals 1970)" to "Desde el alma")) {
   assertEquals("Must retain distinct labels: $a / $b",2,labels(a,b).size)
  }
 }
 @Test fun displayNormalizationPreservesRecordingIdentityAndOriginalMetadata() {
  val a=Candidate("one","Orchestra","C. T. V.",metadataAlternatives=mapOf("title" to listOf("CTV")))
  val b=Candidate("two","Orchestra","CTV")
  a.display("title")
  assertEquals("C. T. V.",a.title)
  assertEquals(listOf("CTV"),a.metadataAlternatives["title"])
  assertEquals(false,a.sameRecording(b))
 }
}
