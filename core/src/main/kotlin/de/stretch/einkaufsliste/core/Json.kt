package de.stretch.einkaufsliste.core

import org.json.JSONArray
import org.json.JSONObject

/** Text eines Feldes oder null – auch bei JSON-null, das Android sonst als "null" liefert. */
internal fun JSONObject.text(key: String): String? = (opt(key) as? String)?.trim()?.ifEmpty { null }

internal fun JSONObject.obj(key: String): JSONObject = optJSONObject(key) ?: JSONObject()

internal fun JSONObject.number(key: String): Double? = (opt(key) as? Number)?.toDouble()

internal fun JSONArray?.items(): List<Any> =
    if (this == null) emptyList() else (0 until length()).mapNotNull { i -> opt(i)?.takeIf { it != JSONObject.NULL } }

internal fun JSONArray?.objects(): List<JSONObject> = items().filterIsInstance<JSONObject>()

/** Besucht alle Objekte eines JSON-Baums in Dokumentreihenfolge. visit = false: nicht weiter absteigen. */
internal fun walk(node: Any?, visit: (JSONObject) -> Boolean) {
    when (node) {
        is JSONArray -> for (i in 0 until node.length()) walk(node.opt(i), visit)
        is JSONObject -> if (visit(node)) for (key in node.keys()) walk(node.opt(key), visit)
    }
}

internal fun find(node: Any?, predicate: (JSONObject) -> Boolean): JSONObject? {
    var found: JSONObject? = null
    walk(node) { if (found == null && predicate(it)) found = it; found == null }
    return found
}
