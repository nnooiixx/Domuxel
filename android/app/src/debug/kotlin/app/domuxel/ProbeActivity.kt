package app.domuxel

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Bundle
import android.widget.TextView
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Test builds only: runs the detector on a known photo of cats and dogs. */
class ProbeActivity : Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val detector = Detector(this) {}
        val side = detector.side
        val photo = Bitmap.createScaledBitmap(assets.open("probe.jpg").use { BitmapFactory.decodeStream(it) }, side, side, true)
        val pixels = IntArray(side * side).also { photo.getPixels(it, 0, side, 0, 0, side, side) }
        val rgb = ByteBuffer.allocateDirect(side * side * 3).order(ByteOrder.nativeOrder())
        for (p in pixels) rgb.put((p shr 16).toByte()).put((p shr 8).toByte()).put(p.toByte())
        detector.run(rgb)
        val start = System.nanoTime()
        val found = detector.run(rgb).filter { it.score > 0.4f }
        val text = "labels=${found.map { it.label }.sorted()} side=$side ms=${(System.nanoTime() - start) / 1_000_000}"
        setContentView(TextView(this).apply { this.text = text; setPadding(40, 200, 40, 40) })
    }
}
