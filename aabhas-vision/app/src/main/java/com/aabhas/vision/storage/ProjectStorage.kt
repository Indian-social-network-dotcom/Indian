package com.aabhas.vision.storage

import android.content.Context
import android.provider.OpenableColumns
import android.net.Uri
import com.aabhas.vision.model.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class ProjectStorage(private val context: Context) {
    private val rootDir = File(context.filesDir, "projects").apply { mkdirs() }

    fun projectDir(projectId: String): File = File(rootDir, projectId).apply { mkdirs() }

    fun mediaFile(projectId: String, fileName: String): File =
        File(File(projectDir(projectId), "media"), fileName)

    fun copyMediaToProject(projectId: String, uri: Uri, extension: String): File {
        val mediaDir = File(projectDir(projectId), "media").apply { mkdirs() }
        val displayName = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
        }.getOrNull().orEmpty()
        val sourceExt = displayName.substringAfterLast('.', "").lowercase()
        val safeExt = (sourceExt.takeIf { it.matches(Regex("[a-z0-9]{1,8}")) } ?: extension)
            .ifBlank { "bin" }
        val target = File(mediaDir, "clip_${System.nanoTime()}.$safeExt")
        try {
            val inputStream = context.contentResolver.openInputStream(uri)
                ?: throw IllegalStateException("Unable to open selected media")
            inputStream.use { input -> target.outputStream().use { output -> input.copyTo(output) } }
            if (!target.exists() || target.length() == 0L) {
                throw IllegalStateException("Selected media is empty")
            }
            return target
        } catch (error: Exception) {
            target.delete()
            throw error
        }
    }

    fun saveProject(project: EditorProject) {
        val dir = projectDir(project.id)
        val json = JSONObject().apply {
            put("id", project.id)
            put("name", project.name)
            put("aspect", project.aspect.name)
            put("cursorMs", project.cursorMs)
            put("activeRow", project.activeRow)
            put("activeClipId", project.activeClipId ?: JSONObject.NULL)
            put("soloClipId", project.soloClipId ?: JSONObject.NULL)
            put("extractAudioOnly", project.extractAudioOnly)
            val arr = JSONArray()
            project.clips.forEach { clip ->
                arr.put(JSONObject().apply {
                    put("id", clip.id)
                    put("rowIndex", clip.rowIndex)
                    put("kind", clip.kind.name)
                    put("localFileName", clip.localFileName)
                    put("offsetMs", clip.offsetMs)
                    put("startMs", clip.startMs)
                    put("endMs", clip.endMs)
                    put("muted", clip.muted)
                    put("volume", clip.volume.toDouble())
                    put("speed", clip.speed.toDouble())
                    put("echoEnabled", clip.echoEnabled)
                    put("echoLevel", clip.echoLevel)
                })
            }
            put("clips", arr)
        }
        File(dir, "project.json").writeText(json.toString(2))
    }

    fun listProjects(): List<EditorProject> {
        return rootDir.listFiles()?.filter { File(it, "project.json").exists() }
            ?.mapNotNull { loadProject(it.name) }
            ?.sortedByDescending { File(projectDir(it.id), "project.json").lastModified() }
            ?: emptyList()
    }

    fun loadProject(projectId: String): EditorProject? {
        val file = File(projectDir(projectId), "project.json")
        if (!file.exists()) return null
        val json = JSONObject(file.readText())
        val clipsJson = json.optJSONArray("clips") ?: JSONArray()
        val clips = (0 until clipsJson.length()).map { i ->
            val c = clipsJson.getJSONObject(i)
            TimelineClip(
                id = c.getString("id"),
                rowIndex = c.getInt("rowIndex"),
                kind = MediaKind.valueOf(c.getString("kind")),
                localFileName = c.getString("localFileName"),
                offsetMs = c.getLong("offsetMs"),
                startMs = c.getLong("startMs"),
                endMs = c.getLong("endMs"),
                muted = c.optBoolean("muted", false),
                volume = c.optDouble("volume", 1.0).toFloat(),
                speed = c.optDouble("speed", 1.0).toFloat(),
                echoEnabled = c.optBoolean("echoEnabled", false),
                echoLevel = c.optInt("echoLevel", 0)
            )
        }
        return EditorProject(
            id = json.getString("id"),
            name = json.getString("name"),
            aspect = FrameAspect.valueOf(json.optString("aspect", FrameAspect.LANDSCAPE.name)),
            cursorMs = json.optLong("cursorMs", 0L),
            activeRow = json.optInt("activeRow", 0),
            activeClipId = if (json.isNull("activeClipId")) null else json.optString("activeClipId"),
            soloClipId = if (json.isNull("soloClipId")) null else json.optString("soloClipId"),
            extractAudioOnly = json.optBoolean("extractAudioOnly", false),
            clips = clips
        )
    }
}
