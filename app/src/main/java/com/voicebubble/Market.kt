package com.voicebubble

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * The community marketplace: packs and commands people publish, on Firebase (project voice-bubble-community, free
 * Spark plan). Anonymous sign-in (no account), Firestore through its REST API (no Firebase library needed).
 * The security rules (in the Firebase console) decide what anyone can do: only you can change or delete what you
 * published; one rating and one report per person; 3 reports hide a pack.
 */
object Market {
    private const val KEY = "AIzaSyC-XbZfi7tO3TCSd7jqOXrCRyJOCh92dQA"   // a Firebase web key: public by design
    private const val DB = "https://firestore.googleapis.com/v1/projects/voice-bubble-community/databases/(default)/documents"
    private const val DOC = "projects/voice-bubble-community/databases/(default)/documents"

    class Failure(message: String) : Exception(message)

    class Item(
        val id: String, val name: String, val icon: String, val about: String, val author: String, val kind: String,
        val tags: List<String>, val downloads: Int, val ratingSum: Int, val ratingCount: Int, val owner: String, val created: String,
    ) {
        val stars: Double get() = if (ratingCount == 0) 0.0 else ratingSum.toDouble() / ratingCount
    }

    // ---------------- sign-in (anonymous) ----------------

    private fun sp(c: Context) = c.getSharedPreferences("market", Context.MODE_PRIVATE)
    @Volatile private var token: String? = null
    @Volatile private var tokenUntil = 0L

    fun uid(c: Context): String? = sp(c).getString("uid", null)

    /** A fresh sign-in token (signs up once, then refreshes). */
    private fun auth(c: Context): String {
        token?.takeIf { System.currentTimeMillis() < tokenUntil }?.let { return it }
        val refresh = sp(c).getString("refresh", null)
        val o = if (refresh == null) {
            post("https://identitytoolkit.googleapis.com/v1/accounts:signUp?key=$KEY", JSONObject().put("returnSecureToken", true).toString(), null)
                .also { sp(c).edit().putString("uid", it.getString("localId")).putString("refresh", it.getString("refreshToken")).apply() }
                .let { JSONObject().put("id_token", it.getString("idToken")).put("expires_in", it.optString("expiresIn", "3600")) }
        } else {
            postForm("https://securetoken.googleapis.com/v1/token?key=$KEY", "grant_type=refresh_token&refresh_token=$refresh")
                .also { sp(c).edit().putString("uid", it.getString("user_id")).putString("refresh", it.getString("refresh_token")).apply() }
        }
        token = o.getString("id_token")
        tokenUntil = System.currentTimeMillis() + (o.optString("expires_in", "3600").toLongOrNull() ?: 3600) * 1000 - 120_000
        return token!!
    }

    // ---------------- browsing ----------------

    /** Everything visible (newest first). Searched on the phone: [query] matches name, about, author and tags. */
    fun list(c: Context, query: String = "", kind: String? = null): List<Item> {
        val q = JSONObject().put("structuredQuery", JSONObject()
            .put("from", JSONArray().put(JSONObject().put("collectionId", "packs")))
            .put("where", JSONObject().put("fieldFilter", JSONObject().put("field", JSONObject().put("fieldPath", "hidden"))
                .put("op", "EQUAL").put("value", JSONObject().put("booleanValue", false))))
            .put("select", JSONObject().put("fields", JSONArray(listOf("name", "icon", "about", "author", "kind", "tags", "downloads",
                "ratingSum", "ratingCount", "owner", "created").map { JSONObject().put("fieldPath", it) })))
            .put("limit", 300))
        val arr = JSONArray(raw("POST", "$DB:runQuery", q.toString(), auth(c)))
        val words = query.lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
        return (0 until arr.length()).mapNotNull { arr.getJSONObject(it).optJSONObject("document")?.let(::item) }
            .filter { kind == null || it.kind == kind }
            .filter { i -> words.all { w -> (i.name + " " + i.about + " " + i.author + " " + i.tags.joinToString(" ")).lowercase().contains(w) } }
            .sortedWith(compareByDescending<Item> { if (words.isEmpty()) it.created else "" }.thenByDescending { it.downloads })
    }

    private fun item(d: JSONObject): Item? = runCatching {
        val f = d.getJSONObject("fields")
        fun s(k: String) = f.optJSONObject(k)?.optString("stringValue").orEmpty()
        fun i(k: String) = f.optJSONObject(k)?.optString("integerValue")?.toIntOrNull() ?: 0
        Item(d.getString("name").substringAfterLast('/'), s("name"), s("icon"), s("about"), s("author"), s("kind"),
            f.optJSONObject("tags")?.optJSONObject("arrayValue")?.optJSONArray("values")?.let { a -> (0 until a.length()).map { a.getJSONObject(it).optString("stringValue") } } ?: emptyList(),
            i("downloads"), i("ratingSum"), i("ratingCount"), s("owner"), f.optJSONObject("created")?.optString("timestampValue").orEmpty())
    }.getOrNull()

    /** The pack itself (its code), counting the download. */
    fun get(c: Context, id: String): Community.Pack? {
        val t = auth(c)
        val d = JSONObject(raw("GET", "$DB/packs/$id?mask.fieldPaths=code", null, t))
        val code = d.optJSONObject("fields")?.optJSONObject("code")?.optString("stringValue") ?: return null
        runCatching {
            commit(t, JSONArray().put(JSONObject().put("transform", JSONObject().put("document", "$DOC/packs/$id")
                .put("fieldTransforms", JSONArray().put(JSONObject().put("fieldPath", "downloads").put("increment", JSONObject().put("integerValue", "1")))))))
        }
        return Community.fromCode(code)
    }

    // ---------------- publishing ----------------

    fun publish(c: Context, p: Community.Pack, kind: String, tags: List<String>): String {
        val t = auth(c)
        val id = "p" + System.currentTimeMillis() + (0..999).random()
        val fields = JSONObject()
            .put("owner", sv(uid(c)!!)).put("name", sv(p.name.take(40))).put("nameLower", sv(p.name.lowercase().take(40)))
            .put("icon", sv(p.icon.take(4))).put("about", sv(p.about.take(300))).put("author", sv(p.author.take(30)))
            .put("kind", sv(kind)).put("tags", JSONObject().put("arrayValue", JSONObject().put("values", JSONArray(tags.take(8).map { sv(it.take(20)) }))))
            .put("code", sv(Community.code(p))).put("downloads", iv(0)).put("ratingSum", iv(0)).put("ratingCount", iv(0))
            .put("reports", iv(0)).put("hidden", JSONObject().put("booleanValue", false))
        commit(t, JSONArray().put(JSONObject()
            .put("update", JSONObject().put("name", "$DOC/packs/$id").put("fields", fields))
            .put("updateTransforms", JSONArray().put(JSONObject().put("fieldPath", "created").put("setToServerValue", "REQUEST_TIME")))
            .put("currentDocument", JSONObject().put("exists", false))))
        return id
    }

    fun delete(c: Context, id: String) { raw("DELETE", "$DB/packs/$id", null, auth(c)) }

    // ---------------- ratings and reports ----------------

    /** 1 to 5 stars, once per person. */
    fun rate(c: Context, id: String, stars: Int) {
        val t = auth(c); val me = uid(c)!!
        commit(t, JSONArray()
            .put(JSONObject().put("update", JSONObject().put("name", "$DOC/packs/$id/ratings/$me").put("fields", JSONObject().put("stars", iv(stars))))
                .put("currentDocument", JSONObject().put("exists", false)))
            .put(JSONObject().put("transform", JSONObject().put("document", "$DOC/packs/$id").put("fieldTransforms", JSONArray()
                .put(JSONObject().put("fieldPath", "ratingSum").put("increment", iv(stars)))
                .put(JSONObject().put("fieldPath", "ratingCount").put("increment", iv(1)))))))
    }

    /** Reports a pack, once per person; the third report hides it. */
    fun report(c: Context, id: String, reason: String) {
        val t = auth(c); val me = uid(c)!!
        val d = JSONObject(raw("GET", "$DB/packs/$id?mask.fieldPaths=reports", null, t))
        val now = d.optJSONObject("fields")?.optJSONObject("reports")?.optString("integerValue")?.toIntOrNull() ?: 0
        val writes = JSONArray()
            .put(JSONObject().put("update", JSONObject().put("name", "$DOC/packs/$id/reports/$me").put("fields", JSONObject().put("reason", sv(reason.take(200)))))
                .put("currentDocument", JSONObject().put("exists", false)))
        val update = JSONObject().put("name", "$DOC/packs/$id").put("fields", JSONObject().put("reports", iv(now + 1)).apply {
            if (now + 1 >= 3) put("hidden", JSONObject().put("booleanValue", true))
        })
        writes.put(JSONObject().put("update", update).put("updateMask", JSONObject().put("fieldPaths",
            JSONArray(if (now + 1 >= 3) listOf("reports", "hidden") else listOf("reports")))))
        commit(t, writes)
    }

    // ---------------- creator name ----------------

    fun myName(c: Context): String = sp(c).getString("name", "")!!

    fun setName(c: Context, name: String) {
        val n = RobloxSafe.clean(name.trim().take(30)).text
        sp(c).edit().putString("name", n).apply()
        runCatching {
            val t = auth(c)
            raw("PATCH", "$DB/profiles/${uid(c)}?updateMask.fieldPaths=name", JSONObject().put("fields", JSONObject().put("name", sv(n))).toString(), t)
        }
    }

    // ---------------- HTTP ----------------

    private fun sv(s: String) = JSONObject().put("stringValue", s)
    private fun iv(n: Int) = JSONObject().put("integerValue", n.toString())

    private fun commit(token: String, writes: JSONArray) = raw("POST", "$DB:commit", JSONObject().put("writes", writes).toString(), token)

    private fun post(url: String, body: String, token: String?) = JSONObject(raw("POST", url, body, token))

    private fun postForm(url: String, body: String): JSONObject {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.requestMethod = "POST"; conn.doOutput = true; conn.connectTimeout = 8000; conn.readTimeout = 10000
        conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
        conn.outputStream.use { it.write(body.toByteArray()) }
        if (conn.responseCode !in 200..299) throw Failure("Couldn't sign in (${conn.responseCode})")
        return JSONObject(conn.inputStream.bufferedReader().readText())
    }

    private fun raw(method: String, url: String, body: String?, token: String?): String {
        val conn = try { URL(url).openConnection() as HttpURLConnection } catch (e: Exception) { throw Failure("No internet") }
        try {
            conn.requestMethod = if (method == "PATCH") "POST" else method
            if (method == "PATCH") conn.setRequestProperty("X-HTTP-Method-Override", "PATCH")
            conn.connectTimeout = 8000; conn.readTimeout = 15000
            token?.let { conn.setRequestProperty("Authorization", "Bearer $it") }
            if (body != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json")
                conn.outputStream.use { it.write(body.toByteArray()) }
            }
            val code = conn.responseCode
            if (code !in 200..299) {
                val err = runCatching { conn.errorStream?.bufferedReader()?.readText() }.getOrNull().orEmpty()
                throw Failure(when {
                    code == 403 && "already exists" in err.lowercase() -> "You already did that"
                    code == 403 || "PERMISSION_DENIED" in err -> "Not allowed (you may have already rated or reported this)"
                    code == 409 -> "You already did that"
                    code == 404 -> "It's not there any more"
                    else -> "The marketplace didn't answer ($code)"
                })
            }
            return conn.inputStream.bufferedReader().readText()
        } catch (e: Failure) { throw e
        } catch (e: java.io.IOException) { throw Failure("No internet")
        } finally { conn.disconnect() }
    }
}
