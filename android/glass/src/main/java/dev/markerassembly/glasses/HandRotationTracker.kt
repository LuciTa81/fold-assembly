package dev.markerassembly.glasses

import android.content.Context
import android.graphics.Bitmap
import android.os.Process
import android.os.SystemClock
import android.util.Log
import androidx.camera.core.ImageProxy
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarkerResult
import java.util.concurrent.Executors
import kotlin.math.sqrt

class HandRotationTracker(context: Context, private val onRotate: (Int, Double) -> Unit,
                          private val onError: (String) -> Unit, private val onReady: () -> Unit = {},
                          private val onState: (String) -> Unit = {}, private val onStats: (String) -> Unit = {}) : AutoCloseable {
    private val app = context.applicationContext
    private val worker = Executors.newSingleThreadExecutor { task ->
        Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_DEFAULT + 2)
            task.run()
        }, "AssemblyHands")
    }
    private val input = HandCameraFrame()
    private var detector: HandLandmarker? = null
    private val drag = PinchDrag()
    private val anchor = HandAnchor()
    private var state = ""
    private var lastHand = 0L
    private var windowAt = 0L
    private var samples = 0
    private var detections = 0
    private var pinches = 0
    private var moves = 0
    private var totalMs = 0L
    private var nextAt = 0L
    private var busy = false
    private var closed = false
    private var sceneBank: Int? = null

    @Synchronized
    fun selectScene(bank: Int?) {
        if (closed || sceneBank == bank) return
        val wasActive = sceneBank != null
        sceneBank = bank
        anchor.clear()
        drag.reset()
        state=""; lastHand=0L; windowAt=0L
        samples=0; detections=0; pinches=0; moves=0; totalMs=0L
        if (wasActive && bank==null) worker.execute {
            detector?.close()
            detector=null
            Log.i("AssemblyHands","Hand Landmarker released")
        }
    }

    /** Copies at most one frame. The camera analyzer retains ownership of ImageProxy. */
    @Synchronized
    fun offer(frame: ImageProxy, pose: Pose?, focalPixels: Double, at: Long) {
        val selected = sceneBank ?: return
        if (closed) return
        val earlier = anchor.epoch
        anchor.observe(pose, at)
        if (anchor.epoch != earlier) {
            drag.reset()
            state = ""
            lastHand = 0L
        }
        val arm = anchor.pose?.takeIf { it.bank==selected } ?: return
        if (busy || at < nextAt) return
        val epoch = anchor.epoch
        val canMove = at-anchor.lastSeen <= 500
        val area = try { input.copy(frame) } catch (e: RuntimeException) {
            nextAt = at + 2000
            drag.reset()
            worker.execute { reportFailure(e) }
            return
        }
        nextAt = at + 140
        busy = true
        worker.execute {
            try {
                val model = detector ?: createHandLandmarker(app).also {
                    detector = it
                    Log.i("AssemblyHands", "Hand Landmarker ready")
                    synchronized(this) { if (!closed && sceneBank==selected && anchor.epoch==epoch) onReady() }
                }
                val bitmap = Bitmap.createBitmap(input.argb(area), area.outputWidth, area.outputHeight, Bitmap.Config.ARGB_8888)
                try {
                    val points = BitmapImageBuilder(bitmap).build().use { image ->
                        pinchPoints(model.detectForVideo(image, at), area.outputWidth.toDouble()/area.outputHeight).map(area::inFullFrame)
                    }
                    synchronized(this) {
                        if (!closed && anchor.epoch == epoch) {
                            val latency = SystemClock.elapsedRealtime() - at
                            val delta = if (canMove && latency <= 800) {
                                drag.update(points, arm, area.fullWidth, area.fullHeight, focalPixels, at)
                            } else { drag.pause(); 0.0 }
                            if (delta != 0.0) onRotate(arm.bank, delta)
                            val pinched = canMove && drag.pinched && points.isNotEmpty()
                            if (points.isNotEmpty()) lastHand = at
                            val hint = when {
                                !canMove -> "폰 마커를 보세요"
                                pinched -> "집힘 · 좌우로 이동"
                                points.isNotEmpty() -> "손 보임 · 엄지와 검지를 붙이세요"
                                at-lastHand > 550 -> "폰 옆에 손바닥을 보여 주세요"
                                else -> state
                            }
                            if (hint.isNotEmpty() && hint != state) { state = hint; onState(hint) }
                            samples++; totalMs += latency
                            if (points.isNotEmpty()) detections++
                            if (pinched) pinches++
                            if (delta != 0.0) moves++
                            if (windowAt == 0L) windowAt = at
                            if (at-windowAt >= 8000) {
                                onStats("손 진단 · 추론 $samples · 손 $detections · 집힘 $pinches · 회전 $moves · 평균 ${totalMs/samples}ms")
                                samples=0; detections=0; pinches=0; moves=0; totalMs=0L; windowAt=at
                            }
                        }
                    }
                } finally { if (!bitmap.isRecycled) bitmap.recycle() }
            } catch (e: RuntimeException) {
                recover(e)
            } catch (e: LinkageError) {
                recover(e)
            } finally {
                synchronized(this) { busy = false }
            }
        }
    }

    private fun recover(error: Throwable) {
        runCatching { detector?.close() }
        detector = null
        synchronized(this) {
            drag.reset()
            nextAt = SystemClock.elapsedRealtime() + 5000
            if (!closed) reportFailure(error)
        }
    }

    private fun reportFailure(error: Throwable) {
        Log.e("AssemblyHands", "Hand tracking failed", error)
        onError("손 추적 오류 · ${error.javaClass.simpleName}")
    }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        worker.execute { detector?.close() }
        worker.shutdown()
    }
}

internal fun createHandLandmarker(context: Context): HandLandmarker {
    val options = HandLandmarker.HandLandmarkerOptions.builder()
        .setBaseOptions(BaseOptions.builder().setModelAssetPath("hand_landmarker.task").build())
        .setRunningMode(RunningMode.VIDEO)
        .setNumHands(1)
        .setMinHandDetectionConfidence(.40f)
        .setMinHandPresenceConfidence(.42f)
        .setMinTrackingConfidence(.45f)
        .build()
    return HandLandmarker.createFromOptions(context, options)
}

internal fun pinchPoints(result: HandLandmarkerResult, aspect: Double = 1.0): List<PinchPoint> =
    result.landmarks().mapIndexedNotNull { index, image ->
        val category = result.handedness().getOrNull(index)?.firstOrNull() ?: return@mapIndexedNotNull null
        val world = result.worldLandmarks().getOrNull(index) ?: return@mapIndexedNotNull null
        // This score expresses left/right certainty, not the presence of a hand.
        if (image.size < 21 || world.size < 21) return@mapIndexedNotNull null
        fun distance(a: Int, b: Int): Double {
            val x = world[a].x() - world[b].x()
            val y = world[a].y() - world[b].y()
            val z = world[a].z() - world[b].z()
            return sqrt((x*x + y*y + z*z).toDouble())
        }
        val palm = (distance(0, 9) + distance(5, 17)) * .5
        if (palm < .015) return@mapIndexedNotNull null
        fun imageDistance(a:Int,b:Int) = kotlin.math.hypot(
            (image[a].x()-image[b].x())*aspect, (image[a].y()-image[b].y()).toDouble())
        val gap3d = distance(4, 8) / palm
        val span = (imageDistance(0,9)+imageDistance(5,17))*.5
        val gap = if (gap3d<.76 && span>.025) minOf(gap3d,imageDistance(4,8)/span+.10) else gap3d
        PinchPoint(category.categoryName(), gap,
            (image[4].x() + image[8].x()) * .5, (image[4].y() + image[8].y()) * .5)
    }
