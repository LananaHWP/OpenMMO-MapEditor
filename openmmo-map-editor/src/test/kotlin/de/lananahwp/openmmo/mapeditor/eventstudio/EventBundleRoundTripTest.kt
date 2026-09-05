package de.lananahwp.openmmo.mapeditor.eventstudio

import com.google.gson.JsonParser
import kotlin.test.*

class EventBundleRoundTripTest {
  @Test fun `imports reject coerced primitive and container types throughout the native schema`() {
    val source = javaClass.getResource("/eventstudio/researcher-v1.json")!!.readText()
    for ((path, json) in listOf(
        "description" to "12", "revision" to "\"0\"", "revision" to "0.0", "title" to "true", "schedule/kind" to "false",
        "maps/0/frame/verified" to "\"true\"", "placements/0/name" to "12", "placements/0/showMapMarker" to "1",
        "placements/0/interactionRootId" to "false", "areas/0/showMapMarker" to "null", "areas/0/entries" to "{}",
        "storyNodes/0/text" to "12", "storyNodes/0/speakerPlacementId" to "1", "storyNodes/0/choices" to "null",
        "objectives/0/kind" to "\"FUTURE_OBJECTIVE\"", "objectives/0/speciesId" to "\"95\"", "objectives/0/count" to "1.5",
        "quests/0/title" to "false", "quests/0/objectiveIds" to "[1]", "quests/0/rewardIds" to "null",
        "rewards/0/itemId" to "\"1\"", "rewards/0/quantity" to "1.0", "rewards/0/quantity" to "2147483648", "placements" to "{}")) {
      val root = JsonParser.parseString(source).asJsonObject
      val segments = path.split('/')
      val parent = segments.dropLast(1).fold(root as com.google.gson.JsonElement) { node, key ->
        if (node.isJsonArray) node.asJsonArray[key.toInt()] else node.asJsonObject.get(key)
      }.asJsonObject
      parent.add(segments.last(), JsonParser.parseString(json))
      assertFailsWith<IllegalArgumentException>("$path=$json") { EventBundleCodec.decode(root.toString()) }
    }
    for (path in listOf("quests" to "objectiveIds", "rewards" to "quantity", "objectives" to "kind")) {
      val root = JsonParser.parseString(source).asJsonObject
      root.getAsJsonArray(path.first)[0].asJsonObject.remove(path.second)
      assertFailsWith<IllegalArgumentException>("Missing ${path.first}.${path.second}") { EventBundleCodec.decode(root.toString()) }
    }
  }

  @Test fun `malformed offer primitive types and bounds are rejected without changing the draft`() {
    val text = javaClass.getResource("/eventstudio/trader-v1.json")!!.readText()
    for ((part, key, json) in listOf(
        Triple("requiredPokemon", "shiny", "\"yes\""), Triple("requiredPokemon", "shiny", "1"),
        Triple("requiredPokemon", "minLevel", "null"), Triple("offeredPokemon", "shiny", "\"false\""),
        Triple("offeredPokemon", "shiny", "null"), Triple("offeredPokemon", "formId", "\"0\""),
        Triple("offeredPokemon", "formId", "1.5"), Triple("offeredPokemon", "formId", "-1"),
        Triple("offeredPokemon", "heldItemId", "\"4\""), Triple("offeredPokemon", "heldItemId", "0"),
        Triple("offeredPokemon", "moveIds", "\"oops\""), Triple("offeredPokemon", "moveIds", "null"),
        Triple("offeredPokemon", "moveIds", "[\"33\"]"), Triple("offeredPokemon", "moveIds", "[33.5]"),
        Triple("offeredPokemon", "moveIds", "[33,33]"), Triple("offeredPokemon", "moveIds", "[1,2,3,4,5]"))) {
      val layer = EventStudioLayer(EventBundleCodec.decode(text))
      val before = layer.bundle.snapshot()
      val offer = before.getAsJsonArray("tradeOffers")[0].asJsonObject.deepCopy()
      offer.getAsJsonObject(part).add(key, JsonParser.parseString(json))
      assertFailsWith<IllegalArgumentException>("$part.$key=$json") {
        layer.editOffer(offer.get("id").asString, offer.get("requiredPokemon").toString(), offer.get("offeredPokemon").toString(), 25)
      }
      assertEquals(before, layer.bundle.snapshot()); assertFalse(layer.dirty)
    }
    for ((key, json) in listOf("onePerAccount" to "\"true\"", "onePerAccount" to "null", "onePerAccount" to "false",
        "totalStock" to "\"25\"", "totalStock" to "0", "totalStock" to "1000001", "totalStock" to "1.5")) {
      val root = JsonParser.parseString(text).asJsonObject
      root.getAsJsonArray("tradeOffers")[0].asJsonObject.add(key, JsonParser.parseString(json))
      assertFailsWith<IllegalArgumentException>("$key=$json") { EventBundleCodec.decode(root.toString()) }
    }
  }

  @Test fun `advanced offer fields survive edits and null defaults stay portable`() {
    val layer = EventStudioLayer(EventBundleCodec.decode(javaClass.getResource("/eventstudio/trader-v1.json")!!.readText()))
    val offer = layer.bundle.snapshot().getAsJsonArray("tradeOffers")[0].asJsonObject
    val required = offer.getAsJsonObject("requiredPokemon").deepCopy().apply { addProperty("shiny", true) }
    val granted = offer.getAsJsonObject("offeredPokemon").deepCopy().apply {
      addProperty("formId", 1); addProperty("heldItemId", 4); add("moveIds", JsonParser.parseString("[1,33,45,85]"))
    }
    layer.editOffer(offer.get("id").asString, required.toString(), granted.toString(), 1000000)
    val result = EventBundleCodec.decode(EventBundleCodec.encode(layer.bundle)).snapshot().getAsJsonArray("tradeOffers")[0].asJsonObject
    assertEquals(required, result.get("requiredPokemon")); assertEquals(granted, result.get("offeredPokemon"))
    required.add("shiny", com.google.gson.JsonNull.INSTANCE); granted.add("heldItemId", com.google.gson.JsonNull.INSTANCE)
    granted.add("moveIds", JsonParser.parseString("[]")); granted.addProperty("shiny", false)
    layer.editOffer(offer.get("id").asString, required.toString(), granted.toString(), null)
    val cleared = layer.bundle.snapshot().getAsJsonArray("tradeOffers")[0].asJsonObject
    assertEquals(required, cleared.get("requiredPokemon")); assertEquals(granted, cleared.get("offeredPokemon"))
    assertTrue(cleared.get("totalStock").isJsonNull)
  }

  @Test fun `absent native defaults remain absent and nullable fields retain null`() {
    val root = JsonParser.parseString(javaClass.getResource("/eventstudio/trader-v1.json")!!.readText()).asJsonObject
    root.remove("description")
    root.getAsJsonArray("storyNodes").forEach { node ->
      listOf("text", "choices", "speakerPlacementId", "nextNodeId").forEach(node.asJsonObject::remove)
      node.asJsonObject.add("objectiveId", com.google.gson.JsonNull.INSTANCE)
    }
    val offer = root.getAsJsonArray("tradeOffers")[0].asJsonObject
    listOf("minLevel", "maxLevel", "shiny").forEach(offer.getAsJsonObject("requiredPokemon")::remove)
    listOf("shiny", "formId", "heldItemId", "moveIds").forEach(offer.getAsJsonObject("offeredPokemon")::remove)
    offer.remove("onePerAccount"); offer.remove("totalStock")
    assertEquals(root, EventBundleCodec.decode(EventBundleCodec.encode(EventBundleCodec.decode(root.toString()))).snapshot())
  }

  @Test fun `editor enforces native schedule elevation vocabulary and text limits`() {
    val layer = EventStudioLayer(EventBundleCodec.decode(fixture()))
    val before = EventBundleCodec.encode(layer.bundle)
    for (elevation in listOf(-1, 256)) assertFailsWith<IllegalArgumentException> { layer.movePlacement(NPC_ID, 4, 5, elevation) }
    assertFailsWith<IllegalArgumentException> { layer.setDuration(366L * 86400 + 1) }
    assertEquals(before, EventBundleCodec.encode(layer.bundle))
    assertFailsWith<IllegalArgumentException> { EventBundleCodec.decode(fixture().replace("\"kind\":\"COMPLETE\"", "\"kind\":\"FUTURE_NODE\"")) }
    assertFailsWith<IllegalArgumentException> { EventBundleCodec.decode(fixture().replace("\"description\":", "\"unknown\":1,\"description\":")) }
    assertFailsWith<IllegalArgumentException> { EventBundleCodec.decode(fixture().replace("\"startsAtEpochSeconds\":null", "\"startsAtEpochSeconds\":1")) }
    val longTitle = JsonParser.parseString(fixture()).asJsonObject.apply { addProperty("title", "a".repeat(1024)) }
    assertEquals(1024, EventBundleCodec.decode(longTitle.toString()).snapshot().get("title").asString.length)
  }

  @Test fun `canonical native fixtures round trip through editor including fractional encounter weights`() {
    for (name in listOf("trader-v1", "researcher-v1")) {
      val text = javaClass.getResource("/eventstudio/$name.json")!!.readText()
      val layer = EventStudioLayer(EventBundleCodec.decode(text))
      assertEquals(JsonParser.parseString(text), JsonParser.parseString(EventBundleCodec.encode(layer.bundle)))
      val before = layer.bundle.snapshot()
      val npc = before.getAsJsonArray("placements")[0].asJsonObject
      layer.editPlacement(npc.get("id").asString, 6, 7, 1, 3, 42)
      layer.rotatePlacement(npc.get("id").asString)
      val node = before.getAsJsonArray("storyNodes")[0].asJsonObject
      layer.setText(node.get("id").asString, "Merci! Échange pour Onix.")
      if (name == "researcher-v1") {
        val area = before.getAsJsonArray("areas")[0].asJsonObject
        layer.editArea(area.get("id").asString, 9, 9, 7, 6, "WALK", "[{\"speciesId\":280,\"minLevel\":12,\"maxLevel\":16,\"weight\":0.75},{\"speciesId\":74,\"minLevel\":10,\"maxLevel\":14,\"weight\":0.25}]")
      } else {
        val offer = before.getAsJsonArray("tradeOffers")[0].asJsonObject
        val offered = offer.getAsJsonObject("offeredPokemon").deepCopy().apply { addProperty("level", 25) }
        layer.editOffer(offer.get("id").asString, offer.get("requiredPokemon").toString(), offered.toString(), 20)
      }
      layer.setDuration(86400)
      for (key in listOf("eventId", "revision", "maps", "quests", "rewards", "objectives")) assertEquals(before.get(key), layer.bundle.snapshot().get(key), key)
      val output = java.io.File("build/event-studio-proof/$name-editor.json").apply { parentFile.mkdirs() }
      output.writeText(EventBundleCodec.encode(layer.bundle), Charsets.UTF_8)
      assertTrue(EventBundleCodec.read(output).isDraft)
    }
  }

  @Test fun `import and export preserve native authored data and long revisions as a draft`() {
    val bundle = EventBundleCodec.decode(fixture())
    assertTrue(bundle.isDraft)
    assertEquals(JsonParser.parseString(fixture()), JsonParser.parseString(EventBundleCodec.encode(bundle)))
    assertEquals(9007199254740993L, bundle.snapshot().get("revision").asLong)
  }

  @Test fun `sidecar edits preserve stable identities references schedule and opaque nodes`() {
    val layer = EventStudioLayer(EventBundleCodec.decode(fixture()))
    val before = layer.bundle.snapshot()
    val id = before.getAsJsonArray("placements")[0].asJsonObject.get("id").asString
    layer.movePlacement(id, 7, 9, 2)
    layer.rotatePlacement(id)
    layer.setSprite(id, 3, 42)
    layer.setText("10000000-0000-4000-8000-000000000002", "Échange pour Onix !")
    layer.editArea("10000000-0000-4000-8000-000000000003", 2, 3, 4, 5, "WALK", "[{\"speciesId\":95,\"minLevel\":10,\"maxLevel\":15,\"weight\":7}]")
    layer.setDuration(86400)
    val result = EventBundleCodec.decode(EventBundleCodec.encode(layer.bundle)).snapshot()
    val npc = result.getAsJsonArray("placements")[0].asJsonObject
    assertEquals(id, npc.get("id").asString)
    assertEquals(7, npc.get("x").asInt)
    assertEquals(9, npc.get("y").asInt)
    assertEquals(2, npc.get("elevation").asInt)
    assertEquals("WEST", npc.get("facing").asString)
    assertEquals(42, npc.get("graphicsId").asInt)
    assertEquals("Échange pour Onix !", result.getAsJsonArray("storyNodes")[0].asJsonObject.get("text").asString)
    assertEquals(before.getAsJsonArray("storyNodes")[1], result.getAsJsonArray("storyNodes")[1])
    for (key in listOf("quests", "rewards", "tradeOffers", "objectives", "maps", "schedule"))
      assertEquals(before.get(key), result.get(key), key)
    assertFailsWith<IllegalArgumentException> { layer.setText("10000000-0000-4000-8000-000000000004", "overwrite") }
    assertFailsWith<IllegalArgumentException> { layer.deletePlacement(id) }
    val withUnreferenced = layer.bundle.snapshot()
    val extra = withUnreferenced.getAsJsonArray("placements")[0].asJsonObject.deepCopy().apply {
      addProperty("id", "10000000-0000-4000-8000-000000000006"); add("interactionRootId", com.google.gson.JsonNull.INSTANCE)
    }
    withUnreferenced.getAsJsonArray("placements").add(extra)
    val deletableLayer = EventStudioLayer(EventBundleCodec.decode(withUnreferenced.toString()))
    deletableLayer.deletePlacement(extra.get("id").asString)
    assertEquals(layer.bundle.snapshot(), deletableLayer.bundle.snapshot())
  }

  @Test fun `bounded decoder rejects schema counts nesting duplicates and oversized input`() {
    assertFailsWith<IllegalArgumentException> { EventBundleCodec.decode(fixture().replace("\"schemaVersion\":1", "\"schemaVersion\":2")) }
    assertFailsWith<IllegalArgumentException> { EventBundleCodec.decode(" ".repeat(256 * 1024 + 1)) }
    assertFailsWith<IllegalArgumentException> { EventBundleCodec.decode("[".repeat(40) + "0" + "]".repeat(40)) }
    assertFailsWith<IllegalArgumentException> { EventBundleCodec.decode(fixture().replace("\"schemaVersion\":1", "\"schemaVersion\":1,\"schemaVersion\":1")) }
    for ((field, count) in listOf("placements" to 65, "areas" to 17, "storyNodes" to 129)) {
      val root = JsonParser.parseString(fixture()).asJsonObject
      val array = root.getAsJsonArray(field)
      val item = array[0]
      array.asList().clear()
      repeat(count) { array.add(item.deepCopy()) }
      assertFailsWith<IllegalArgumentException>(field) { EventBundleCodec.decode(root.toString()) }
    }
  }

  @Test fun `invalid edits including unpaired surrogates are atomic`() {
    val layer = EventStudioLayer(EventBundleCodec.decode(fixture()))
    val before = EventBundleCodec.encode(layer.bundle)
    assertFailsWith<IllegalArgumentException> { layer.movePlacement(NPC_ID, -1, 5, 0) }
    assertEquals(before, EventBundleCodec.encode(layer.bundle))
    assertFailsWith<IllegalArgumentException> { layer.setText("10000000-0000-4000-8000-000000000002", "\uD800") }
    assertEquals(before, EventBundleCodec.encode(layer.bundle))
  }

  companion object {
    const val NPC_ID = "10000000-0000-4000-8000-000000000001"
    fun fixture() = """{
      "schemaVersion":1,"eventId":"10000000-0000-4000-8000-000000000000","revision":9007199254740993,
      "title":"Synthetic event","description":"Authored café text",
      "schedule":{"kind":"DURATION_FROM_PUBLICATION","durationSeconds":86400,"startsAtEpochSeconds":null,"endsAtEpochSeconds":null},
      "maps":[{"id":"10000000-0000-4000-8000-000000000005","regionId":3,"bankId":1,"mapId":2,"catalogRevision":"fixture-1","sourceKey":"synthetic-outdoor","frame":{"originX":320,"originY":640,"width":32,"height":32,"runtimeFrame":"GLOBAL_TILES","verified":true}}],
      "placements":[{"id":"$NPC_ID","mapRefId":"10000000-0000-4000-8000-000000000005","name":"Trader","x":4,"y":5,"elevation":0,"spriteRegion":3,"graphicsId":1,"facing":"SOUTH","interactionRootId":"10000000-0000-4000-8000-000000000002","showMapMarker":true}],
      "areas":[{"id":"10000000-0000-4000-8000-000000000003","mapRefId":"10000000-0000-4000-8000-000000000005","name":"Outbreak","x":1,"y":1,"width":3,"height":3,"method":"WALK","entries":[{"speciesId":95,"minLevel":5,"maxLevel":10,"weight":1}],"showMapMarker":true}],
      "storyNodes":[{"id":"10000000-0000-4000-8000-000000000002","kind":"SAY","text":"Bonjour !","speakerPlacementId":"$NPC_ID","nextNodeId":"10000000-0000-4000-8000-000000000004","choices":[]},{"id":"10000000-0000-4000-8000-000000000004","kind":"COMPLETE","text":"Keep this completion node"}],
      "objectives":[],"quests":[],"rewards":[],"tradeOffers":[]
    }"""
  }
}
