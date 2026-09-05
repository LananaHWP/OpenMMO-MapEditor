package de.lananahwp.openmmo.mapeditor.eventstudio

import kotlin.test.*

class EventMapBindingTest {
  @Test fun `real server catalog binds Hoenn and Sinnoh outdoor and interior footprints`() {
    val text = javaClass.getResourceAsStream("/eventstudio/server-map-catalog-v1.json")!!.use { it.readBytes().toString(Charsets.UTF_8) }
    val catalog = EventMapCatalog.decode(text)
    val maps = EventBundleCodec.parse(text).asJsonObject.getAsJsonArray("maps").map { it.asJsonObject }
    val hoenn = maps.single { it.number("regionId") == 1 }
    assertTrue(catalog.bind(hoenn, EditorMapAddress.gba(1, 0, 17, "Route102", 50, 20)).verified)
    val outdoor = maps.single { it.number("regionId") == 3 && it.number("bankId") == 155 }
    val binding = catalog.bind(outdoor, EditorMapAddress(3, 155, 1, "MAP_HEADER_TWINLEAF_TOWN", 32, 32))
    assertEquals(EventTile(116, 885, 0), binding.toRuntime(binding.fromNds(20, 0, 21)))
    val interior = maps.single { it.number("regionId") == 3 && it.number("bankId") == 159 }
    val room = catalog.bind(interior, EditorMapAddress(3, 159, 1, "MAP_HEADER_TWINLEAF_TOWN_PLAYER_HOUSE_2F", 32, 32))
    assertEquals(EventTile(8, 4, 0), room.toRuntime(room.fromNds(8, 0, 4)))
  }

  @Test fun `Hoenn full catalog binding uses bank plus fifty and unverified frames cannot become runtime positions`() {
    val ref = EventBundleCodec.decode(EventBundleRoundTripTest.fixture()).snapshot().getAsJsonArray("maps")[0].asJsonObject
    ref.addProperty("regionId", 1); ref.addProperty("bankId", 53); ref.addProperty("mapId", 4); ref.addProperty("sourceKey", "hoenn-map")
    ref.getAsJsonObject("frame").apply { addProperty("runtimeFrame", "LOCAL_TILES"); addProperty("originX", 0); addProperty("originY", 0); addProperty("verified", false) }
    val catalog = EventMapCatalog.decode("{\"schemaVersion\":1,\"maps\":[$ref]}")
    val binding = catalog.bind(ref, EditorMapAddress.gba(1, 3, 4, "hoenn-map", 32, 32))
    assertFalse(binding.verified)
    assertEquals(EventTile(7, 9, 2), binding.fromNds(7, 2, 9))
    assertFailsWith<IllegalArgumentException> { binding.toRuntime(EventTile(7, 9, 2)) }
    assertFailsWith<IllegalArgumentException> { catalog.bind(ref, binding.editor.copy(sourceKey = "different-map")) }
    assertFailsWith<IllegalArgumentException> { catalog.bind(ref.deepCopy().apply { getAsJsonObject("frame").addProperty("originX", 32) }, binding.editor) }
  }

  @Test fun `NDS outdoor coordinates preserve elevation and add authoritative nonzero origin once`() {
    val bundle = EventBundleCodec.decode(EventBundleRoundTripTest.fixture())
    val ref = bundle.snapshot().getAsJsonArray("maps")[0].asJsonObject
    val catalog = EventMapCatalog.decode("{\"schemaVersion\":1,\"maps\":[$ref]}")
    val binding = catalog.bind(ref, EditorMapAddress(3, 1, 2, "synthetic-outdoor", 32, 32))
    assertEquals(EventTile(7, 9, 2), binding.fromNds(7, 2, 9))
    assertEquals(EventTile(327, 649, 2), binding.toRuntime(EventTile(7, 9, 2)))
    assertFailsWith<IllegalArgumentException> { catalog.bind(ref.deepCopy().apply { addProperty("catalogRevision", "stale") }, binding.editor) }
    assertFailsWith<IllegalArgumentException> { catalog.bind(ref, binding.editor.copy(width = 64)) }
    assertFailsWith<IllegalArgumentException> { catalog.bind(ref, binding.editor.copy(bankId = 4)) }
  }

  @Test fun `interior remains local and Hoenn offset uses explicit address adapter`() {
    val ref = EventBundleCodec.decode(EventBundleRoundTripTest.fixture()).snapshot().getAsJsonArray("maps")[0].asJsonObject
    ref.getAsJsonObject("frame").apply { addProperty("runtimeFrame", "LOCAL_TILES"); addProperty("originX", 0); addProperty("originY", 0) }
    val catalog = EventMapCatalog.decode("{\"schemaVersion\":1,\"maps\":[$ref]}")
    val binding = catalog.bind(ref, EditorMapAddress(3, 1, 2, "synthetic-outdoor", 32, 32))
    assertEquals(EventTile(7, 9, 2), binding.toRuntime(binding.fromNds(7, 2, 9)))
    assertEquals(53, EditorMapAddress.gba(1, 3, 4, "hoenn-map", 20, 20).bankId)
    assertEquals(3, EditorMapAddress.gba(0, 3, 4, "kanto-map", 20, 20).bankId)
  }
}
