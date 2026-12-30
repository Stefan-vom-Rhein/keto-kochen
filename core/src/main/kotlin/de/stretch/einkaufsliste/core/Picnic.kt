package de.stretch.einkaufsliste.core

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.security.MessageDigest

data class PicnicRecipe(val id: String, val name: String, val info: String)

/**
 * Rezepte aus dem eigenen Picnic-Konto. Picnic bietet keine offizielle Schnittstelle; dies sind die Endpunkte der
 * Picnic-App, wie sie picnic-api von MRVDH (MIT, https://github.com/MRVDH/picnic-api) dokumentiert.
 * Nur lesend – der Warenkorb wird nie verändert.
 */
class Picnic(
    country: String,
    private var authKey: String? = null,
    private val base: String = "https://storefront-prod.${country.lowercase()}.picnicinternational.com/api/15",
    private val onAuthKey: (String) -> Unit = {},
) {
    private val language = when (country.uppercase()) { "DE" -> "de"; "FR" -> "fr"; else -> "nl" }

    private fun call(method: String, path: String, body: JSONObject? = null, extra: Map<String, String> = emptyMap()): HttpResponse {
        val headers = buildMap {
            put("User-Agent", "okhttp/4.9.0")
            put("Content-Type", "application/json; charset=UTF-8")
            put("Accept-Language", language)
            put("x-picnic-agent", "30100;1.254.0-15635;")
            put("x-picnic-did", "3C417201548B2E3B")
            authKey?.let { put("x-picnic-auth", it) }
            putAll(extra)
        }
        return http(method, base + path, headers, body?.toString())
    }

    /** Gibt true zurück, wenn noch ein SMS-Code nötig ist. */
    fun login(user: String, password: String): Boolean {
        authKey = null
        val md5 = MessageDigest.getInstance("MD5").digest(password.toByteArray()).joinToString("") { "%02x".format(it) }
        val response = call("POST", "/user/login", JSONObject().put("key", user).put("secret", md5).put("client_id", 30100))
        val key = response.header("x-picnic-auth") ?: error("Picnic hat keinen Zugangsschlüssel geliefert.")
        authKey = key
        if (JSONObject(response.body).optBoolean("second_factor_authentication_required")) {
            call("POST", "/user/2fa/generate", JSONObject().put("channel", "SMS"))
            return true
        }
        onAuthKey(key)
        return false
    }

    fun verify(code: String) {
        val key = call("POST", "/user/2fa/verify", JSONObject().put("otp", code)).header("x-picnic-auth")
            ?: error("Picnic hat keinen Zugangsschlüssel geliefert.")
        authKey = key
        onAuthKey(key)
    }

    private class Page(val tree: Any?, val rsc: RscPage?, val version: String?)

    private fun page(id: String): Page {
        val response = call("GET", "/pages/$id")
        val first = response.body.trimStart().firstOrNull()
        return if (first == '{' || first == '[') Page(JSONTokener(response.body).nextValue(), null, null)
        else RscPage(response.body).let { Page(it.root(), it, response.header("x-page-version")) }
    }

    fun savedRecipes(): List<PicnicRecipe> = tiles(page("saved-deep-dive-page-content").tree)

    fun suggestedRecipes(): List<PicnicRecipe> = tiles(page("meals-page-root").tree)

    fun search(query: String): List<PicnicRecipe> {
        val page = page("search-page-results?search_term=${query.enc()}&page_context=MEALS&is_recipe=true")
        val rsc = page.rsc ?: return tiles(page.tree)
        // Diese Variante lädt die Treffer über eine Server-Aktion nach, deren Kennung im Seitenskript steht.
        val params = find(page.tree) { it.has("searchSessionId") && it.has("searchId") } ?: return tiles(page.tree)
        val action = findAction(rsc) ?: return tiles(page.tree)
        val argument = JSONObject().put("requestedSorting", "RELEVANCE").put("searchQuery", query)
        mapOf("dayOffset" to "dayOffset", "entityType" to "requestedEntityType", "pageNavigationContext" to "pageNavigationContext",
            "searchId" to "searchId", "searchSessionId" to "searchSessionId").forEach { (to, from) -> params.opt(from)?.let { argument.put(to, it) } }
        val body = JSONObject().put("params", JSONArray().put(argument).toString())
        val result = call("POST", "/pages/action/${action.enc()}", body, page.version?.let { mapOf("X-Page-Version" to it) } ?: emptyMap())
        return tiles(RscPage(result.body).root())
    }

    private fun findAction(page: RscPage): String? {
        val cdn = JSONObject(call("GET", "/bootstrap").body).obj("in_app_feature_config")
            .text("client_component_cdn_base_url")?.trimEnd('/') ?: return null
        val pattern = Regex("""act_fetchSearchResults_[0-9a-f]+""")
        return page.chunks("search-page-content/results/index.tsx")
            .filterNot { it.startsWith("client-components.") || it.startsWith("shared-node_modules_") }
            .firstNotNullOfOrNull { chunk -> pattern.find(http("GET", "$cdn/$chunk.script.bundle").body)?.value }
    }

    fun recipe(id: String): Recipe = parseRecipe(id, page("selling-group-details-page?selling_group_id=${id.enc()}").tree)

    internal companion object {
        private const val RECIPE_SCHEMA = "/recipe/jsonschema/"

        fun clean(markdown: String?): String = markdown.orEmpty().replace(rx("""#\([^)]+\)"""), "")
            .replace("**", "").replace("__", "").replace('\u00a0', ' ').trim()

        private fun recipeContext(node: JSONObject): JSONObject? = node.obj("analytics").optJSONArray("contexts").objects()
            .firstOrNull { RECIPE_SCHEMA in it.optString("schema") && it.obj("data").has("recipe_id") }?.obj("data")

        private fun richTexts(node: Any?): List<Pair<String, String?>> = buildList {
            walk(node) { n ->
                val hidden = n.has("isHidden") && n.opt("isHidden") != false
                if (!hidden && n.optString("type") == "RICH_TEXT") clean(n.text("markdown")).takeIf { it.isNotEmpty() && it != ">" }
                    ?.let { add(it to n.text("textType")) }
                !hidden
            }
        }

        /** Rezeptkacheln beider Seitenformate, jedes Rezept einmal. */
        fun tiles(tree: Any?): List<PicnicRecipe> {
            val found = LinkedHashMap<String, PicnicRecipe>()
            walk(tree) { n ->
                val context = if (n.optString("type") == "PML") recipeContext(n) else null
                val label = n.obj("text").obj("title").text("text")
                val isTile = n.optString("sellableType") == "SELLING_GROUP" || n.optString("type") == "selling-group"
                if (context != null) {
                    val texts = richTexts(n.opt("pml"))
                    val name = context.text("recipe_name") ?: texts.firstOrNull { it.second == "SUBTITLE1" }?.first ?: texts.firstOrNull()?.first
                    val id = context.text("recipe_id")
                    if (name != null && id != null) {
                        val info = texts.dropWhile { it.first != name }.drop(1).joinToString(" · ") { it.first }
                        found.putIfAbsent(id, PicnicRecipe(id, name, info))
                    }
                    false
                } else if (isTile && label != null && n.text("id") != null) {
                    val text = n.obj("text")
                    val info = listOfNotNull(text.obj("subtitle").text("text")) + text.optJSONArray("tags").objects().mapNotNull { it.text("text") }
                    val id = n.text("id")!!
                    found.putIfAbsent(id, PicnicRecipe(id, label, info.joinToString(" · ")))
                    false
                } else true
            }
            return found.values.toList()
        }

        fun parseRecipe(id: String, tree: Any?): Recipe {
            val holder = find(tree) { it.optJSONObject("viewModel")?.has("header") == true }
            return if (holder != null) fromViewModel(holder.obj("viewModel")) else fromFusion(id, tree)
        }

        /** Benötigte Menge, sonst Packungsgröße mal Anzahl, sonst die Anzahl selbst. */
        private fun ingredient(name: String, needed: String?, pack: String?, count: Double, optional: Boolean): Ingredient {
            val amount = needed?.let { IngredientParser.parseAmount(it) }
                ?: pack?.let { IngredientParser.parseAmount(it) }?.let { it.first * count to it.second } ?: (count to "")
            return Ingredient(name, amount.first, amount.second, optional)
        }

        private fun fromViewModel(vm: JSONObject): Recipe {
            val content = vm.obj("content")
            var optional = false
            val ingredients = content.obj("ingredients").optJSONArray("items").objects().mapNotNull { item ->
                if (item.optString("type") == "section-title") optional = item.optString("section") in listOf("cupboard", "stockable", "variation")
                if (item.optString("type") != "ingredient") return@mapNotNull null
                val row = item.obj("row")
                val title = row.obj("title")
                val name = ((title.opt("prefix") as? String).orEmpty() + (title.opt("title") as? String).orEmpty()).trim()
                if (name.isEmpty()) null
                else ingredient(name, item.text("componentAmount"), item.text("packageAmount"), row.obj("stepper").number("count") ?: 1.0, optional)
            }
            val steps = content.obj("instructions").optJSONArray("steps").objects().map { clean(it.text("body")) }.filter { it.isNotEmpty() }
            val title = vm.obj("header").text("name") ?: vm.obj("title").text("name") ?: "Picnic-Rezept"
            return Recipe(title, vm.obj("header").number("portions")?.toInt(), ingredients, numbered(steps))
        }

        private fun fromFusion(id: String, tree: Any?): Recipe {
            val context = find(tree) { it.text("recipe_id") == id && it.opt("selling_units") is JSONArray && it.has("recipe_name") }
                ?: error("Picnic liefert dieses Rezept nicht oder hat das Format geändert.")
            val types = HashMap<String, String>()
            val tiles = HashMap<String, JSONObject>()
            walk(tree) { n ->
                if (n.optString("id") == "sellableContentState") n.obj("state").optJSONArray("ingredientsState").objects()
                    .forEach { s -> s.text("ingredientId")?.let { types[it] = s.optString("ingredientType") } }
                if (n.optString("type") == "PML" && "selling-unit-tile" in n.optString("id")) {
                    val units = n.obj("analytics").optJSONArray("contexts").objects()
                        .firstOrNull { RECIPE_SCHEMA in it.optString("schema") }?.obj("data")?.optJSONArray("selling_units").objects()
                    val key = units.singleOrNull()?.text("ingredient_id")
                        ?: Regex("""ingredient_id=([a-f0-9-]+)&""").find(n.obj("pml").toString())?.groupValues?.get(1)
                    if (key != null) tiles.putIfAbsent(key, n)
                }
                true
            }
            val ingredients = context.optJSONArray("selling_units").objects().distinctBy { it.text("ingredient_id") }.mapNotNull { unit ->
                val key = unit.text("ingredient_id")
                val texts = richTexts(tiles[key]?.opt("pml"))
                val name = texts.firstOrNull { it.second == "SUBTITLE1" }?.first ?: return@mapNotNull null
                val rest = texts.map { it.first }.filter { it != name }
                val needed = rest.firstOrNull { it.startsWith("(") && IngredientParser.parseAmount(it) != null }
                val pack = rest.firstOrNull { !it.startsWith("(") && IngredientParser.parseAmount(it)?.second?.isNotEmpty() == true }
                ingredient(name, needed, pack, unit.number("quantity") ?: 1.0, types[key] in listOf("CUPBOARD", "CORE_STOCKABLE"))
            }
            val section = find(tree) { it.optString("id") == "instructions-section" }
            val component = find(section) { it.obj("pml").has("component") }?.obj("pml")?.obj("component")
            val steps = component?.optJSONArray("children").objects().mapNotNull { step ->
                step.optJSONArray("children").objects().filter { it.optString("type") == "RICH_TEXT" }.getOrNull(1)?.let { clean(it.text("markdown")) }
            }
            return Recipe(context.text("recipe_name")!!, context.number("portions")?.toInt(), ingredients, numbered(steps))
        }

        private fun numbered(steps: List<String>) = steps.mapIndexed { i, s -> "${i + 1}. $s" }.joinToString("\n\n")
    }
}
