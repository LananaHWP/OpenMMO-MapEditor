package de.lananahwp.openmmo.mapeditor.eventstudio

import com.google.gson.JsonObject

data class EventTile(val x: Int, val y: Int, val elevation: Int)
data class EditorMapAddress(val regionId: Int, val bankId: Int, val mapId: Int, val sourceKey: String, val width: Int, val height: Int) {
  companion object {
    fun gba(regionId: Int, group: Int, map: Int, source: String, width: Int, height: Int) =
        EditorMapAddress(regionId, group + if (regionId == 1) 50 else 0, map, source, width, height)
  }
}

class EventMapCatalog private constructor(private val maps: List<JsonObject>) {
  fun bind(reference: JsonObject, editor: EditorMapAddress): EventMapBinding {
    val authoritative = maps.singleOrNull { it.text("id") == reference.text("id") }
        ?: throw IllegalArgumentException("Map is missing or ambiguous in the server catalog")
    require(authoritative == reference) { "Map catalog revision, origin, footprint or identity mismatch" }
    val frame = authoritative.getAsJsonObject("frame")
    require(editor.regionId == authoritative.number("regionId") && editor.bankId == authoritative.number("bankId") &&
        editor.mapId == authoritative.number("mapId") && editor.sourceKey == authoritative.text("sourceKey") &&
        editor.width == frame.number("width") && editor.height == frame.number("height")) { "Open editor map does not match the authoritative binding" }
    return EventMapBinding(authoritative.deepCopy(), editor)
  }
  companion object {
    fun decode(text: String): EventMapCatalog {
      val root = EventBundleCodec.parse(text).asJsonObject
      require(root.number("schemaVersion") == 1) { "Unsupported map catalog schema" }
      val maps = root.getAsJsonArray("maps").map { it.asJsonObject }
      require(maps.map { it.text("id") }.distinct().size == maps.size) { "Duplicate map catalog id" }
      maps.forEach(EventMapBinding::validateReference)
      return EventMapCatalog(maps)
    }
  }
}

class EventMapBinding internal constructor(val reference: JsonObject, val editor: EditorMapAddress) {
  val verified: Boolean get() = reference.getAsJsonObject("frame").get("verified").asBoolean
  fun fromNds(x: Int, elevation: Int, z: Int): EventTile = EventTile(x, z, elevation).also(::checkTile)
  fun toRuntime(tile: EventTile): EventTile {
    checkTile(tile)
    require(verified) { "Coordinate frame is unverified; draft preview only" }
    val frame = reference.getAsJsonObject("frame")
    return if (frame.text("runtimeFrame") == "GLOBAL_TILES")
      EventTile(Math.addExact(frame.number("originX"), tile.x), Math.addExact(frame.number("originY"), tile.y), tile.elevation)
    else tile
  }
  private fun checkTile(tile: EventTile) {
    require(tile.x in 0 until editor.width && tile.y in 0 until editor.height) { "Tile outside map footprint" }
  }
  companion object {
    internal fun validateReference(ref: JsonObject) {
      require(ref.number("regionId") >= 0 && ref.number("bankId") >= 0 && ref.number("mapId") >= 0) { "Invalid map address" }
      require(ref.text("catalogRevision").isNotBlank() && ref.text("sourceKey").isNotBlank()) { "Missing map catalog binding" }
      val frame = ref.getAsJsonObject("frame") ?: throw IllegalArgumentException("Missing authoritative frame")
      require(frame.number("width") in 1..4096 && frame.number("height") in 1..4096) { "Invalid map footprint" }
      require(frame.text("runtimeFrame") in listOf("LOCAL_TILES", "GLOBAL_TILES")) { "Unsupported runtime frame" }
      frame.number("originX"); frame.number("originY")
      require(frame.get("verified")?.isJsonPrimitive == true && frame.getAsJsonPrimitive("verified").isBoolean) { "Missing frame verification" }
    }
  }
}
