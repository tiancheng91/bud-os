package net.appsvc.bud.learning

import mobile.Mobile
import org.json.JSONArray
import org.json.JSONObject

internal data class Lesson(val skill: String, val topic: String, val text: String, val pauseMs: Int)

/** Only UI labels and the current activity list cross the bridge. */
internal object Lessons {
    private fun labels(rows: JSONArray) = (0 until rows.length()).associate { i ->
        val row = rows.getJSONObject(i)
        row.getString("id") to row.getString("name")
    }
    private val catalog = JSONObject(Mobile.lessonCatalog(0))
    val skills = labels(catalog.getJSONArray("skills"))
    val topics = labels(catalog.getJSONArray("topics"))
    fun recommended(months: Int): Set<String> {
        val rows = JSONObject(Mobile.lessonCatalog(months)).getJSONArray("skills")
        return (0 until rows.length()).map { rows.getJSONObject(it) }
            .filter { it.getBoolean("recommended") }.map { it.getString("id") }.toSet()
    }
    fun steps(plan: JSONObject): List<Lesson> {
        val rows = plan.getJSONArray("steps")
        return (0 until rows.length()).map {
            val v = rows.getJSONObject(it)
            Lesson(v.getString("skill"), v.getString("topic"), v.getString("text"), v.getInt("pauseMs"))
        }
    }
}
