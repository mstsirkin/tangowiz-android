package org.tangowiz.app

import org.json.JSONArray
import org.json.JSONObject

/** A native recording group; source IDs and unmodified metadata remain available for diagnostics. */
data class Candidate(val id:String,val orchestra:String,val title:String,val singer:String="",val year:String="",val score:Double=0.0,val confidence:Int=0,val speed:Double=1.0,val groupId:String=id,val sourceIds:List<String> =listOf(id),val metadataAlternatives:Map<String,List<String>> =emptyMap(),val rawJson:String="",val presentationContributors:List<String> =emptyList(),val djRequested:Boolean=false,val djAvailable:Boolean=false,val djVersion:String="",val djSong:Double=0.0,val djOrchestra:Double=0.0,val djPair:Double=0.0,val lyricsAvailable:Boolean=false,val lyricsUrl:String?=null,val listeningUrl:String?=null){
 val djPercent:Double get()=djSong+djOrchestra+djPair
 val rankingScore:Double get()=if(djRequested&&djAvailable)DjPriorTable.adjusted(score,djPercent) else score
 val aliases: Set<String> get()=(sourceIds+id).filter{it.isNotBlank()}.toSet()
 fun sameRecording(other:Candidate)=groupId.isNotBlank()&&groupId==other.groupId||aliases.intersect(other.aliases).isNotEmpty()
 fun labels(field:String):List<String>{val scalar=when(field){"orchestra"->orchestra;"title"->title;"singer"->singer;"year"->year;else->""};return (metadataAlternatives[field].orEmpty()+scalar).map{it.trim()}.filter{it.isNotEmpty()}.distinct()}
 fun display(field:String):String=displayValues(when(field){
  "title" -> MetadataLabels.displayTitles(this)
  "orchestra" -> MetadataLabels.displayOrchestras(this)
  else -> MetadataLabels.resolve(this,field)
 })
 fun watchTitle():String=display("title")
 private fun displayValues(values:List<String>):String=values.joinToString(" / ")+
  (if(values.size>1)" ?" else "")
 fun alternativesJson()=JSONObject().also{j->for(field in MetadataLabels.fields)j.put(field,JSONArray(labels(field)))}
 companion object{
  fun fromJson(j:JSONObject):Candidate{
   val alternatives=j.optJSONObject("metadataAlternatives")?:j.optJSONObject("metadata_alternatives")
   val options=MetadataLabels.fields.filter{alternatives?.has(it)==true}.associateWith{field->val a=alternatives?.optJSONArray(field);if(a==null)emptyList() else (0 until a.length()).map{a.optString(it)}.filter{it.isNotBlank()}}
   val ids=j.optJSONArray("sourceIds")?:j.optJSONArray("source_ids");val id=j.optString("id");val sources=if(ids==null)listOf(id) else (0 until ids.length()).map{ids.optString(it)}.filter{it.isNotBlank()}
   val score=j.optDouble("score",0.0);val confidence=if(j.has("confidence_score"))j.optInt("confidence_score") else (j.optDouble("confidence",score)*100).toInt()
   val dj=j.optJSONObject("dj")
   return Candidate(id,j.optString("orchestra"),j.optString("title"),j.optString("singer"),j.optString("year"),score,confidence.coerceIn(0,100),j.optDouble("speed",1.0),j.optString("groupId",j.optString("group_id",id)).ifBlank{id},sources,options,j.toString(),j.optJSONArray("presentationContributors")?.let{a->(0 until a.length()).mapNotNull{a.optJSONObject(it)?.toString()}}?:emptyList(),dj?.optBoolean("requested")?:false,dj?.optBoolean("available")?:false,dj?.optString("dataVersion")?:"",(dj?.optDouble("songPercent",0.0)?:0.0)/100,(dj?.optDouble("orchestraPercent",0.0)?:0.0)/100,(dj?.optDouble("pairPercent",0.0)?:0.0)/100,lyricsAvailable=j.optBoolean("lyricsAvailable"))
  }
  /** Strongest challenger for the song-identification score gap. */
  fun distinctRunner(best: Candidate?, candidates: List<Candidate>): Candidate? {
   if (best == null) return null
   val title = MetadataLabels.WorkComparison(best)
   return candidates.asSequence()
    .filterNot { best.sameRecording(it) }
    .filterNot { title.matches(it) }
    .maxByOrNull { it.score }
  }
 }
}
object MetadataLabels{
 val fields=listOf("orchestra","title","singer","year")
 private val genericTipico = Regex("""(?iu)\(\s*t[ií]p(?:ic[ao])?\.?\s*\)|\bt[ií]p(?:ic[ao])?\b\.?""")
 private val cuartetoSuffix = Regex("""(?iu)\s+y\s+su\s+(?:cuarteto|quartetto)$""")
 private val repeatedOrchestraSpaces = Regex("""\s{2,}""")
 private val trailingTitleNote=Regex("""^(.+?)\s*(?:\(([^()]*)\)|\[([^\[\]]*)\])$""")
 private val hiddenTitleNotes=setOf("tango","vals","tango vals","milonga","en vivo")
 private val recordingNote=Regex(
  """\p{N}|\b(?:version|live|vivo|directo|instrumental|vocal|take|toma|remaster\w*|grabacion|edit|mix|demo|acustic\w*|alternativ[ao]|arr(?:eglo)?)\b"""
 )
 private fun folded(value:String)=java.text.Normalizer.normalize(value,java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"),"").lowercase(java.util.Locale.ROOT).replace(Regex("[^\\p{L}\\p{N}]+")," ").trim()
 private fun shortOrchestra(value:String):String {
  val suffix=Regex("(?iu)\\s+y\\s+su\\s+orq(?:uesta)?\\.?\\s*(?:(?:t[ií]pica|tip)\\.?)?\\s*$")
  val prefix=Regex("(?iu)^(?:orquesta(?:\\s+t[ií]pica)?|orq\\.?(?:\\s+tip\\.?)?)\\s+")
  return value.replace(suffix, "").replace(prefix, "").trim().ifEmpty{value}
 }
 fun orchestraKey(candidate:Candidate):String?{val labels=resolve(candidate,"orchestra");if(labels.size!=1)return null;val label=labels.single();val key=folded(DisplayLabelKey.replaceNameApostrophes(label)).replace(Regex("^(?:orquesta(?: tipica)?|orq(?: tipica)?) +"),"");return key.takeIf{it.isNotEmpty()&&!label.contains('?')&&it !in setOf("unknown","unidentified","desconocido","desconocida","sin identificar","no identificado","not known")}}
 fun displayOrchestras(candidate:Candidate):List<String> {
  val names = resolve(candidate, "orchestra").map { credit ->
   val stripped = credit.replace(genericTipico, " ")
   val name = if (stripped == credit) credit else stripped.trim().replace(repeatedOrchestraSpaces, " ")
   name.replace(cuartetoSuffix, "").ifEmpty { credit }
  }
  return equivalent(names, "orchestra")
 }
 private fun quality(value:String)=value.count{it.code>127}*4+(if(value.any{it.isLowerCase()}&&value.any{it.isUpperCase()})2 else 0)
 private fun equivalent(values:List<String>,field:String):List<String>{
  val artist=field=="orchestra"||field=="singer"
  fun labelQuality(value:String)=quality(value)+(if(artist&&DisplayLabelKey.hasNameApostrophe(value))1 else 0)
  val choices=linkedMapOf<String,String>()
  for(value in values){
   val key=when {
    artist -> DisplayLabelKey.normalizeArtist(value)
    field=="title" -> DisplayLabelKey.normalizeTitle(value)
    else -> DisplayLabelKey.normalize(value)
   }.ifEmpty{"\u0000$value"}
   val previous=choices[key]
   if(previous==null||labelQuality(value)>labelQuality(previous))choices[key]=value
  }
  return choices.values.toList()
 }
 fun resolve(candidate:Candidate,field:String):List<String>{var values=candidate.labels(field)
  if(field=="orchestra")values=values.map(::shortOrchestra)
  if(field=="singer")values=values.filterNot{it.trim().equals("instrumental",ignoreCase=true)}
  if(field=="year")return preciseDates(values)
  if(field=="title"){
   val creditWords=(candidate.labels("orchestra")+candidate.labels("singer")).flatMap{folded(it).split(' ')}.filter{it.isNotBlank()}.toSet()
   values=values.map{title->val parts=Regex("^(.+?)\\s+[-–—|]\\s+(.+)$").matchEntire(title);if(parts==null)title else{val base=parts.groupValues[1];val suffix=folded(parts.groupValues[2]).split(' ').filter{it.isNotBlank()};val corroborated=values.firstOrNull{folded(it)==folded(base)};if(corroborated!=null&&suffix.isNotEmpty()&&suffix.all{it in creditWords}&&suffix.any{it !in setOf("orquesta","tipica","orq","con","canta","y")})corroborated else title}}
  }
  return equivalent(values,field)
 }
 // The Di Sarli sources use both names. Keep trailing genre words in other works.
 private fun isChampagne(candidate: Candidate, key: String) =
  key == "champagnetango" && orchestraKey(candidate) == "carlos di sarli"

 fun workTitleKey(candidate: Candidate, title: String): String {
  val key = DisplayLabelKey.normalizeWorkTitle(title)
  return if (isChampagne(candidate, key)) "champagne" else key
 }

 fun unambiguousTitleKey(candidate: Candidate): String? =
  resolve(candidate, "title").map { workTitleKey(candidate, it) }
   .distinct().singleOrNull()?.takeIf {
    it.isNotEmpty() && !it.all(Char::isDigit) && !genericTitle.matches(it)
   }
 private val genericTitle=Regex("""(?:unknown|untitled|desconocid[ao]|sinidentificar|sintitulo|(?:track|pista|дорожка)\d+)""")
 fun variantKey(title: String): String? =
  DisplayLabelKey.variantTitle(title).takeIf { it.isNotEmpty() && !genericTitle.matches(it) &&
   (!it.all(Char::isDigit) || title.any(Char::isLetter)) }

 private fun variantWork(candidate: Candidate): String? =
  resolve(candidate,"title").map(::variantKey).distinct().singleOrNull()

 // A bare track number alone is weak evidence. Allow a spelled-out counterpart
 // or a complete matching title when only one label brackets its subtitle.
 class WorkComparison(private val leader: Candidate) {
  private val work = unambiguousTitleKey(leader)
  private val orchestra by lazy(LazyThreadSafetyMode.NONE) { orchestraKey(leader) }
  private val variant by lazy(LazyThreadSafetyMode.NONE) { variantWork(leader) }
  private val full by lazy(LazyThreadSafetyMode.NONE) { numberTitle(leader) }

  private fun numberTitle(candidate: Candidate): String? =
   candidate.labels("title").map(DisplayLabelKey::normalizeTitle).distinct().singleOrNull()
    ?.takeIf { it.any(Char::isDigit) && !genericTitle.matches(it) }

  fun matches(other: Candidate): Boolean {
   if (work != null && work == unambiguousTitleKey(other)) return true
   if (orchestra != null && orchestra == orchestraKey(other) &&
       variant != null && variant == variantWork(other)) return true
   val key = full ?: return false
   if (key.all(Char::isDigit) && listOf(leader, other).none { candidate ->
     candidate.labels("title").any { title -> title.any(Char::isLetter) }
    }) return false
   return key == numberTitle(other)
  }
 }

 fun displayTitles(candidate:Candidate):List<String>{
  val titles=resolve(candidate,"title").map { raw ->
   if(isChampagne(candidate,DisplayLabelKey.normalizeWorkTitle(raw)))return@map "Champagne"
   val title=DisplayLabelKey.withoutYearNotes(raw)
   val note=trailingTitleNote.matchEntire(title)
   if(note!=null&&folded(note.groupValues[2].ifEmpty{note.groupValues[3]}) in hiddenTitleNotes)
    note.groupValues[1].trimEnd()
   else title
  }
  val preferredTitles=mutableMapOf<String,String>()
  val alternateTitles=mutableMapOf<String,MutableSet<String>>()
  for(title in titles){
   val note=trailingTitleNote.matchEntire(title) ?: continue
   val annotation=note.groupValues[2].ifEmpty{note.groupValues[3]}
   val foldedAnnotation=folded(annotation)
   if(foldedAnnotation.isBlank()||recordingNote.containsMatchIn(foldedAnnotation))continue
   preferredTitles.putIfAbsent(DisplayLabelKey.normalizeTitle(note.groupValues[1]),title)
   val alternateKey=DisplayLabelKey.normalizeTitle(annotation)
   alternateTitles.getOrPut(alternateKey){linkedSetOf()}.add(title)
  }
  val distinctTitles = titles.map{title->
   val key=DisplayLabelKey.normalizeTitle(title)
   preferredTitles[key] ?: alternateTitles[key]?.singleOrNull() ?: title
  }.groupBy{title->DisplayLabelKey.normalizeWorkTitle(title).ifEmpty{"\u0000$title"}}
   .values.map{it.maxWith(compareBy({title->trailingTitleNote.matches(title)},::quality))}
  if (distinctTitles.size < 2 || orchestraKey(candidate) == null) return distinctTitles
  return distinctTitles.distinctBy { variantKey(it) ?: "\u0000$it" }
 }
 private data class DateLabel(val text:String,val from:java.time.LocalDate,val to:java.time.LocalDate)
 private fun dateLabel(value:String):DateLabel?=runCatching{
  val year=Regex("\\d{4}");val iso=Regex("(\\d{4})-(\\d{2})-(\\d{2})");val legacy=Regex("(\\d{1,2})[-/.](\\d{1,2})[-/.](\\d{4})");val range=Regex("(\\d{4})\\s*[-–—/]\\s*(\\d{4})")
  when{year.matches(value)->{val y=value.toInt();DateLabel(value,java.time.LocalDate.of(y,1,1),java.time.LocalDate.of(y,12,31))};iso.matches(value)->{val d=java.time.LocalDate.parse(value);DateLabel(d.toString(),d,d)};legacy.matches(value)->{val p=legacy.matchEntire(value)!!.groupValues;val d=java.time.LocalDate.of(p[3].toInt(),p[2].toInt(),p[1].toInt());DateLabel(d.toString(),d,d)};range.matches(value)->{val p=range.matchEntire(value)!!.groupValues;val first=p[1].toInt();val last=p[2].toInt();require(first<=last);DateLabel("$first–$last",java.time.LocalDate.of(first,1,1),java.time.LocalDate.of(last,12,31))};else->null}
 }.getOrNull()
 /** Keep the most precise compatible claim; genuine differing dates remain alternatives. */
 fun preciseDates(values:List<String>):List<String>{val parsed=values.map{it to dateLabel(it)};return parsed.filter{(_,v)->v==null||parsed.none{(_,other)->other!=null&&other.from>=v.from&&other.to<=v.to&&(other.from>v.from||other.to<v.to)}}.map{(raw,v)->v?.text?:raw}.distinct()}
}
object RecordingHistory{
 private fun djMode(row:JSONObject):String{val dj=row.optJSONObject("dj")?:return "legacy";return "${dj.optBoolean("requested")}|${dj.optBoolean("available")}|${dj.optString("dataVersion")}"}
 fun consecutive(rows:List<JSONObject>):List<JSONObject>{val grouped=mutableListOf<JSONObject>();for(row in rows){val previous=grouped.lastOrNull();if(previous!=null&&previous.optString("session")==row.optString("session")&&djMode(previous)==djMode(row)&&Candidate.fromJson(previous).aliases.intersect(Candidate.fromJson(row).aliases).isNotEmpty()){grouped[grouped.lastIndex]=merge(previous,row)}else grouped.add(JSONObject(row.toString()))};return grouped}
 private fun merge(old:JSONObject,new:JSONObject):JSONObject{val a=Candidate.fromJson(old);val b=Candidate.fromJson(new);return JSONObject(new.toString()).apply{remove("groupId");remove("group_id");remove("runner_up_group")}.put("sourceIds",JSONArray((a.aliases+b.aliases).sorted())).put("metadataAlternatives",JSONObject().also{j->for(field in MetadataLabels.fields){val authoritative=new.optBoolean("winner_only") || b.metadataAlternatives.containsKey(field)&&b.aliases.containsAll(a.aliases)&&b.labels(field).isNotEmpty();j.put(field,JSONArray(if(authoritative)b.labels(field) else (a.labels(field)+b.labels(field)).distinct()))}}).put("time",old.optString("time",new.optString("time"))).put("last_time",new.optString("time"))}
}

/** Orchestra rows are presentation only: a winning recording's identity never absorbs its competitors. */
object OrchestraPresentation{
 fun candidates(result:JSONObject?):List<Candidate>{val a=result?.optJSONArray("candidates")?:return emptyList();return (0 until a.length()).mapNotNull{a.optJSONObject(it)?.let(Candidate::fromJson)}}
 @JvmOverloads
 fun merge(candidates:List<Candidate>, stableRecording:Candidate?=null):List<Candidate>{
  val rows=mutableListOf<MutableList<Candidate>>();val byOrchestra=linkedMapOf<String,MutableList<Candidate>>()
  val recordings=mutableListOf<Candidate>();for(candidate in candidates.sortedByDescending{it.rankingScore})if(recordings.none{it.sameRecording(candidate)})recordings.add(candidate)
  val leader=recordings.firstOrNull() ?: return emptyList()
  val leadingWork=MetadataLabels.WorkComparison(leader)
  val leadingOrchestra=MetadataLabels.orchestraKey(leader)
  for(candidate in recordings){
   val key=MetadataLabels.orchestraKey(candidate)
   // A second card should offer a different work. Retain the other orchestra's
   // candidates for different songs, and the lead orchestra's label evidence.
   if(candidate!==leader && key!=null && leadingOrchestra!=null && key!=leadingOrchestra &&
      leadingWork.matches(candidate))continue
   if(key==null){rows.add(mutableListOf(candidate));continue}
   val row=byOrchestra[key]
   if(row==null){val added=mutableListOf(candidate);byOrchestra[key]=added;rows.add(added)}else row.add(candidate)
  }
  return rows.map{members->val winner=members.first();if(members.size==1)winner else{
   // Keep the ranked anchors and diagnostic contributors. Only a confirmed
   // leader may use its native recording credits without the other songs.
   val alternatives=if(winner===leader && stableRecording!=null && winner.sameRecording(stableRecording))
    winner.metadataAlternatives
   else MetadataLabels.fields.associateWith{field->members.flatMap{it.labels(field)}.distinct()}
   val provenance=members.flatMap{c->if(c.presentationContributors.isNotEmpty())c.presentationContributors else listOf(JSONObject().put("id",c.id).put("sourceIds",JSONArray(c.sourceIds)).put("metadataAlternatives",c.alternativesJson()).put("orchestra",c.orchestra).put("title",c.title).put("singer",c.singer).put("year",c.year).put("score",c.score).put("speed",c.speed).toString())}.distinct()
   winner.copy(metadataAlternatives=alternatives,presentationContributors=provenance)
  }}
 }
}
