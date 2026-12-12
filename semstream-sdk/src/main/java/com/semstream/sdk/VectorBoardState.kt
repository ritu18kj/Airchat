package com.semstream.sdk

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Pure immutable snapshot of the Vector Classroom Board (for Compose Canvas or Android View rendering).
 */
data class VectorStroke(
    val strokeId: Int,
    val colorIndex: Int,
    val widthNorm: Float,
    val points: List<Pair<Float, Float>>
)

data class VectorStamp(
    val stampId: Int,
    val x: Float,
    val y: Float,
    val customLabel: String
)

data class VectorPage(
    val pageIndex: Int,
    val title: String = "Page 1",
    val themeId: Int = BoardTheme.CHALKBOARD.id,
    val strokes: List<VectorStroke> = emptyList(),
    val stamps: List<VectorStamp> = emptyList()
)

data class VectorBoardState(
    val currentPageIndex: Int = 0,
    val pages: Map<Int, VectorPage> = mapOf(0 to VectorPage(0, "Lesson Board 1")),
    val laserX: Float = 0.5f,
    val laserY: Float = 0.5f,
    val isLaserActive: Boolean = false,
    val teacherFace: SemanticFaceFrame? = null
) {
    val activePage: VectorPage
        get() = pages[currentPageIndex] ?: VectorPage(currentPageIndex, "Page ${currentPageIndex + 1}")

    fun applyEvent(event: LectureEvent): VectorBoardState {
        return when (event) {
            is LectureEvent.SlideChange -> {
                val existing = pages[event.pageIndex] ?: VectorPage(event.pageIndex)
                val updated = existing.copy(title = event.title, themeId = event.themeId)
                copy(
                    currentPageIndex = event.pageIndex,
                    pages = pages + (event.pageIndex to updated),
                    isLaserActive = false
                )
            }
            is LectureEvent.StrokeStart -> {
                val page = pages[event.pageIndex] ?: VectorPage(event.pageIndex, "Page ${event.pageIndex + 1}")
                val newStroke = VectorStroke(
                    strokeId = event.strokeId,
                    colorIndex = event.colorIndex,
                    widthNorm = event.widthNorm,
                    points = listOf(event.x to event.y)
                )
                val updatedPage = page.copy(strokes = page.strokes + newStroke)
                copy(
                    currentPageIndex = event.pageIndex,
                    pages = pages + (event.pageIndex to updatedPage)
                )
            }
            is LectureEvent.StrokePoint -> {
                val page = pages[event.pageIndex] ?: return this
                val idx = page.strokes.indexOfLast { it.strokeId == event.strokeId }
                if (idx < 0) return this
                val target = page.strokes[idx]
                val updatedStroke = target.copy(points = target.points + (event.x to event.y))
                val mutableStrokes = page.strokes.toMutableList()
                mutableStrokes[idx] = updatedStroke
                copy(pages = pages + (event.pageIndex to page.copy(strokes = mutableStrokes)))
            }
            is LectureEvent.ClearOrUndo -> {
                val page = pages[event.pageIndex] ?: return this
                val updatedPage = if (event.isUndo) {
                    if (page.strokes.isNotEmpty()) {
                        page.copy(strokes = page.strokes.dropLast(1))
                    } else if (page.stamps.isNotEmpty()) {
                        page.copy(stamps = page.stamps.dropLast(1))
                    } else page
                } else {
                    page.copy(strokes = emptyList(), stamps = emptyList())
                }
                copy(pages = pages + (event.pageIndex to updatedPage))
            }
            is LectureEvent.DiagramStamp -> {
                val page = pages[event.pageIndex] ?: VectorPage(event.pageIndex, "Page ${event.pageIndex + 1}")
                val updatedPage = page.copy(
                    stamps = page.stamps + VectorStamp(event.stampId, event.x, event.y, event.customLabel)
                )
                copy(
                    currentPageIndex = event.pageIndex,
                    pages = pages + (event.pageIndex to updatedPage)
                )
            }
            is LectureEvent.LaserPointer -> {
                copy(
                    currentPageIndex = event.pageIndex,
                    laserX = event.x,
                    laserY = event.y,
                    isLaserActive = event.active
                )
            }
            is LectureEvent.TeacherFace -> {
                val decoded = SemanticFaceCodec.decode(event.faceBytes)
                if (decoded != null) copy(teacherFace = decoded) else this
            }
            is LectureEvent.AudioPacket -> this
        }
    }

    companion object {
        fun rebuildUntil(events: List<LectureEvent>, targetTimestampMs: Long): VectorBoardState {
            var state = VectorBoardState()
            for (ev in events) {
                if (ev.timestampMs > targetTimestampMs) break
                if (ev !is LectureEvent.AudioPacket) {
                    state = state.applyEvent(ev)
                }
            }
            return state
        }
    }
}

data class AirLecPlaybackState(
    val document: AirLecDocument? = null,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val playbackSpeed: Float = 1f,
    val boardState: VectorBoardState = VectorBoardState()
)

/**
 * Offline `.airlec` Lecture Player with exact audio+vector timeline synchronization,
 * instant scrubbing/seek, and variable playback speed (1x / 1.5x / 2x).
 */
class AirLecPlayer {
    private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
    private val audioPipeline = SemanticAudioPipeline()
    private var playJob: Job? = null

    private val _state = MutableStateFlow(AirLecPlaybackState())
    val state: StateFlow<AirLecPlaybackState> = _state.asStateFlow()

    fun load(doc: AirLecDocument) {
        stop()
        val initialBoard = VectorBoardState.rebuildUntil(doc.events, 0L)
        _state.value = AirLecPlaybackState(
            document = doc,
            isPlaying = false,
            positionMs = 0L,
            durationMs = doc.metadata.durationMs.coerceAtLeast(1000L),
            playbackSpeed = 1f,
            boardState = initialBoard
        )
    }

    fun togglePlayPause() {
        val current = _state.value
        if (current.document == null) return
        if (current.isPlaying) {
            pause()
        } else {
            val startPos = if (current.positionMs >= current.durationMs) 0L else current.positionMs
            playFrom(startPos)
        }
    }

    fun setSpeed(speed: Float) {
        val wasPlaying = _state.value.isPlaying
        val pos = _state.value.positionMs
        _state.value = _state.value.copy(playbackSpeed = speed)
        if (wasPlaying) {
            playFrom(pos)
        }
    }

    fun seekTo(targetMs: Long) {
        val doc = _state.value.document ?: return
        val clamped = targetMs.coerceIn(0L, _state.value.durationMs)
        val wasPlaying = _state.value.isPlaying
        pause()
        val rebuilt = VectorBoardState.rebuildUntil(doc.events, clamped)
        _state.value = _state.value.copy(positionMs = clamped, boardState = rebuilt)
        if (wasPlaying) {
            playFrom(clamped)
        }
    }

    private fun playFrom(startPosMs: Long) {
        val doc = _state.value.document ?: return
        playJob?.cancel()
        audioPipeline.ensurePlaybackStarted()

        val initialBoard = VectorBoardState.rebuildUntil(doc.events, startPosMs)
        _state.value = _state.value.copy(isPlaying = true, positionMs = startPosMs, boardState = initialBoard)

        playJob = scope.launch {
            val events = doc.events
            var eventIdx = events.indexOfFirst { it.timestampMs > startPosMs }
            if (eventIdx < 0) eventIdx = events.size

            var currentBoard = initialBoard
            val wallStart = System.currentTimeMillis()
            val speed = _state.value.playbackSpeed

            while (isActive && _state.value.isPlaying) {
                val elapsed = ((System.currentTimeMillis() - wallStart) * speed).toLong()
                val nowPos = (startPosMs + elapsed).coerceAtMost(_state.value.durationMs)

                while (eventIdx < events.size && events[eventIdx].timestampMs <= nowPos) {
                    val ev = events[eventIdx++]
                    if (ev is LectureEvent.AudioPacket) {
                        audioPipeline.playEncodedPacket(ev.encodedBytes)
                    } else {
                        currentBoard = currentBoard.applyEvent(ev)
                    }
                }

                _state.value = _state.value.copy(positionMs = nowPos, boardState = currentBoard)

                if (nowPos >= _state.value.durationMs && eventIdx >= events.size) {
                    _state.value = _state.value.copy(isPlaying = false)
                    audioPipeline.stopPlayback()
                    break
                }
                delay(16L)
            }
        }
    }

    fun pause() {
        playJob?.cancel()
        playJob = null
        audioPipeline.stopPlayback()
        _state.value = _state.value.copy(isPlaying = false)
    }

    fun stop() {
        pause()
        _state.value = AirLecPlaybackState()
    }

    fun release() {
        stop()
        audioPipeline.release()
    }
}
