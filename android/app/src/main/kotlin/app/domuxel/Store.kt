package app.domuxel

import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.provider.MediaStore
import android.util.AtomicFile
import android.widget.Toast
import uniffi.domuxel_ffi.Home
import java.io.File

class HomeEntry(val home: Home, val file: String, val name: String, val rooms: Int, val area: Double, val modified: Long)

/** Homes saved as JSON in the app's private storage, and the one being edited. */
object Store {
    private const val EXTRA = "home"
    private var opened: Pair<String, Home>? = null

    private fun folder(context: Context) = File(context.filesDir, "homes").apply { mkdirs() }

    fun list(context: Context): List<HomeEntry> = folder(context).listFiles { f -> f.extension == "json" }.orEmpty()
        .mapNotNull { f ->
            // One damaged file must not hide the others.
            runCatching {
                val home = Home.fromJson(f.readText())
                val rooms = home.rooms()
                HomeEntry(home, f.name, home.name(), rooms.size, rooms.sumOf { it.area }, f.lastModified())
            }.getOrNull()
        }.sortedByDescending { it.modified }

    fun create(context: Context, name: String) = put(context, "home-${System.currentTimeMillis()}.json", Home(name))
    fun demo(context: Context) = put(context, "exemple.json", Home.demo())

    private fun put(context: Context, file: String, home: Home): String {
        opened = file to home
        save(context)
        return file
    }

    fun rename(context: Context, file: String, name: String) {
        val home = opened?.takeIf { it.first == file }?.second ?: Home.fromJson(File(folder(context), file).readText())
        home.renameHome(name)
        put(context, file, home)
    }

    fun delete(context: Context, file: String) {
        File(folder(context), file).delete()
        if (opened?.first == file) opened = null
    }

    fun <T> intent(context: Context, screen: Class<T>, file: String): Intent =
        Intent(context, screen).putExtra(EXTRA, file)

    /** The home of a screen, read again from disk if Android stopped the app meanwhile. */
    fun open(context: Context, intent: Intent): Pair<String, Home>? {
        val file = intent.getStringExtra(EXTRA) ?: return null
        opened?.let { if (it.first == file) return it }
        return runCatching { file to Home.fromJson(File(folder(context), file).readText()) }.getOrNull()
            ?.also { opened = it }
    }

    /** Written aside then renamed: a crash cannot leave half a file. */
    fun save(context: Context) {
        val (file, home) = opened ?: return
        val target = AtomicFile(File(folder(context), file))
        val out = target.startWrite()
        try {
            out.write(home.toJson().toByteArray())
            target.finishWrite(out)
        } catch (e: Exception) {
            target.failWrite(out)
            throw e
        }
    }

    /** Copies a file to Downloads, then opens the share sheet. */
    fun share(context: Context, name: String, type: String, bytes: ByteArray) {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, type)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
        val out = uri?.let { resolver.openOutputStream(it) }
        if (out == null) {
            Toast.makeText(context, "Export impossible", Toast.LENGTH_LONG).show()
            return
        }
        out.use { it.write(bytes) }
        val send = Intent(Intent.ACTION_SEND).setType(type)
            .putExtra(Intent.EXTRA_STREAM, uri).putExtra(Intent.EXTRA_TITLE, name).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = ClipData.newUri(resolver, name, uri)
        context.startActivity(Intent.createChooser(send, "Enregistré dans Téléchargements"))
    }
}
