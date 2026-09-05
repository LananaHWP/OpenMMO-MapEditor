package de.lananahwp.openmmo.mapeditor.eventstudio

import com.google.gson.JsonObject

/** Portable native Studio JSON. Runtime publication state is never restored by this editor. */
class EventBundle internal constructor(private val content: JsonObject) {
  val isDraft: Boolean get() = true
  fun snapshot(): JsonObject = content.deepCopy()
}

internal fun JsonObject.text(key: String): String {
  val value = get(key)
  require(value != null && value.isJsonPrimitive && value.asJsonPrimitive.isString) { "Missing string $key" }
  return value.asString
}

internal fun JsonObject.number(key: String): Int {
  val value = get(key)
  require(value != null && value.isJsonPrimitive && value.asJsonPrimitive.isNumber) { "Missing integer $key" }
  return try { value.asBigDecimal.intValueExact() } catch (_: ArithmeticException) {
    throw IllegalArgumentException("$key must be an integer")
  }
}
