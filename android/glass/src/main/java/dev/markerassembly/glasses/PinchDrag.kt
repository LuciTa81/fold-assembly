package dev.markerassembly.glasses

import kotlin.math.abs
import kotlin.math.hypot
import dev.markerassembly.HandsetScene

internal data class PinchPoint(val hand: String, val gap: Double, val u: Double, val v: Double)

/** The board camera and hand inference run at different rates. A single missed tag frame
 * must not invalidate an in-flight hand result from the same assembly. */
internal class HandAnchor {
    var pose: Pose? = null
        private set
    var lastSeen = 0L
        private set
    var epoch = 0L
        private set

    fun clear() { pose = null; epoch++ }

    fun observe(measured: Pose?, at: Long) {
        val arm = measured?.takeIf { HandsetScene.forBank(it.bank)?.key?.startsWith("arm") == true }
        val current = pose
        if (arm != null) {
            if (current?.bank != arm.bank || at-lastSeen > 1200) epoch++
            pose = arm
            lastSeen = at
        } else if (current != null && (measured != null || at-lastSeen > 1200)) {
            pose = null
            epoch++
        }
    }
}

/** Coordinates on the plane of the marker, in BoardTracker's board units. */
private data class BoardHit(val x: Double, val y: Double, val cameraX: Double, val cameraY: Double, val cameraZ: Double) {
    // Where the previous fingertip would appear now if only the wearer's head moved.
    fun expectedU(pose: Pose, fraction: Double): Double? {
        val px=cameraX + fraction*(x-cameraX)
        val py=cameraY + fraction*(y-cameraY)
        val pz=cameraZ*(1-fraction)
        val r=pose.r; val t=pose.t
        val depth=r[6]*px+r[7]*py+r[8]*pz+t[2]
        return if(depth>.05) (r[0]*px+r[1]*py+r[2]*pz+t[0])/depth else null
    }
}

private fun boardHit(point: PinchPoint, pose: Pose, width: Int, height: Int, focal: Double): BoardHit? {
    if (point.u !in 0.0..1.0 || point.v !in 0.0..1.0 || focal <= 0.0) return null
    val u = (point.u * width - (width - 1) * .5) / focal
    val v = (point.v * height - (height - 1) * .5) / focal
    val r = pose.r
    val t = pose.t
    // The camera centre and the pixel's ray in marker coordinates: -R^T t and R^T [u,v,1].
    fun centre(axis: Int) = -(r[axis] * t[0] + r[axis + 3] * t[1] + r[axis + 6] * t[2])
    fun ray(axis: Int) = r[axis] * u + r[axis + 3] * v + r[axis + 6]
    val cz = centre(2)
    val dz = ray(2)
    if (abs(dz) < .22 || abs(cz) < .1) return null
    val distance = -cz / dz
    val cx = centre(0)
    val x = cx + distance * ray(0)
    val y = centre(1) + distance * ray(1)
    return if (distance > 0 && x in -3.0..3.0 && y in -3.0..3.0) BoardHit(x, y, cx, centre(1), cz) else null
}

internal class PinchDrag {
    private var hand: String? = null
    private var previous: BoardHit? = null
    private var lastAt = 0L
    private var residual = 0.0
    val pinched get() = hand != null

    fun pause() {
        previous = null
        residual = 0.0
    }

    fun reset() {
        pause()
        hand = null
    }

    fun update(points: List<PinchPoint>, pose: Pose, width: Int, height: Int, focal: Double, at: Long): Double {
        val elapsed = at-lastAt
        if (elapsed !in 1..650) reset()
        lastAt = at
        // Duplicate handedness is ambiguous. Never transfer a live drag to a different hand.
        val candidates = points.filter { p -> points.count { it.hand == p.hand } == 1 }
        val point = if (hand == null) candidates.filter { it.gap <= .45 }.minByOrNull { it.gap }
                    else candidates.singleOrNull { it.hand == hand && it.gap <= .64 }
        val hit = point?.let { boardHit(it, pose, width, height, focal) }
        if (point == null || hit == null) { reset(); return 0.0 }
        val before = previous
        previous = hit
        hand = point.hand
        if (before == null) return 0.0
        if (hypot(hit.x-before.x,hit.y-before.y) > (.45+elapsed*.002).coerceAtMost(1.65)) { pause(); return 0.0 }
        val near = before.expectedU(pose, .25) ?: return 0.0
        val far = before.expectedU(pose, 1.0) ?: return 0.0
        val u = (point.u*width-(width-1)*.5)/focal
        val motion = (u-u.coerceIn(minOf(near,far),maxOf(near,far))) * pose.t[2]
        residual += motion
        val damping = residual.coerceIn(-.015, .015)
        val rotation = ((residual - damping) * 5.0).coerceIn(-.62, .62)
        residual = damping
        return rotation
    }
}
