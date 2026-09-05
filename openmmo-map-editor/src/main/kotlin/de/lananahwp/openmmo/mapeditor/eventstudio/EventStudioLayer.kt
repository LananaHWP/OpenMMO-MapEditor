package de.lananahwp.openmmo.mapeditor.eventstudio

import com.google.gson.JsonNull
import com.google.gson.JsonObject

/** Edits commit atomically after bounded validation. Opaque nodes and identities remain untouched. */
class EventStudioLayer(bundle: EventBundle) {
  var bundle: EventBundle = bundle
    private set
  var dirty: Boolean = false
    private set
  var onChanged: () -> Unit = {}

  fun editPlacement(id: String, x: Int, y: Int, elevation: Int, spriteRegion: Int, graphicsId: Int) = change { root ->
    item(root, "placements", id).apply {
      addProperty("x", x); addProperty("y", y); addProperty("elevation", elevation)
      addProperty("spriteRegion", spriteRegion); addProperty("graphicsId", graphicsId)
    }
  }

  fun movePlacement(id: String, x: Int, y: Int, elevation: Int) = change { root ->
    item(root, "placements", id).apply { addProperty("x", x); addProperty("y", y); addProperty("elevation", elevation) }
  }
  fun rotatePlacement(id: String) = change { root ->
    item(root, "placements", id).apply {
      val facings = listOf("NORTH", "EAST", "SOUTH", "WEST")
      addProperty("facing", facings[(facings.indexOf(text("facing")) + 1) % 4])
    }
  }
  fun setSprite(id: String, region: Int, graphics: Int) = change { root ->
    item(root, "placements", id).apply { addProperty("spriteRegion", region); addProperty("graphicsId", graphics) }
  }
  fun setText(id: String, text: String) = change { root ->
    item(root, "storyNodes", id).apply {
      require(text("kind") in EventBundleCodec.editableNodeKinds) { "Unsupported node is read-only" }
      addProperty("text", text)
    }
  }
  fun setDuration(seconds: Long) = change { root ->
    root.getAsJsonObject("schedule").apply {
      addProperty("kind", "DURATION_FROM_PUBLICATION"); addProperty("durationSeconds", seconds)
      add("startsAtEpochSeconds", JsonNull.INSTANCE); add("endsAtEpochSeconds", JsonNull.INSTANCE)
    }
  }
  fun editArea(id: String, x: Int, y: Int, width: Int, height: Int, method: String, entries: String) = change { root ->
    item(root, "areas", id).apply {
      addProperty("x", x); addProperty("y", y); addProperty("width", width); addProperty("height", height)
      addProperty("method", method); add("entries", EventBundleCodec.parse(entries))
    }
  }
  fun editOffer(id: String, required: String, offered: String, stock: Int?) = change { root ->
    item(root, "tradeOffers", id).apply {
      val requiredPokemon = EventBundleCodec.parse(required).asJsonObject
      val offeredPokemon = EventBundleCodec.parse(offered).asJsonObject
      require(requiredPokemon.number("speciesId") > 0 && requiredPokemon.number("minLevel") in 1..100 && requiredPokemon.number("maxLevel") in requiredPokemon.number("minLevel")..100) { "Invalid trade requirement" }
      require(offeredPokemon.number("speciesId") > 0 && offeredPokemon.number("level") in 1..100) { "Invalid offered Pokémon" }
      require(stock == null || stock > 0) { "Stock must be positive or unlimited" }
      add("requiredPokemon", requiredPokemon); add("offeredPokemon", offeredPokemon)
      addProperty("onePerAccount", true)
      if (stock == null) add("totalStock", JsonNull.INSTANCE) else addProperty("totalStock", stock)
    }
  }
  fun deletePlacement(id: String) = change { root ->
    require(root.getAsJsonArray("tradeOffers").none { it.asJsonObject.get("placementId")?.asString == id } &&
        root.getAsJsonArray("objectives").none { it.asJsonObject.get("targetId")?.takeUnless { value -> value.isJsonNull }?.asString == id }) { "Remove the NPC's trade/objective references in native Studio before deleting it" }
    val placement = item(root, "placements", id)
    require(placement.get("interactionRootId")?.takeUnless { it.isJsonNull } == null) { "This NPC owns a story root; remove or reassign the story in native Studio before deleting it" }
    root.getAsJsonArray("placements").remove(placement)
    root.getAsJsonArray("storyNodes").forEach { node ->
      val obj = node.asJsonObject
      if (obj.get("speakerPlacementId")?.takeUnless { it.isJsonNull }?.asString == id) {
        require(obj.text("kind") in EventBundleCodec.editableNodeKinds) { "Unsupported node references this NPC; read-only" }
        obj.add("speakerPlacementId", JsonNull.INSTANCE)
      }
    }
  }
  fun markSaved() { dirty = false; onChanged() }
  private fun change(edit: (JsonObject) -> Unit) {
    val copy = bundle.snapshot()
    edit(copy)
    EventBundleCodec.validate(copy)
    bundle = EventBundle(copy)
    dirty = true
    onChanged()
  }
  private fun item(root: JsonObject, key: String, id: String): JsonObject =
      root.getAsJsonArray(key).map { it.asJsonObject }.singleOrNull { it.text("id") == id }
          ?: throw IllegalArgumentException("Missing $key object $id")
}
