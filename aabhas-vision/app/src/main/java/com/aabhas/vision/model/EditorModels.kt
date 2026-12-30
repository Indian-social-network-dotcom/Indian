package com.aabhas.vision.model

enum class FrameAspect(val label: String, val ratio: Float) {
    LANDSCAPE("16:9", 16f / 9f),
    PORTRAIT("9:16", 9f / 16f)
}

enum class MediaKind { VIDEO, AUDIO, PHOTO, VOICE, CAMERA }

enum class SideAction(val label: String) {
    GO_TO_TIMELINE("Go to Timeline"),
    PICK_MEDIA("Choose Media"),
    EXTRACT_AUDIO_TOGGLE("Extract Audio Only"),
    RECORD_VOICE("Voice Record"),
    RECORD_CAMERA("Camera Record"),
    ECHO_TOGGLE("Echo On/Off"),
    ECHO_PLUS("Echo +"),
    ECHO_MINUS("Echo -"),
    VOLUME_PLUS("Volume +"),
    VOLUME_MINUS("Volume -"),
    MUTE_TOGGLE("Mute"),
    SPEED_PLUS("Speed +"),
    SPEED_MINUS("Speed -"),
    DELETE_CLIP("Delete Active Clip"),
    UNDO("Undo"),
    REDO("Redo"),
    PLAY_FINAL("Final Play / Pause - Full Timeline"),
    EXPORT_MP4("Export MP4 to Gallery"),
    EXPORT_M4A("Export M4A Audio")
}

data class TimelineClip(
    val id: String,
    val rowIndex: Int,
    val kind: MediaKind,
    val localFileName: String,
    val offsetMs: Long,
    val startMs: Long,
    val endMs: Long,
    val muted: Boolean = false,
    val volume: Float = 1.0f,
    val speed: Float = 1.0f,
    val echoEnabled: Boolean = false,
    val echoLevel: Int = 0
) {
    /** Timeline duration after applying playback speed. Source trim points stay in source milliseconds. */
    val durationMs: Long get() = ((endMs - startMs).coerceAtLeast(0L) / speed.coerceAtLeast(0.01f)).toLong()
}

data class EditorProject(
    val id: String,
    val name: String,
    val aspect: FrameAspect,
    val cursorMs: Long = 0L,
    val activeRow: Int = 0,
    val activeClipId: String? = null,
    val soloClipId: String? = null,
    val extractAudioOnly: Boolean = false,
    val isPlayingFinal: Boolean = false,
    val clips: List<TimelineClip> = emptyList()
)
