package com.arjunrenvon.pdfview

import android.graphics.Color
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

internal data class Point(val x: Float, val y: Float)
internal data class PageSize(val width: Float, val height: Float)
internal data class Signature(val strokes: List<List<Point>>, val ratio: Float) {
    fun toJson() = JSONObject().put("ratio", ratio.toDouble()).put("strokes", JSONArray().apply {
        strokes.forEach { stroke ->
            put(JSONArray().apply {
                stroke.forEach { put(JSONArray().put(it.x.toDouble()).put(it.y.toDouble())) }
            })
        }
    })

    companion object {
        fun fromJson(json: JSONObject): Signature {
            val strokes = json.getJSONArray("strokes")
            return Signature(List(strokes.length()) { index ->
                val stroke = strokes.getJSONArray(index)
                List(stroke.length()) {
                    val point = stroke.getJSONArray(it)
                    Point(point.getDouble(0).toFloat(), point.getDouble(1).toFloat())
                }
            }, json.getDouble("ratio").toFloat())
        }
    }
}

internal data class SavedSignature(val id: String, val created: Long, val signature: Signature)

internal data class TextStyle(
    val text: String = "",
    val size: Float = 18f,
    val color: Int = Color.rgb(16, 36, 68),
    val bold: Boolean = false,
    val italic: Boolean = false,
)

internal sealed interface MarkContent {
    data class Text(val style: TextStyle) : MarkContent
    data class Ink(val signature: Signature) : MarkContent
    data class Photo(val asset: String, val ratio: Float) : MarkContent
}

internal data class Mark(
    val page: Int,
    val pageSize: PageSize,
    val center: Point,
    val width: Float,
    val height: Float,
    val content: MarkContent,
    val rotation: Float = 0f,
    val id: String = UUID.randomUUID().toString(),
) {
    fun toJson(): JSONObject = JSONObject().put("id", id).put("page", page)
        .put("pw", pageSize.width.toDouble()).put("ph", pageSize.height.toDouble())
        .put("x", center.x.toDouble()).put("y", center.y.toDouble())
        .put("w", width.toDouble()).put("h", height.toDouble()).put("rotation", rotation.toDouble())
        .apply {
            when (val data = content) {
                is MarkContent.Text -> {
                    val style = data.style
                    put("type", "text").put("text", style.text).put("size", style.size.toDouble())
                        .put("color", style.color).put("bold", style.bold).put("italic", style.italic)
                }
                is MarkContent.Ink -> put("type", "signature").put("ink", data.signature.toJson())
                is MarkContent.Photo -> put("type", "photo").put("asset", data.asset).put("ratio", data.ratio.toDouble())
            }
        }

    companion object {
        fun fromJson(json: JSONObject): Mark = with(json) {
            Mark(
                getInt("page"), PageSize(getDouble("pw").toFloat(), getDouble("ph").toFloat()),
                Point(getDouble("x").toFloat(), getDouble("y").toFloat()), getDouble("w").toFloat(),
                getDouble("h").toFloat(), when (getString("type")) {
                    "text" -> MarkContent.Text(TextStyle(
                        getString("text"), getDouble("size").toFloat(), getInt("color"),
                        getBoolean("bold"), getBoolean("italic"),
                    ))
                    "signature" -> MarkContent.Ink(Signature.fromJson(getJSONObject("ink")))
                    "photo" -> MarkContent.Photo(getString("asset"), getDouble("ratio").toFloat())
                    else -> error("Unsupported annotation")
                }, optDouble("rotation", 0.0).toFloat(), getString("id"),
            )
        }
    }
}

internal data class PageNote(
    val page: Int,
    val text: String,
    val id: String = UUID.randomUUID().toString(),
)

internal data class Edits(
    val marks: List<Mark> = emptyList(),
    val description: String = "",
    val notes: List<PageNote> = emptyList(),
) {
    fun toJson() = JSONObject().put("description", description)
        .put("marks", JSONArray().apply { marks.forEach { put(it.toJson()) } })
        .put("notes", JSONArray().apply { notes.forEach {
            put(JSONObject().put("id", it.id).put("page", it.page).put("text", it.text))
        } })

    companion object {
        fun fromJson(json: JSONObject): Edits {
            val marks = json.getJSONArray("marks")
            val notes = json.getJSONArray("notes")
            return Edits(
                List(marks.length()) { Mark.fromJson(marks.getJSONObject(it)) },
                json.getString("description"),
                List(notes.length()) {
                    val note = notes.getJSONObject(it)
                    PageNote(note.getInt("page"), note.getString("text"), note.getString("id"))
                },
            )
        }
    }
}
