package dev.markerassembly.glasses

import android.content.res.AssetManager
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.Shader
import java.nio.ByteBuffer
import java.util.Arrays
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

class GalleryModels(private val assets: AssetManager) {
    private val phoenix by lazy { Mesh(assets, "phoenix") }
    private val eagle by lazy { Mesh(assets, "eagle") }
    private val tokyo by lazy { Mesh(assets, "tokyo") }
    private var phoenixBasis: DoubleArray? = null
    private var phoenixStart:Long?=null
    fun resetEntry() { phoenixBasis = null; phoenixStart=null }

    private class Mesh(assets: AssetManager, key: String) {
        val count: Int
        val triangles: Int
        val frames: Int
        val seconds: Float
        val uv: FloatArray
        val indices: ShortArray
        val positions: ShortArray
        val luminance: ByteArray
        val xy: FloatArray
        val depth: FloatArray
        val colors: IntArray
        val order: LongArray
        val sorted: ShortArray
        val paint: Paint

        init {
            val input = ByteBuffer.wrap(assets.open("$key.gmesh").use { it.readBytes() })
            require(input.int == 0x474d5331)
            count = input.int
            triangles = input.int
            frames = input.int
            seconds = input.float
            require(count in 3..32767 && triangles in 1..65535 && frames in 1..128 && seconds > 0f)
            require(input.remaining() == count * 4 + triangles * 6 + frames * count * 7)
            val texture = assets.open("$key-green.png").use { requireNotNull(BitmapFactory.decodeStream(it)) }
            uv = FloatArray(count * 2) { i ->
                input.short / 32767f * (if (i % 2 == 0) texture.width else texture.height)
            }
            indices = ShortArray(triangles * 3)
            input.asShortBuffer().get(indices)
            input.position(input.position() + indices.size * 2)
            positions = ShortArray(frames * count * 3)
            input.asShortBuffer().get(positions)
            input.position(input.position() + positions.size * 2)
            luminance = ByteArray(frames * count).also { input.get(it) }
            xy = FloatArray(count * 2)
            depth = FloatArray(count)
            colors = IntArray(count)
            order = LongArray(triangles)
            sorted = ShortArray(triangles * 3)
            paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                shader = BitmapShader(texture, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            }
        }
    }

    fun draw(canvas: Canvas, key: String, now: Long, photo: Boolean, p: Pose, restPivotZ: Double,
             project: MeshProjection, boardPose:Pose=p) {
        val model = when (key) {
            "phoenix" -> phoenix
            "eagle" -> eagle
            "tokyo" -> tokyo
            else -> return
        }
        val r = p.r
        if (key == "phoenix" && phoenixBasis == null && p.tags >= 2 && p.bank == 38) {
            phoenixBasis = entryView(boardPose, restPivotZ)
        }
        val basis = if (key=="phoenix") phoenixBasis ?: entryView(boardPose,restPivotZ) else null
        if(key=="phoenix" && phoenixStart==null) phoenixStart=now
        val time=(if(key=="phoenix") now-(phoenixStart ?: now) else now).coerceAtLeast(0L)/1000.0
        val sample = (time % model.seconds) / model.seconds * model.frames
        val first = sample.toInt()
        val blend = sample - first
        val a = first * model.count
        val b = ((first + 1) % model.frames) * model.count
        // The source gliding pose moves its feathers subtly. Bank the entire eagle above the marker.
        val glide = if (key == "eagle") sin(time * (2 * PI / 6.5)) else 0.0
        val co = cos(.09 * glide)
        val si = sin(.09 * glide)
        for (i in 0 until model.count) {
            val va = (a + i) * 3
            val vb = (b + i) * 3
            fun axis(k: Int): Double {
                val origin = model.positions[va + k].toInt()
                return (origin + blend * (model.positions[vb + k] - origin)) / 32767.0
            }
            val px = axis(0)
            val py = axis(1)
            val pz = axis(2)
            val x = if(basis!=null) basis[0]*px + basis[3]*py - basis[6]*pz else px*co - py*si + .022*glide
            val y = if(basis!=null) basis[1]*px + basis[4]*py - basis[7]*pz else px*si + py*co
            val z = if(basis!=null) -basis[2]*px - basis[5]*py + basis[8]*pz else pz
            val pt = project.map(x, y, z)
            if (pt == null) {
                model.depth[i] = Float.NaN
                continue
            }
            model.xy[i * 2] = pt.x
            model.xy[i * 2 + 1] = pt.y
            model.depth[i] = (r[6] * x + r[7] * y - r[8] * z).toFloat()
            val luma = model.luminance[a + i].toInt() and 255
            val end = model.luminance[b + i].toInt() and 255
            model.colors[i] = Color.argb(if (photo) 245 else 255, 0, (luma + blend * (end - luma)).toInt(), 0)
        }
        var used = 0
        for (triangle in 0 until model.triangles) {
            val t = triangle * 3
            val d = model.depth[model.indices[t].toInt()] + model.depth[model.indices[t + 1].toInt()] +
                    model.depth[model.indices[t + 2].toInt()]
            if (d.isFinite()) model.order[used++] = ((-d * 1_000_000).toLong() shl 32) or triangle.toLong()
        }
        if (used == 0) return
        Arrays.sort(model.order, 0, used)
        for (i in 0 until used) {
            val t = model.order[i].toInt() * 3
            for (k in 0..2) model.sorted[i * 3 + k] = model.indices[t + k]
        }
        canvas.drawVertices(Canvas.VertexMode.TRIANGLES, model.xy.size, model.xy, 0,
            model.uv, 0, model.colors, 0, model.sorted, 0, used * 3, model.paint)
    }
}
