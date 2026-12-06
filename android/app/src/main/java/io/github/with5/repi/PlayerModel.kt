package io.github.with5.repi

import android.app.Application
import android.content.ComponentName
import android.net.Uri
import android.os.Bundle
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionToken
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** What the screens show of playback. */
data class PlayState(
    val materialId: String? = null,
    val index: Int = 0,
    val playing: Boolean = false,
    val positionMs: Long = 0,
    val mode: Mode = Mode.LoopAll,
    val repeat: Int = 3,
    val rep: Int = 0,
    val speed: Float = 1f,
    val sleepUntil: Long = 0,
    val rangeStart: Int = -1,
    val rangeEnd: Int = -1,
)

/** The app's view of the playback service, through a MediaController. */
class PlayerModel(app: Application) : AndroidViewModel(app) {
    val library = Library.get(app)
    private val settings = Settings(app)

    private val _state = MutableStateFlow(PlayState(speed = settings.speed))
    val state: StateFlow<PlayState> = _state.asStateFlow()

    private val _showTranslation = MutableStateFlow(settings.showTranslation)
    val showTranslation: StateFlow<Boolean> = _showTranslation.asStateFlow()
    private val _hideText = MutableStateFlow(settings.hideText)
    val hideText: StateFlow<Boolean> = _hideText.asStateFlow()

    /** The material whose screen is open; null shows the library. */
    private val _openId = MutableStateFlow<String?>(null)
    val openId: StateFlow<String?> = _openId.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    private var controller: MediaController? = null

    init {
        viewModelScope.launch {
            val token = SessionToken(app, ComponentName(app, PlaybackService::class.java))
            val c = MediaController.Builder(app, token).buildAsync().await()
            controller = c
            c.addListener(object : Player.Listener {
                override fun onEvents(player: Player, events: Player.Events) = sync()
            })
            sync()
            // The word highlight follows the sound; and sessionExtras
            // changes do not come as player events.
            while (isActive) {
                delay(if (c.isPlaying) 50 else 250)
                sync()
            }
        }
    }

    private fun sync() {
        val c = controller ?: return
        val extras = c.sessionExtras
        _state.update {
            it.copy(
                materialId = if (extras.containsKey(PlaybackService.KEY_MATERIAL)) {
                    extras.getString(PlaybackService.KEY_MATERIAL)
                } else {
                    it.materialId
                },
                index = if (c.mediaItemCount > 0) c.currentMediaItemIndex else it.index,
                playing = c.playWhenReady,
                positionMs = c.currentPosition,
                mode = Mode.entries.getOrElse(extras.getInt(PlaybackService.KEY_MODE, it.mode.ordinal)) { Mode.LoopAll },
                repeat = extras.getInt(PlaybackService.KEY_REPEAT, it.repeat),
                rep = extras.getInt(PlaybackService.KEY_REP, 0),
                speed = c.playbackParameters.speed,
                sleepUntil = extras.getLong(PlaybackService.KEY_SLEEP, it.sleepUntil),
                rangeStart = extras.getInt(PlaybackService.KEY_RANGE_START, it.rangeStart),
                rangeEnd = extras.getInt(PlaybackService.KEY_RANGE_END, it.rangeEnd),
            )
        }
    }

    /** Opens the screen of material [id] and starts reading it. */
    fun open(id: String, play: Boolean = true, index: Int = -1) {
        _openId.value = id
        val c = controller
        if (c == null) {
            viewModelScope.launch { // not connected yet: try again shortly
                delay(200)
                open(id, play, index)
            }
            return
        }
        if (_state.value.materialId == id && c.mediaItemCount > 0) {
            if (index >= 0) c.seekTo(index, 0)
            if (play && !c.playWhenReady) c.play()
            return
        }
        val start = if (index >= 0) index else library.progress(id).index
        // A sentence range belongs to the material it was chosen on.
        _state.update { it.copy(materialId = id, index = start, rep = 0, rangeStart = -1, rangeEnd = -1) }
        c.sendCustomCommand(
            SessionCommand(PlaybackService.CMD_OPEN, Bundle.EMPTY),
            Bundle().apply {
                putString(PlaybackService.KEY_MATERIAL, id)
                putBoolean(PlaybackService.KEY_PLAY, play)
                putInt(PlaybackService.KEY_INDEX, index)
            },
        )
    }

    fun close() {
        _openId.value = null
    }

    fun togglePlay() {
        val c = controller ?: return
        if (c.playWhenReady) c.pause() else c.play()
    }

    fun pause() {
        controller?.pause()
    }

    fun next() = controller?.seekToNextMediaItem()
    fun previous() = controller?.seekToPreviousMediaItem()

    /** Jumps to sentence [i] and plays it. A jump outside a sentence range clears that range. */
    fun seekTo(i: Int) {
        val c = controller ?: return
        val s = _state.value
        if (s.rangeStart >= 0 && s.rangeEnd >= s.rangeStart && (i < s.rangeStart || i > s.rangeEnd)) {
            setRange(-1, -1)
        }
        c.seekTo(i, 0)
        c.play()
    }

    /** [minutes] of 0 cancels. The player stops at the end of the sentence that is on when time runs out. */
    fun setSleep(minutes: Int) {
        val until = if (minutes <= 0) 0L else System.currentTimeMillis() + minutes * 60_000L
        _state.update { it.copy(sleepUntil = until) }
        controller?.sendCustomCommand(
            SessionCommand(PlaybackService.CMD_SLEEP, Bundle.EMPTY),
            Bundle().apply { putLong(PlaybackService.KEY_SLEEP, until) },
        )
    }

    /** A range loops from [start] through [end]. [end] below [start] means the end is not chosen yet. */
    fun setRange(start: Int, end: Int) {
        _state.update { it.copy(rangeStart = start, rangeEnd = end) }
        controller?.sendCustomCommand(
            SessionCommand(PlaybackService.CMD_RANGE, Bundle.EMPTY),
            Bundle().apply {
                putInt(PlaybackService.KEY_RANGE_START, start)
                putInt(PlaybackService.KEY_RANGE_END, end)
            },
        )
    }

    fun setMode(mode: Mode, repeat: Int) {
        _state.update { it.copy(mode = mode, repeat = repeat) }
        controller?.sendCustomCommand(
            SessionCommand(PlaybackService.CMD_MODE, Bundle.EMPTY),
            Bundle().apply {
                putInt(PlaybackService.KEY_MODE, mode.ordinal)
                putInt(PlaybackService.KEY_REPEAT, repeat)
            },
        )
    }

    fun setSpeed(speed: Float) {
        settings.speed = speed
        controller?.setPlaybackSpeed(speed)
        _state.update { it.copy(speed = speed) }
    }

    fun setShowTranslation(v: Boolean) {
        settings.showTranslation = v
        _showTranslation.value = v
    }

    fun setHideText(v: Boolean) {
        settings.hideText = v
        _hideText.value = v
    }

    /** Imports a pack and opens it, paused. */
    fun import(uri: Uri) {
        viewModelScope.launch {
            try {
                val m = library.import(uri)
                _message.value = "已导入：${m.manifest.title}"
                open(m.id, play = false)
            } catch (e: Exception) {
                _message.value = "导入失败：" + (e.message ?: e.javaClass.simpleName)
            }
        }
    }

    fun delete(id: String) {
        viewModelScope.launch {
            if (_state.value.materialId == id) {
                controller?.stop()
                controller?.clearMediaItems()
                _state.update { it.copy(materialId = null) }
            }
            library.delete(id)
        }
    }

    fun messageShown() {
        _message.value = null
    }

    override fun onCleared() {
        controller?.release()
    }
}
