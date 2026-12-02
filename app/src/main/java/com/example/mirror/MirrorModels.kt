package com.example.mirror

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class MirrorRole {
    SENDER,
    RECEIVER
}

data class MirrorPeer(
    val name: String,
    val host: String,
    val port: Int
)

sealed interface SenderSessionState {
    data object Idle : SenderSessionState
    data class Advertising(
        val serviceName: String,
        val host: String,
        val port: Int,
        val audioEnabled: Boolean
    ) : SenderSessionState

    data class Streaming(
        val peerAddress: String,
        val audioEnabled: Boolean
    ) : SenderSessionState

    data class Error(val message: String) : SenderSessionState
}

sealed interface DiscoveryState {
    data object Idle : DiscoveryState
    data class Searching(val peers: List<MirrorPeer>) : DiscoveryState
    data class Error(val errorCode: Int) : DiscoveryState
}

sealed interface ReceiverStreamState {
    data class Connecting(val host: String, val port: Int) : ReceiverStreamState
    data class Connected(
        val host: String,
        val port: Int,
        val videoActive: Boolean,
        val audioActive: Boolean
    ) : ReceiverStreamState

    data class Disconnected(val message: String) : ReceiverStreamState
}

object MirrorProtocol {
    const val SERVICE_TYPE = "_lanmirror._tcp."
    const val TYPE_VIDEO_CONFIG = 1
    const val TYPE_VIDEO = 2
    const val TYPE_AUDIO_PCM = 3
    const val MAX_FRAME_BYTES = 8_388_608
    const val AUDIO_SAMPLE_RATE = 44_100
}

object MirrorSessionBus {
    private val _senderState = MutableStateFlow<SenderSessionState>(SenderSessionState.Idle)
    val senderState: StateFlow<SenderSessionState> = _senderState.asStateFlow()

    fun updateSenderState(state: SenderSessionState) {
        _senderState.value = state
    }
}
