package net.akakitune87.consolelauncher.ui

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

/**
 * SharedPreferences "console" の読み書き。
 * WebView 版（bridge.js）が JSON.stringify した文字列で保存しているので、ここも同じ JSON 表現を使う。
 * 例: fx = "\"mid\"", haptics = "true", geoRadius = "500", dock = "[\"pkg/cls\",...]"
 */
class Prefs(private val sp: SharedPreferences) {

    fun json(key: String): Any? {
        val raw = sp.getString(key, null) ?: return null
        return runCatching { JSONTokener(raw).nextValue() }.getOrNull()?.takeIf { it != JSONObject.NULL }
    }

    fun str(key: String, def: String) = json(key) as? String ?: def
    fun bool(key: String, def: Boolean) = json(key) as? Boolean ?: def
    fun num(key: String, def: Double) = (json(key) as? Number)?.toDouble() ?: def

    fun strList(key: String): List<String>? = (json(key) as? JSONArray)?.let { a ->
        (0 until a.length()).mapNotNull { a.opt(it) as? String }
    }

    fun putStr(key: String, v: String) = putRaw(key, JSONObject.quote(v))
    fun putBool(key: String, v: Boolean) = putRaw(key, v.toString())
    fun putStrList(key: String, v: List<String>) = putRaw(key, JSONArray(v).toString())
    fun putRaw(key: String, json: String) { sp.edit().putString(key, json).apply() }

    // ---- フォルダ: [{id,name,apps:[key]}] ----
    data class Folder(val id: String, val name: String, val apps: List<String>)

    fun folders(): List<Folder>? = (json("folders") as? JSONArray)?.let { a ->
        (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            val apps = o.optJSONArray("apps")?.let { x -> (0 until x.length()).mapNotNull { x.opt(it) as? String } } ?: emptyList()
            Folder(o.optString("id"), o.optString("name"), apps)
        }
    }

    fun putFolders(list: List<Folder>) = putRaw("folders", JSONArray(list.map {
        JSONObject().put("id", it.id).put("name", it.name).put("apps", JSONArray(it.apps))
    }).toString())
}
