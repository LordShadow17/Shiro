package com.rahmat.companion

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.documentfile.provider.DocumentFile
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream

/** Copies a Live2D model into the app's own storage (filesDir/model). Each import replaces the old model. */
object ModelImporter {

    private fun fresh(ctx: Context): File {
        val d = File(ctx.filesDir, "model_new")
        d.deleteRecursively()
        d.mkdirs()
        return d
    }

    // ---------- from a folder on the phone ----------
    fun fromTree(ctx: Context, treeUri: Uri): String {
        val dir = fresh(ctx)
        val root = DocumentFile.fromTreeUri(ctx, treeUri) ?: throw IOException("Can't open that folder")
        copyDoc(ctx, root, dir)
        return finish(ctx, dir)
    }

    private fun copyDoc(ctx: Context, doc: DocumentFile, dest: File) {
        for (child in doc.listFiles()) {
            val name = child.name ?: continue
            if (child.isDirectory) {
                val sub = File(dest, name)
                sub.mkdirs()
                copyDoc(ctx, child, sub)
            } else {
                ctx.contentResolver.openInputStream(child.uri)?.use { i ->
                    File(dest, name).outputStream().use { o -> i.copyTo(o) }
                }
            }
        }
    }

    // ---------- from individual files ----------
    fun fromFiles(ctx: Context, uris: List<Uri>): String {
        if (uris.isEmpty()) throw IOException("No files selected")
        val dir = fresh(ctx)
        for (u in uris) {
            var name = "file"
            ctx.contentResolver.query(u, null, null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (i >= 0) name = c.getString(i)
                }
            }
            ctx.contentResolver.openInputStream(u)?.use { i ->
                File(dir, File(name).name).outputStream().use { o -> i.copyTo(o) }
            }
        }
        return finish(ctx, dir)
    }

    // ---------- from a Google Drive link (or any direct zip link) ----------
    fun fromLink(ctx: Context, link: String): String {
        val l = link.trim()
        val dir = fresh(ctx)
        val folderId = Regex("/folders/([A-Za-z0-9_-]+)").find(l)?.groupValues?.get(1)
        val fileId = Regex("/file/d/([A-Za-z0-9_-]+)").find(l)?.groupValues?.get(1)
            ?: Regex("[?&]id=([A-Za-z0-9_-]+)").find(l)?.groupValues?.get(1)
        when {
            folderId != null -> downloadFolder(folderId, dir)
            fileId != null -> downloadZip(ctx, driveFileUrl(fileId), dir)
            l.startsWith("http") -> downloadZip(ctx, l, dir)
            else -> throw IOException("That doesn't look like a link")
        }
        return finish(ctx, dir)
    }

    private fun driveFileUrl(id: String) =
        "https://drive.usercontent.google.com/download?id=$id&export=download&confirm=t"

    private fun open(url: String): HttpURLConnection {
        val c = URL(url).openConnection() as HttpURLConnection
        c.setRequestProperty("User-Agent", "Mozilla/5.0 (Android)")
        c.connectTimeout = 20000
        c.readTimeout = 120000
        return c
    }

    private fun download(url: String, out: File) {
        val c = open(url)
        if (c.responseCode !in 200..299) throw IOException("Download failed (HTTP ${c.responseCode})")
        if ((c.contentType ?: "").startsWith("text/html"))
            throw IOException("Drive returned a web page. Share the file as 'Anyone with the link'.")
        c.inputStream.use { i -> out.outputStream().use { o -> i.copyTo(o) } }
    }

    private fun downloadZip(ctx: Context, url: String, dest: File) {
        val zip = File(ctx.cacheDir, "model.zip")
        download(url, zip)
        val base = dest.canonicalPath + File.separator
        ZipInputStream(zip.inputStream()).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                val f = File(dest, e.name)
                if (!f.canonicalPath.startsWith(base)) continue // ignore unsafe paths
                if (e.isDirectory) f.mkdirs() else {
                    f.parentFile?.mkdirs()
                    f.outputStream().use { o -> z.copyTo(o) }
                }
            }
        }
        zip.delete()
    }

    /** Best effort: reads the public folder page and downloads every file in it. Needs 'Anyone with the link'. */
    private fun downloadFolder(folderId: String, dest: File) {
        val c = open("https://drive.google.com/embeddedfolderview?id=$folderId")
        if (c.responseCode !in 200..299) throw IOException("Couldn't open that Drive folder (HTTP ${c.responseCode})")
        val html = c.inputStream.bufferedReader().use { it.readText() }
        val chunks = html.split("class=\"flip-entry\"").drop(1)
        if (chunks.isEmpty())
            throw IOException("Couldn't read that folder. Share it as 'Anyone with the link', or use a zip link.")
        for (chunk in chunks) {
            val id = Regex("id=\"entry-([A-Za-z0-9_-]+)\"").find(chunk)?.groupValues?.get(1) ?: continue
            val title = Regex("flip-entry-title\">([^<]*)<").find(chunk)?.groupValues?.get(1)
                ?.replace("&amp;", "&")?.replace("&#39;", "'")?.replace("&quot;", "\"") ?: continue
            val name = File(title).name
            if (chunk.contains("/drive/folders/")) {
                val sub = File(dest, name)
                sub.mkdirs()
                downloadFolder(id, sub)
            } else {
                download(driveFileUrl(id), File(dest, name))
            }
        }
    }

    // ---------- finish: validate, fix paths, swap in ----------
    private fun finish(ctx: Context, dir: File): String {
        val models = dir.walkTopDown().filter { it.isFile && it.name.endsWith(".model3.json") }.toList()
        if (models.isEmpty())
            throw IOException("No .model3.json file found. Include the model's .model3.json file too.")
        val m = models.minByOrNull { it.absolutePath.length }!!
        fixReferences(m)
        val rel = m.relativeTo(dir).path
        val real = File(ctx.filesDir, "model")
        real.deleteRecursively()
        if (!dir.renameTo(real)) throw IOException("Couldn't save the model")
        ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE).edit()
            .putString("modelFile", rel)
            .putString("modelName", m.name.removeSuffix(".model3.json"))
            .apply()
        return m.name.removeSuffix(".model3.json")
    }

    /** If a referenced file isn't where the json says, but is next to it (flat import), point the json at it. */
    private fun fixReferences(m: File) {
        val root = JSONObject(m.readText())
        val refs = root.optJSONObject("FileReferences") ?: return
        var changed = false
        fun fix(p: String): String {
            if (File(m.parentFile, p).exists()) return p
            val base = p.substringAfterLast('/')
            if (File(m.parentFile, base).exists()) { changed = true; return base }
            throw IOException("Missing file: $p")
        }
        for (k in listOf("Moc", "Physics", "DisplayInfo", "Pose", "UserData")) {
            val v = refs.optString(k, "")
            if (v.isNotEmpty()) {
                try { refs.put(k, fix(v)) } catch (e: IOException) { if (k == "Moc") throw e }
            }
        }
        val tex = refs.optJSONArray("Textures")
        if (tex != null) for (i in 0 until tex.length()) tex.put(i, fix(tex.getString(i)))
        if (changed) m.writeText(root.toString())
    }
}
