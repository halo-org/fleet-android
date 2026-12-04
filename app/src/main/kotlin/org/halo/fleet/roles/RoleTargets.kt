package org.halo.fleet.roles

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/*
 * Where a role parameter's target points in a role definition, as Fleet Web's
 * role-targets.js finds it.
 */

/** The target as a dotted path from the role, such as `tools.read.limit`. */
fun targetPath(target: JsonObject): String {
    val type = target.string("type")
    val base = when (type) {
        "model" -> listOf("model")
        "tool" -> listOf("tools", target.string("tool"))
        "toolkit" -> listOf("toolkits", target.string("toolkit"))
        "workspace" -> listOf("workspace")
        else -> listOf(type)
    }
    return (base + target.path()).joinToString(".") { it.orEmpty() }
}

/** The value the role configures where the target points, or null when it sets none. */
fun targetValue(role: JsonObject, target: JsonObject): JsonElement? {
    val root: JsonElement? = when (target.string("type")) {
        "model" -> role.objectAt("model")?.get("config")
        "tool" -> role.objectAt("tools")?.objectAt(target.string("tool"))?.get("config")
        "toolkit" -> role.objectAt("toolkits")?.objectAt(target.string("toolkit"))?.get("config")
        "workspace" -> role["workspace"]
        else -> null
    }
    return target.path().fold(root) { value, key -> (value as? JsonObject)?.get(key) }
}

private fun JsonObject.path(): List<String> =
    (this["path"] as? JsonArray).orEmpty().map { (it as? JsonPrimitive)?.content.orEmpty() }

internal fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

internal fun JsonObject.objectAt(key: String?): JsonObject? = key?.let { this[it] as? JsonObject }
