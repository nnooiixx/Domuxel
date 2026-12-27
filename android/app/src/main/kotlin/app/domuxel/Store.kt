package app.domuxel

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import uniffi.domuxel_ffi.Home
import java.io.File

/** The home being captured, shared by both screens. */
object Store {
    var home = Home("Ma maison")
        private set
    private var file: String = newName()

    /** Floor height of the first room: the other levels are placed relative to it. */
    var referenceFloor: Double? = null
    var rooms = 0

    private fun newName() = "maison-${System.currentTimeMillis()}"

    /** The project is plain JSON in the app's private storage. */
    fun save(context: Context) {
        File(context.filesDir, "$file.json").writeText(home.toJson())
    }

    /** Copies the 3D model to Downloads and returns a link that can be shared. */
    fun exportGlb(context: Context): Uri? {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "$file.glb")
            put(MediaStore.MediaColumns.MIME_TYPE, "model/gltf-binary")
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return null
        val out = resolver.openOutputStream(uri) ?: return null
        out.use { it.write(home.exportGlb()) }
        return uri
    }
}
