package com.jarvis.app.service

import com.jarvis.app.ui.avatar.AvatarState
import com.jarvis.core.voice.VoiceSession
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/** One chat line on the main screen. */
data class ChatLine(val fromUser: Boolean, val text: String, val at: Long = System.currentTimeMillis())

/**
 * Live session state shared by the service, the main screen, the assistant sheet and the floating
 * bubble. The [VoiceSession.Ui] side is written by the running session.
 */
object SessionBus : VoiceSession.Ui {
    private val _active = MutableStateFlow(false)
    val active: StateFlow<Boolean> = _active

    private val _avatar = MutableStateFlow(AvatarState.IDLE)
    val avatar: StateFlow<AvatarState> = _avatar

    private val _chat = MutableStateFlow<List<ChatLine>>(emptyList())
    val chat: StateFlow<List<ChatLine>> = _chat

    private val _step = MutableStateFlow<String?>(null)
    val step: StateFlow<String?> = _step

    private val _taskRunning = MutableStateFlow(false)
    val taskRunning: StateFlow<Boolean> = _taskRunning

    /** Source of the avatar's mouth: RMS of the audio playing right now. */
    @Volatile var amplitudeSource: () -> Float = { 0f }

    /** The running session's controls (set by SessionService). */
    @Volatile var controls: SessionControls? = null

    fun setActive(a: Boolean) { _active.value = a; if (!a) { _taskRunning.value = false; _step.value = null; _avatar.value = AvatarState.IDLE } }

    override fun onState(state: VoiceSession.State) { _avatar.value = AvatarState.from(state) }
    override fun onUserText(text: String) = append(ChatLine(true, text))
    override fun onJarvisText(text: String) = append(ChatLine(false, text))
    override fun onStep(status: String?) { _step.value = status }
    override fun onTaskRunning(running: Boolean) { _taskRunning.value = running }
    override fun onEnded(reason: VoiceSession.EndReason, detail: String) {
        controls?.onSessionEnded()
    }

    private fun append(line: ChatLine) = _chat.update { (it + line).takeLast(200) }

    /** Stop button in the bubble: terminates the current task with CANCELLED. */
    fun stopTask() { controls?.cancelTask() }
}

interface SessionControls {
    /** Cancels the current task (the loop ends with StopReason.CANCELLED). */
    fun cancelTask()
    fun endSession()
    fun onSessionEnded()
}
