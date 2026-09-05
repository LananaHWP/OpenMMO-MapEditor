package de.lananahwp.openmmo.mapeditor.eventstudio

import com.google.gson.*
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import java.io.File
import java.io.StringReader
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.util.UUID

/** Bounded, strict JSON transport shared with the native schema; no JVM 25 dependency. */
object EventBundleCodec {
  const val MAX_BYTES = 256 * 1024
  private val writer = GsonBuilder().disableHtmlEscaping().serializeNulls().create()
  private val knownNodeKinds = setOf("SAY", "CHOICE", "TALK_TO_NPC", "ENTER_AREA", "CATCH_SPECIES", "CHECK_OBJECTIVE", "GIVE_ITEM", "EXCHANGE_POKEMON", "COMPLETE", "END")
  val editableNodeKinds = setOf("SAY", "CHOICE", "TALK_TO_NPC", "END")
  private val limits = mapOf("maps" to 64, "placements" to 64, "areas" to 16, "storyNodes" to 128, "objectives" to 128, "quests" to 128, "rewards" to 128, "tradeOffers" to 64)

  fun read(file: File): EventBundle = decode(readBounded(file))
  fun readBounded(file: File): String {
    val bytes = file.inputStream().use { it.readNBytes(MAX_BYTES + 1) }
    require(bytes.size <= MAX_BYTES) { "Event JSON exceeds 256 KiB" }
    return try {
      Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
          .decode(ByteBuffer.wrap(bytes)).toString()
    } catch (e: Exception) { throw IllegalArgumentException("Invalid UTF-8", e) }
  }

  fun decode(text: String): EventBundle {
    val root = parse(text).let { require(it.isJsonObject) { "Expected a native Event Studio bundle" }; it.asJsonObject }
    validate(root)
    return EventBundle(root)
  }

  fun encode(bundle: EventBundle): String = writer.toJson(bundle.snapshot()).also {
    require(it.toByteArray(Charsets.UTF_8).size <= MAX_BYTES) { "Event JSON exceeds 256 KiB" }
  }

  /** Streaming parse bounds nesting/counts before allocation and rejects duplicate object keys. */
  fun parse(text: String): JsonElement {
    require(text.length <= MAX_BYTES && text.toByteArray(Charsets.UTF_8).size <= MAX_BYTES) { "Event JSON exceeds 256 KiB" }
    try {
      JsonReader(StringReader(text)).use { reader ->
        reader.strictness = Strictness.STRICT
        fun value(depth: Int): JsonElement {
          if (reader.peek() == JsonToken.BEGIN_OBJECT || reader.peek() == JsonToken.BEGIN_ARRAY)
            require(depth < 16) { "Event JSON nesting exceeds 16" }
          return when (reader.peek()) {
            JsonToken.BEGIN_OBJECT -> JsonObject().also { obj ->
              reader.beginObject()
              while (reader.hasNext()) {
                require(obj.size() < 128) { "Too many object fields" }
                val key = reader.nextName()
                require(!obj.has(key)) { "Duplicate JSON field: $key" }
                obj.add(key, value(depth + 1))
              }
              reader.endObject()
            }
            JsonToken.BEGIN_ARRAY -> JsonArray().also { array ->
              reader.beginArray()
              val maximum = limits[reader.path.substringAfterLast('.').substringBefore('[')] ?: 128
              while (reader.hasNext()) {
                require(array.size() < maximum) { "Too many elements at ${reader.path}" }
                array.add(value(depth + 1))
              }
              reader.endArray()
            }
            JsonToken.STRING -> JsonPrimitive(reader.nextString().also { string ->
              require(string.toByteArray(Charsets.UTF_8).size <= 1024 && string.codePoints().noneMatch { it in 0xD800..0xDFFF }) { "Invalid text or text exceeds 1024 UTF-8 bytes" }
            })
            JsonToken.NUMBER -> JsonPrimitive(reader.nextString().toBigDecimal())
            JsonToken.BOOLEAN -> JsonPrimitive(reader.nextBoolean())
            JsonToken.NULL -> { reader.nextNull(); JsonNull.INSTANCE }
            else -> throw IllegalArgumentException("Unexpected JSON token")
          }
        }
        val root = value(0)
        require(reader.peek() == JsonToken.END_DOCUMENT) { "Trailing JSON content" }
        return root
      }
    } catch (e: Exception) {
      if (e is IllegalArgumentException) throw e
      throw IllegalArgumentException("Invalid event JSON: ${e.message}", e)
    }
  }

  internal fun validate(root: JsonObject) {
    checkFields(root)
    require(root.number("schemaVersion") == 1) { "Unsupported event schemaVersion; only 1 is supported" }
    uuid(root.text("eventId"))
    require(root.get("revision")?.asBigDecimal?.longValueExact()?.let { it >= 0 } == true) { "Invalid revision" }
    require(root.text("title").isNotBlank() && root.text("title").toByteArray(Charsets.UTF_8).size <= 1024) { "Title must contain 1–1024 UTF-8 bytes" }
    val ids = mutableSetOf(root.text("eventId"))
    for ((key, maximum) in limits) {
      val array = root.get(key)
      require(array != null && array.isJsonArray && array.asJsonArray.size() <= maximum) { "Invalid $key (limit $maximum)" }
      for (item in array.asJsonArray) {
        require(item.isJsonObject) { "Invalid $key object" }
        val id = item.asJsonObject.text("id")
        uuid(id)
        require(ids.add(id)) { "Duplicate event identity $id" }
      }
    }
    val maps = root.getAsJsonArray("maps").associate { it.asJsonObject.text("id") to it.asJsonObject }
    maps.values.forEach(EventMapBinding::validateReference)
    for (key in listOf("placements", "areas")) for (item in root.getAsJsonArray(key)) {
      val obj = item.asJsonObject
      val map = maps[obj.text("mapRefId")] ?: throw IllegalArgumentException("Unknown mapRefId")
      val frame = map.getAsJsonObject("frame")
      val w = if (key == "areas") obj.number("width") else 1
      val h = if (key == "areas") obj.number("height") else 1
      require(w > 0 && h > 0 && obj.number("x") >= 0 && obj.number("y") >= 0 &&
          obj.number("x").toLong() + w <= frame.number("width") && obj.number("y").toLong() + h <= frame.number("height")) { "Object outside authoritative map footprint" }
      if (key == "placements") {
        require(obj.text("facing") in listOf("NORTH", "EAST", "SOUTH", "WEST")) { "Invalid facing" }
        require(obj.number("spriteRegion") >= 0 && obj.number("graphicsId") >= 0) { "Invalid sprite" }
        require(obj.number("elevation") in 0..255) { "Elevation must be within 0..255" }
      } else {
        require(obj.text("method") in listOf("WALK", "SURF", "OLD_ROD", "GOOD_ROD", "SUPER_ROD", "ROCK_SMASH")) { "Unknown encounter method" }
        val entries = obj.getAsJsonArray("entries") ?: throw IllegalArgumentException("Missing encounter entries")
        require(entries.size() in 1..32) { "Expected 1–32 encounter entries" }
        entries.forEach { entry ->
          val e = entry.asJsonObject
          val weight = e.get("weight")
          require(weight != null && weight.isJsonPrimitive && weight.asJsonPrimitive.isNumber && weight.asDouble.isFinite() && weight.asDouble > 0 &&
              e.number("speciesId") > 0 && e.number("minLevel") in 1..100 && e.number("maxLevel") in e.number("minLevel")..100) { "Invalid encounter entry" }
        }
      }
    }
    for (node in root.getAsJsonArray("storyNodes")) {
      val obj = node.asJsonObject
      require(obj.text("kind") in knownNodeKinds) { "Unsupported schema-1 node kind" }
      require((obj.get("text")?.asString ?: "").toByteArray(Charsets.UTF_8).size <= 1024) { "Dialogue page exceeds 1024 UTF-8 bytes" }
      val choices = obj.getAsJsonArray("choices") ?: JsonArray()
      require(choices.size() <= 8) { "Too many choices" }
      choices.forEach { choice -> val id = choice.asJsonObject.text("id"); uuid(id); require(ids.add(id)) { "Duplicate choice id" } }
    }
    root.getAsJsonArray("tradeOffers").forEach { validateTradeOffer(it.asJsonObject) }
    val schedule = root.getAsJsonObject("schedule") ?: throw IllegalArgumentException("Missing schedule")
    when (schedule.text("kind")) {
      "DURATION_FROM_PUBLICATION" -> require(optionalLong(schedule, "durationSeconds") in 1..(366L * 86400) && optionalLong(schedule, "startsAtEpochSeconds") == null && optionalLong(schedule, "endsAtEpochSeconds") == null) { "Use a duration of 1–366 days without fixed timestamps" }
      "FIXED_UTC" -> {
        val start = optionalLong(schedule, "startsAtEpochSeconds")
        val end = optionalLong(schedule, "endsAtEpochSeconds")
        require(optionalLong(schedule, "durationSeconds") == null && start != null && end != null && start in 0..253402300799L && end in 0..253402300799L && end > start && end - start <= 366L * 86400) { "Invalid fixed UTC interval" }
      }
      else -> throw IllegalArgumentException("Unsupported schedule kind")
    }
    parse(writer.toJson(root)) // Recheck edited strings, depth and encoded size before committing.
  }

  private fun optionalLong(obj: JsonObject, key: String): Long? {
    val value = obj.get(key)?.takeUnless { it.isJsonNull } ?: return null
    require(value.isJsonPrimitive && value.asJsonPrimitive.isNumber) { "$key must be an integer" }
    return try { value.asBigDecimal.longValueExact() } catch (_: ArithmeticException) { throw IllegalArgumentException("$key must be a Long") }
  }

  private fun checkFields(root: JsonObject) {
    // Gson accessors coerce strings, booleans and fractional numbers. Check the native DTO
    // shape before using any accessor, including opaque fields preserved by the editor.
    fun string(value: JsonElement) { require(value.isJsonPrimitive && value.asJsonPrimitive.isString) { "Expected a string" } }
    fun boolean(value: JsonElement) { require(value.isJsonPrimitive && value.asJsonPrimitive.isBoolean) { "Expected a boolean" } }
    fun number(value: JsonElement) { require(value.isJsonPrimitive && value.asJsonPrimitive.isNumber && value.asDouble.isFinite()) { "Expected a finite number" } }
    // The native integer decoder accepts integral exponent notation, but rejects decimal points.
    fun integer(value: JsonElement) { number(value); require('.' !in value.asString && runCatching { value.asBigDecimal.intValueExact() }.isSuccess) { "Expected an Int" } }
    fun long(value: JsonElement) { number(value); require('.' !in value.asString && runCatching { value.asBigDecimal.longValueExact() }.isSuccess) { "Expected a Long" } }
    fun nullable(check: (JsonElement) -> Unit): (JsonElement) -> Unit = { if (!it.isJsonNull) check(it) }
    fun array(check: (JsonElement) -> Unit): (JsonElement) -> Unit = { value ->
      require(value.isJsonArray) { "Expected an array" }; value.asJsonArray.forEach(check)
    }
    fun enumeration(names: Set<String>): (JsonElement) -> Unit = { value ->
      string(value); require(value.asString in names) { "Unsupported schema-1 value: ${value.asString}" }
    }
    fun fields(required: Map<String, (JsonElement) -> Unit>, optional: Map<String, (JsonElement) -> Unit> = emptyMap()): (JsonElement) -> Unit = { value ->
      require(value.isJsonObject) { "Expected an object" }
      val obj = value.asJsonObject
      val allowed = required + optional
      require(obj.keySet().containsAll(required.keys)) { "Missing fields: ${required.keys - obj.keySet()}" }
      require(obj.keySet().all { it in allowed }) { "Unsupported schema-1 fields: ${obj.keySet() - allowed.keys}" }
      obj.entrySet().forEach { (key, item) ->
        try { allowed.getValue(key)(item) } catch (e: IllegalArgumentException) { throw IllegalArgumentException("$key: ${e.message}", e) }
      }
    }
    val frame = fields(mapOf("width" to ::integer, "height" to ::integer), mapOf(
        "originX" to ::integer, "originY" to ::integer, "runtimeFrame" to enumeration(setOf("LOCAL_TILES", "GLOBAL_TILES")), "verified" to ::boolean))
    val map = fields(mapOf("id" to ::string, "regionId" to ::integer, "bankId" to ::integer, "mapId" to ::integer,
        "catalogRevision" to ::string, "sourceKey" to ::string, "frame" to frame))
    val placement = fields(mapOf("id" to ::string, "mapRefId" to ::string, "name" to ::string, "x" to ::integer, "y" to ::integer,
        "spriteRegion" to ::integer, "graphicsId" to ::integer), mapOf("elevation" to ::integer,
        "facing" to enumeration(setOf("NORTH", "EAST", "SOUTH", "WEST")), "interactionRootId" to nullable(::string), "showMapMarker" to ::boolean))
    val entry = fields(mapOf("speciesId" to ::integer, "minLevel" to ::integer, "maxLevel" to ::integer, "weight" to ::number))
    val area = fields(mapOf("id" to ::string, "mapRefId" to ::string, "name" to ::string, "x" to ::integer, "y" to ::integer,
        "width" to ::integer, "height" to ::integer, "method" to enumeration(setOf("WALK", "SURF", "OLD_ROD", "GOOD_ROD", "SUPER_ROD", "ROCK_SMASH")),
        "entries" to array(entry)), mapOf("showMapMarker" to ::boolean))
    val choice = fields(mapOf("id" to ::string, "text" to ::string, "nextNodeId" to ::string))
    val node = fields(mapOf("id" to ::string, "kind" to enumeration(knownNodeKinds)), mapOf("text" to ::string,
        "speakerPlacementId" to nullable(::string), "nextNodeId" to nullable(::string), "choices" to array(choice),
        "objectiveId" to nullable(::string), "rewardId" to nullable(::string), "tradeOfferId" to nullable(::string), "falseNodeId" to nullable(::string)))
    val objective = fields(mapOf("id" to ::string, "kind" to enumeration(setOf("TALK_TO_NPC", "ENTER_AREA", "CATCH_SPECIES"))),
        mapOf("targetId" to nullable(::string), "speciesId" to nullable(::integer), "count" to ::integer))
    val quest = fields(mapOf("id" to ::string, "title" to ::string, "objectiveIds" to array(::string)), mapOf("rewardIds" to array(::string)))
    val reward = fields(mapOf("id" to ::string, "itemId" to ::integer, "quantity" to ::integer))
    val requirement = fields(mapOf("speciesId" to ::integer), mapOf("minLevel" to ::integer, "maxLevel" to ::integer, "shiny" to nullable(::boolean)))
    val grant = fields(mapOf("speciesId" to ::integer, "level" to ::integer), mapOf("shiny" to ::boolean, "formId" to ::integer,
        "heldItemId" to nullable(::integer), "moveIds" to array(::integer)))
    val offer = fields(mapOf("id" to ::string, "placementId" to ::string, "requiredPokemon" to requirement, "offeredPokemon" to grant),
        mapOf("onePerAccount" to ::boolean, "totalStock" to nullable(::integer)))
    val schedule = fields(mapOf("kind" to enumeration(setOf("DURATION_FROM_PUBLICATION", "FIXED_UTC"))),
        mapOf("durationSeconds" to nullable(::long), "startsAtEpochSeconds" to nullable(::long), "endsAtEpochSeconds" to nullable(::long)))
    fields(mapOf("schemaVersion" to ::integer, "eventId" to ::string, "revision" to ::long, "title" to ::string, "schedule" to schedule),
        mapOf("description" to ::string, "maps" to array(map), "placements" to array(placement), "areas" to array(area), "storyNodes" to array(node),
            "objectives" to array(objective), "quests" to array(quest), "rewards" to array(reward), "tradeOffers" to array(offer)))(root)
  }

  private fun validateTradeOffer(offer: JsonObject) {
    val required = offer.getAsJsonObject("requiredPokemon")
    val minimum = if (required.has("minLevel")) required.number("minLevel") else 1
    val maximum = if (required.has("maxLevel")) required.number("maxLevel") else 100
    require(required.number("speciesId") > 0 && minimum in 1..100 && maximum in minimum..100) { "Invalid trade requirement" }
    val granted = offer.getAsJsonObject("offeredPokemon")
    require(granted.number("speciesId") > 0 && granted.number("level") in 1..100) { "Invalid offered Pokémon" }
    require(!granted.has("formId") || granted.number("formId") >= 0) { "Invalid offered form" }
    require(optionalLong(granted, "heldItemId")?.let { it > 0 } != false) { "Invalid held item" }
    val moves = granted.getAsJsonArray("moveIds")?.map { it.asBigDecimal.intValueExact() } ?: emptyList()
    require(moves.size <= 4 && moves.all { it > 0 } && moves.distinct().size == moves.size) { "Use at most four distinct moves" }
    require(!offer.has("onePerAccount") || offer.get("onePerAccount").asBoolean) { "Trades must be one per account" }
    require(optionalLong(offer, "totalStock")?.let { it in 1..1000000 } != false) { "Stock must be within 1–1000000 or unlimited" }
  }

  private fun uuid(value: String) {
    require(value != "00000000-0000-0000-0000-000000000000" && runCatching { UUID.fromString(value).toString() == value }.getOrDefault(false)) { "Expected nonzero canonical UUID: $value" }
  }
}
