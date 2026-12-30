package de.stretch.einkaufsliste.core

import org.json.JSONArray
import org.json.JSONObject

/** Wie weit der Einkauf für ein übernommenes Gericht ist */
enum class Purchase(val label: String) { LISTED("auf der Liste"), PARTLY("teilweise gekauft"), DONE("gekauft") }

/** Ein Termin, wie er beim Übernehmen im Kalender stand. Daran erkennt die App, was sich seither geändert hat. */
data class TakenEvent(
    /** Schlüssel des Termins, wie in [Share.event] */
    val event: String,
    /** Null: mit einer älteren Version übernommen und seither nicht im Kalender gesehen */
    val title: String? = null,
    val text: String = "",
    val servings: Int? = null,
    /** Was damals auf die Liste kam; null, wenn die App es nicht weiß */
    val items: List<ShoppingItem>? = null,
    /** Gekaufte Zutaten, die der Nutzer schon von der Liste geräumt hat, siehe [ShoppingList.key] */
    val bought: Set<String> = emptySet(),
    /** Unter diesen Namen hat er später noch etwas dafür auf die Liste gesetzt, etwa eine andere Fassung */
    val more: Set<String> = emptySet(),
) {
    val dishes: List<String> get() = items.orEmpty().flatMap { it.sources }.distinct()

    /** Stand vorher ein anderes Gericht im Termin, kann davon noch etwas Gekauftes auf der Liste stehen. */
    fun has(share: Share) = share.event == event && (items == null || share.dish in dishes || share.dish in more)

    /** Der Nutzer setzt [dish] noch einmal für diesen Termin auf die Liste. */
    fun again(dish: String) = if (items == null || dish in dishes) this else copy(more = more + dish)

    /** Merkt sich, was von [gone] gekauft wurde, bevor es von der Liste verschwindet. */
    fun buy(gone: List<ShoppingItem>): TakenEvent {
        val mine = gone.filter { i -> i.checked && i.shares.any(::has) }.map { ShoppingList.key(it.name) }
        return if (mine.isEmpty()) this else copy(bought = bought + mine)
    }

    /** Übernimmt, was für einen früheren Stand des Termins gekauft ist, soweit das Gericht es noch braucht. */
    fun with(bought: Set<String>?) = copy(bought = bought.orEmpty().intersect(items.orEmpty().map { ShoppingList.key(it.name) }.toSet()))

    companion object {
        /** Es zählt, was auf der Liste noch offen ist; Vorräte stehen dort nur zur Auswahl. [events] sind meist nur einer. */
        fun purchase(events: Collection<TakenEvent>, items: List<ShoppingItem>): Purchase {
            fun isMine(share: Share) = events.any { it.has(share) }
            val (done, open) = items.filter { i -> !i.home && i.shares.any(::isMine) }.partition { it.checked }
            if (open.isEmpty()) return Purchase.DONE
            val needs = events.flatMap { it.items.orEmpty() }
            /** Steht die ganze Menge wieder offen da, hat der Nutzer die Zutat noch einmal auf die Liste gesetzt, und der erste Einkauf zählt nicht mehr. */
            fun isBack(key: String) = open.any { i ->
                val now = i.shares.filter(::isMine).map { it.amount }
                ShoppingList.key(i.name) == key && (null in now || now.sumOf { it!! } >= needs.filter { it.unit == i.unit && ShoppingList.key(it.name) == key }.sumOf { it.amount ?: 0.0 } - ShoppingItem.MIN)
            }
            val bought = done.map { ShoppingList.key(it.name) } + events.flatMap { it.bought }
            return if (bought.all(::isBack)) Purchase.LISTED else Purchase.PARTLY
        }

        fun toJson(all: Collection<TakenEvent>): JSONArray = JSONArray().apply {
            all.forEach {
                put(JSONObject().put("termin", it.event).put("titel", it.title).put("text", it.text).put("personen", it.servings)
                    .put("posten", it.items?.let(ShoppingList::toJson)).put("gekauft", JSONArray(it.bought)).put("auch", JSONArray(it.more)))
            }
        }

        fun fromJson(json: JSONArray): List<TakenEvent> = json.objects().map { o ->
            // Titel und Text bleiben bis aufs Leerzeichen gleich, sonst sähe jeder Termin geändert aus.
            TakenEvent(o.getString("termin"), if (o.has("titel")) o.optString("titel") else null, o.optString("text"), o.number("personen")?.toInt(),
                o.optJSONArray("posten")?.let { ShoppingList.fromJson(it) }, o.optJSONArray("gekauft").items().map { it.toString() }.toSet(), o.optJSONArray("auch").items().map { it.toString() }.toSet())
        }
    }
}
