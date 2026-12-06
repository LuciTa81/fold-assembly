package dev.markerassembly.glasses

import android.content.Context
import android.graphics.BitmapFactory
import android.os.SystemClock
import com.google.mediapipe.framework.image.BitmapImageBuilder
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

object HandGestureChecks {
    @JvmStatic fun cameraFrames() {
        val frame = HandCameraFrame()
        fun value(channel: Int, x: Int, y: Int) = when (channel) {
            0 -> 45 + 3*x + 12*y
            1 -> 92 + 5*x + 6*y
            else -> 147 + 2*x - 4*y
        }
        for (i in 0..2) {
            val w = if (i == 0) 9 else 5
            val h = if (i == 0) 7 else 4
            val pixel = intArrayOf(2, 1, 3)[i]
            val row = w*pixel + 4
            val buffer = ByteBuffer.allocateDirect(5 + (h-1)*row + (w-1)*pixel + 1)
            for (y in 0 until h) for (x in 0 until w) buffer.put(5 + y*row + x*pixel, value(i, x, y).toByte())
            buffer.position(5)
            frame.planes[i].copy(buffer, row, pixel, w, h)
            while (buffer.hasRemaining()) buffer.put(0) // Simulate releasing the camera's storage.
        }
        for (rotation in listOf(0, 90, 180, 270)) {
            val area = HandImageArea(9, 7, 1, 1, 7, 6, rotation)
            val output = frame.argb(area)
            for (y in 1 until 6) for (x in 1 until 7) {
                val (dx, dy) = when (rotation) {
                    90 -> 5-y to x-1
                    180 -> 6-x to 5-y
                    270 -> y-1 to 6-x
                    else -> x-1 to y-1
                }
                val p = area.inFullFrame(PinchPoint("Left", .2,
                    (dx+.5)/area.outputWidth, (dy+.5)/area.outputHeight))
                val (fx, fy) = when (rotation) {
                    90 -> 6-y to x
                    180 -> 8-x to 6-y
                    270 -> y to 8-x
                    else -> x to y
                }
                check(abs(p.u * area.fullWidth - fx - .5) < 1e-9 && abs(p.v * area.fullHeight - fy - .5) < 1e-9)
                val rgb = output[dy*area.outputWidth + dx]
                val luma = 1.164 * (value(0, x, y)-16)
                val u = value(1, x/2, y/2)-128
                val v = value(2, x/2, y/2)-128
                val reference = listOf(luma + 1.596*v, luma - .392*u - .813*v, luma + 2.017*u)
                check(reference.withIndex().all { (j, channel) ->
                    abs(channel.roundToInt().coerceIn(0, 255) - ((rgb ushr (16-8*j)) and 255)) <= 1
                })
            }
        }
        val preview = HandImageArea(640, 480, 0, 0, 640, 480, 90)
        check(preview.outputWidth == 264 && preview.outputHeight == 352)
    }

    /** Synthetic projections use the full camera pose, including a fingertip in front of the board. */
    @JvmStatic fun gestures() {
        val drag = PinchDrag()
        val width = 640
        val height = 480
        val f = 500.0
        fun camera(x: Double = 0.0, yaw: Double = 0.0): Pose {
            val c = cos(yaw)
            val s = sin(yaw)
            val r = doubleArrayOf(c, 0.0, s, 0.0, 1.0, 0.0, -s, 0.0, c)
            return Pose(r, doubleArrayOf(-c*x + 2*s, 0.0, s*x + 2*c), 4, 25)
        }
        val front = camera()
        var at = 1000L
        fun hand(id: String, x: Double, gap: Double = .2, pose: Pose = front, z: Double = 0.0): PinchPoint {
            val depth = pose.r[6]*x + pose.r[8]*z + pose.t[2]
            val u = ((width - 1)*.5 + f*(pose.r[0]*x + pose.r[2]*z + pose.t[0])/depth)/width
            return PinchPoint(id, gap, u, (height - 1)*.5/height)
        }
        fun step(vararg points: PinchPoint, pose: Pose = front): Double {
            at += 100
            return drag.update(points.toList(), pose, width, height, f, at)
        }
        for (id in listOf("Left", "Right")) {
            drag.reset()
            check(step(hand(id, -.1, .8)) == 0.0 && step(hand(id, .1, .8)) == 0.0)
            check(step(hand(id, 0.0)) == 0.0 && step(hand(id, 0.0)) == 0.0)
            check(step(hand(id, .10)) > 0)
            check(step(hand(id, -.10, .4)) < 0) // Hysteresis keeps a held pinch through a small opening.
            check(step(hand(id, .20, .75)) == 0.0)
        }
        drag.reset()
        val left = hand("Left", 0.0)
        step(left); step(left)
        drag.pause()
        check(step(hand("Left", -.10, .4)) == 0.0)
        check(step(hand("Left", 0.0, .4)) > 0)
        check(step(hand("Right", -.20), left) == 0.0)
        check(step(hand("Right", .20), left) == 0.0)
        check(step(hand("Right", .20)) == 0.0) // The other hand cannot inherit a pinch.
        check(step() == 0.0 && step(hand("Right", -.20)) == 0.0)
        drag.reset()
        val raised = hand("Left", .04, z = -1.0)
        step(raised); step(raised)
        for (pose in listOf(camera(.06, .12), camera(-.03, -.15), front)) {
            check(kotlin.math.abs(step(hand("Left", .04, pose = pose, z = -1.0), pose = pose)) < 1e-9)
        }
        at += 600
        check(step(hand("Left", .22)) == 0.0)
        for (direction in listOf(-1, 1)) {
            // A missed tag between every hand sample used to cancel all eight results.
            val anchor = HandAnchor()
            drag.reset()
            var rotation = 0.0
            for (i in 0..7) {
                val frameAt = 3000L + i*140
                anchor.observe(front,frameAt)
                val epoch = anchor.epoch
                anchor.observe(null,frameAt+35)
                check(anchor.epoch==epoch && anchor.pose==front)
                rotation += drag.update(listOf(hand("Left",direction*i*.025,.40)),front,width,height,f,frameAt)
            }
            check(rotation*direction > .45)
            val finalEpoch = anchor.epoch
            anchor.observe(null,5500)
            check(anchor.pose==null && anchor.epoch!=finalEpoch)
            anchor.observe(front,5600)
            val armEpoch = anchor.epoch
            anchor.observe(Pose(front.r,front.t,4,36),5633)
            check(anchor.pose==null && anchor.epoch!=armEpoch)
        }
        // A portrait/landscape board can turn its X axis vertical. Wearer's right is still clockwise.
        val rolled = Pose(doubleArrayOf(0.0,-1.0,0.0,1.0,0.0,0.0,0.0,0.0,1.0),front.t,4,33)
        for (direction in listOf(-1,1)) {
            drag.reset()
            var rotation=0.0
            for(i in 0..4) rotation+=drag.update(listOf(PinchPoint("Right",if(i==0) .4 else .56,
                .5+direction*i*.025,.5)),rolled,width,height,f,7000L+400*i)
            check(rotation*direction>.45)
        }
    }

    @JvmStatic fun run(target: Context, test: Context): String {
        cameraFrames()
        gestures()
        val unused = java.lang.reflect.Proxy.newProxyInstance(target.classLoader,
            arrayOf(androidx.camera.core.ImageProxy::class.java)) { _, method, _ ->
            throw AssertionError("hand camera input accessed outside robot scene: ${method.name}")
        } as androidx.camera.core.ImageProxy
        val arm = Pose(doubleArrayOf(1.0,0.0,0.0,0.0,1.0,0.0,0.0,0.0,1.0), doubleArrayOf(0.0,0.0,3.0),4,33)
        HandRotationTracker(target,{ _,_ -> error("unexpected rotation") },{ error(it) }).use { engine ->
            engine.offer(unused,arm,500.0,1000)
            engine.selectScene(33)
            engine.offer(unused,Pose(arm.r,arm.t,4,37),500.0,1040)
            engine.selectScene(null)
            engine.offer(unused,arm,500.0,1080)
        }
        // Official MediaPipe Android test fixture, distributed with its Apache-2.0 sample.
        // https://github.com/google-ai-edge/mediapipe-samples/tree/main/examples/hand_landmarker/android/app/src/androidTest/assets
        val bitmap = test.assets.open("hand_test.jpg").use { requireNotNull(BitmapFactory.decodeStream(it)) }
        return createHandLandmarker(target).use { model ->
            BitmapImageBuilder(bitmap).build().use { image ->
                val elapsed = LongArray(4)
                var hands = 0
                for (i in elapsed.indices) {
                    val start = SystemClock.elapsedRealtime()
                    val result = model.detectForVideo(image, (i + 1L) * 100)
                    elapsed[i] = SystemClock.elapsedRealtime() - start
                    check(result.landmarks().isNotEmpty() && result.landmarks().all { it.size == 21 })
                    hands = pinchPoints(result).size
                    check(hands > 0)
                }
                "gesture-directions=both; head-motion=stable; sample-hands=$hands; warm-ms=${elapsed.drop(1).sorted()[1]}"
            }
        }
    }
}
