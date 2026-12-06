package dev.markerassembly

import android.content.res.AssetManager
import org.json.JSONObject
import java.util.Locale

enum class InspectionAction { CLOCKWISE, COUNTERCLOCKWISE, PART, ALL, OFF }

/** Board x points right and y points down in the front view. */
class HandsetRotation(turns: Int) {
    private val cosine = intArrayOf(1, 0, -1, 0)[Math.floorMod(turns, 4)]
    private val sine = intArrayOf(0, 1, 0, -1)[Math.floorMod(turns, 4)]
    fun x(x: Double, y: Double) = cosine * x - sine * y
    fun y(x: Double, y: Double) = sine * x + cosine * y
    fun inverseX(x: Double, y: Double) = cosine * x + sine * y
    fun inverseY(x: Double, y: Double) = -sine * x + cosine * y
}

data class HandsetPoint(val x: Double, val y: Double, val z: Double)
data class HandsetLength(val start: HandsetPoint, val end: HandsetPoint, val edgeX: Double) {
    val span get() = end.y - start.y
}

class HandsetMeasurements(vertices: Array<DoubleArray>) {
    constructor(assets: AssetManager) : this(readVertices(
        assets.open("handset.json").bufferedReader().use { JSONObject(it.readText()) }
    ))

    val lengths = HandsetScene.steps.indices.map { group ->
        val points = vertices.filter { it[0].toInt() == group }.map { HandsetPoint(it[1], it[2], it[3]) }
        // At each end use the real, uppermost vertex nearest the dimension line.
        val outward = compareBy<HandsetPoint> { it.x }.thenBy { it.z }
        val low = points.maxWith(compareBy<HandsetPoint> { -it.y }.then(outward))
        val high = points.maxWith(compareBy<HandsetPoint> { it.y }.then(outward))
        HandsetLength(low, high, points.maxOf { it.x })
    }
    // The demonstration design uses a 150 mm frame. Marker size affects display scale only.
    private val readings = lengths.map { String.format(Locale.ROOT, "%.1f", 150.0 * it.span / lengths.first().span) }

    fun label(step: Int, dimension: String): String {
        val group = if (dimension == "all") 0 else step
        val title = if (dimension == "all") "전체" else HandsetScene.steps[group].title
        return "$title ${readings[group]} mm"
    }

    fun reply(step: Int, dimension: String): String {
        if (dimension == "off") return "길이 표시를 껐습니다."
        val group = if (dimension == "all") 0 else step
        val subject = if (dimension == "all") "모형 전체" else "모형의 ${HandsetScene.steps[group].title}"
        return "$subject 길이는 ${readings[group]}밀리미터입니다."
    }

    companion object {
        fun readVertices(data: JSONObject): Array<DoubleArray> {
            val vertices = data.getJSONArray("vertices")
            return Array(vertices.length()) { index ->
                val vertex = vertices.getJSONArray(index)
                DoubleArray(4) { vertex.getDouble(it) }
            }
        }
    }
}
