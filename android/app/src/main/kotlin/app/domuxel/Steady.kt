package app.domuxel

import uniffi.domuxel_ffi.CameraRay
import uniffi.domuxel_ffi.Vec3
import kotlin.math.sqrt

/**
 * Touching the screen shakes the phone. A mark therefore uses the average aim just
 * before the touch, provided that the phone was still.
 */
class Steady {
    private val recent = ArrayDeque<Pair<Long, CameraRay>>()

    fun add(time: Long, aim: CameraRay) {
        recent.addLast(time to aim)
        while (time - recent.first().first > 300 * MS) recent.removeFirst()
    }

    fun clear() = recent.clear()

    /** True when the aim moved by less than about 0.4 degree over the last moments. */
    fun isStill() = recent.size >= 5 && spread(recent.map { it.second }) < STILL

    fun aim(): CameraRay? {
        val (now, last) = recent.lastOrNull() ?: return null
        val before = recent.filter { now - it.first in 50 * MS..300 * MS }.map { it.second }
        return if (before.size >= 4 && spread(before) < STILL) mean(before) else last
    }

    private fun mean(rays: List<CameraRay>): CameraRay {
        fun average(pick: (CameraRay) -> Vec3) = Vec3(
            rays.sumOf { pick(it).x } / rays.size, rays.sumOf { pick(it).y } / rays.size, rays.sumOf { pick(it).z } / rays.size,
        )
        return CameraRay(average { it.origin }, average { it.dir })
    }

    /** Largest distance to the mean, one metre ahead of the camera. */
    private fun spread(rays: List<CameraRay>): Double {
        fun ahead(r: CameraRay): Vec3 {
            val n = sqrt(r.dir.x * r.dir.x + r.dir.y * r.dir.y + r.dir.z * r.dir.z)
            return Vec3(r.origin.x + r.dir.x / n, r.origin.y + r.dir.y / n, r.origin.z + r.dir.z / n)
        }
        val points = rays.map { ahead(it) }
        val x = points.sumOf { it.x } / points.size
        val y = points.sumOf { it.y } / points.size
        val z = points.sumOf { it.z } / points.size
        return points.maxOf { sqrt((it.x - x) * (it.x - x) + (it.y - y) * (it.y - y) + (it.z - z) * (it.z - z)) }
    }

    private companion object {
        const val MS = 1_000_000L
        const val STILL = 0.007
    }
}
