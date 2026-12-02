package com.example.ui

import android.app.Application
import android.content.Intent
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.R
import com.example.mirror.DiscoveryState
import com.example.mirror.LanMirrorStreamService
import com.example.mirror.MirrorPeer
import com.example.mirror.MirrorRole
import com.example.mirror.MirrorSessionBus
import com.example.mirror.NsdDiscoveryClient
import com.example.mirror.SenderSessionState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update

data class MirrorHomeUiState(
    val role: MirrorRole = MirrorRole.SENDER,
    val statusTitle: String = "",
    val statusMessage: String = "",
    val isBusy: Boolean = false,
    val isActive: Boolean = false,
    val isDiscovering: Boolean = false,
    val isError: Boolean = false,
    val peers: List<MirrorPeer> = emptyList(),
    val endpointLabel: String? = null,
    val showAudioRationaleDialog: Boolean = false
)

private data class LocalUiState(
    val role: MirrorRole = MirrorRole.SENDER,
    val statusTitleOverride: String? = null,
    val statusMessageOverride: String? = null,
    val isBusy: Boolean = false,
    val isError: Boolean = false,
    val showAudioRationaleDialog: Boolean = false
)

class LanMirrorViewModel(application: Application) : AndroidViewModel(application) {
    private val appContext = application.applicationContext
    private val discoveryClient = NsdDiscoveryClient(appContext)

    private val localState = MutableStateFlow(
        LocalUiState(
            statusMessageOverride = appContext.getString(R.string.status_default_choose_role)
        )
    )

    val uiState: StateFlow<MirrorHomeUiState> = combine(
        localState,
        MirrorSessionBus.senderState,
        discoveryClient.state
    ) { local, sender, discovery ->
        when (local.role) {
            MirrorRole.SENDER -> mapSenderUiState(local, sender)
            MirrorRole.RECEIVER -> mapReceiverUiState(local, discovery)
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = MirrorHomeUiState(
            role = MirrorRole.SENDER,
            statusTitle = appContext.getString(R.string.status_title_idle),
            statusMessage = appContext.getString(R.string.status_default_choose_role)
        )
    )

    private fun mapSenderUiState(
        local: LocalUiState,
        sender: SenderSessionState
    ): MirrorHomeUiState {
        return when (sender) {
            SenderSessionState.Idle -> MirrorHomeUiState(
                role = MirrorRole.SENDER,
                statusTitle = local.statusTitleOverride
                    ?: if (local.isBusy) {
                        appContext.getString(R.string.status_title_preparing)
                    } else {
                        appContext.getString(R.string.status_title_idle)
                    },
                statusMessage = local.statusMessageOverride
                    ?: appContext.getString(R.string.status_role_sender_hint),
                isBusy = local.isBusy,
                isActive = false,
                isError = local.isError,
                showAudioRationaleDialog = local.showAudioRationaleDialog
            )

            is SenderSessionState.Advertising -> {
                val baseMsg = local.statusMessageOverride
                    ?: appContext.getString(R.string.status_sender_waiting_peer)
                MirrorHomeUiState(
                    role = MirrorRole.SENDER,
                    statusTitle = appContext.getString(R.string.status_title_waiting_peer),
                    statusMessage = baseMsg,
                    isBusy = false,
                    isActive = true,
                    endpointLabel = "${sender.host}:${sender.port}",
                    showAudioRationaleDialog = false
                )
            }

            is SenderSessionState.Streaming -> MirrorHomeUiState(
                role = MirrorRole.SENDER,
                statusTitle = appContext.getString(R.string.status_title_streaming),
                statusMessage = appContext.getString(R.string.status_sender_streaming),
                isBusy = false,
                isActive = true,
                endpointLabel = sender.peerAddress,
                showAudioRationaleDialog = false
            )

            is SenderSessionState.Error -> MirrorHomeUiState(
                role = MirrorRole.SENDER,
                statusTitle = appContext.getString(R.string.status_title_error),
                statusMessage = sender.message,
                isBusy = false,
                isActive = false,
                isError = true,
                showAudioRationaleDialog = false
            )
        }
    }

    private fun mapReceiverUiState(
        local: LocalUiState,
        discovery: DiscoveryState
    ): MirrorHomeUiState {
        return when (discovery) {
            DiscoveryState.Idle -> MirrorHomeUiState(
                role = MirrorRole.RECEIVER,
                statusTitle = local.statusTitleOverride
                    ?: if (local.isBusy) {
                        appContext.getString(R.string.status_title_preparing)
                    } else {
                        appContext.getString(R.string.status_title_idle)
                    },
                statusMessage = local.statusMessageOverride
                    ?: appContext.getString(R.string.status_role_receiver_hint),
                isBusy = local.isBusy,
                isActive = false,
                isDiscovering = false,
                isError = local.isError
            )

            is DiscoveryState.Searching -> MirrorHomeUiState(
                role = MirrorRole.RECEIVER,
                statusTitle = appContext.getString(R.string.status_title_discovering),
                statusMessage = appContext.getString(R.string.status_discovering),
                isBusy = false,
                isActive = false,
                isDiscovering = true,
                peers = discovery.peers
            )

            is DiscoveryState.Error -> MirrorHomeUiState(
                role = MirrorRole.RECEIVER,
                statusTitle = appContext.getString(R.string.status_title_error),
                statusMessage = appContext.getString(R.string.status_discovery_failed),
                isBusy = false,
                isActive = false,
                isDiscovering = false,
                isError = true
            )
        }
    }

    fun selectRole(role: MirrorRole) {
        val currentSender = MirrorSessionBus.senderState.value
        if (currentSender is SenderSessionState.Advertising || currentSender is SenderSessionState.Streaming) {
            return
        }
        if (role == MirrorRole.SENDER) {
            discoveryClient.stopDiscovery()
        }
        MirrorSessionBus.updateSenderState(SenderSessionState.Idle)
        val hint = if (role == MirrorRole.SENDER) {
            appContext.getString(R.string.status_role_sender_hint)
        } else {
            appContext.getString(R.string.status_role_receiver_hint)
        }
        localState.update {
            it.copy(
                role = role,
                statusTitleOverride = null,
                statusMessageOverride = hint,
                isBusy = false,
                isError = false
            )
        }
    }

    fun showAudioRationale(show: Boolean) {
        localState.update {
            it.copy(
                showAudioRationaleDialog = show,
                isBusy = if (show) true else it.isBusy
            )
        }
    }

    fun onPreparingProjection() {
        MirrorSessionBus.updateSenderState(SenderSessionState.Idle)
        localState.update {
            it.copy(
                isBusy = true,
                isError = false,
                statusTitleOverride = appContext.getString(R.string.status_title_preparing),
                statusMessageOverride = appContext.getString(R.string.status_requesting_projection),
                showAudioRationaleDialog = false
            )
        }
    }

    fun onProjectionDenied() {
        MirrorSessionBus.updateSenderState(SenderSessionState.Idle)
        localState.update {
            it.copy(
                isBusy = false,
                isError = true,
                statusTitleOverride = appContext.getString(R.string.status_title_error),
                statusMessageOverride = appContext.getString(R.string.status_projection_denied),
                showAudioRationaleDialog = false
            )
        }
    }

    fun startCasting(
        resultCode: Int,
        resultData: Intent,
        audioAllowed: Boolean,
        notificationsAllowed: Boolean
    ) {
        val statusSuffix = buildString {
            append(appContext.getString(R.string.status_sender_waiting_peer))
            if (!audioAllowed) {
                append(appContext.getString(R.string.status_sender_no_audio_suffix))
            }
            if (!notificationsAllowed) {
                append(appContext.getString(R.string.status_sender_no_notif_suffix))
            }
        }
        localState.update {
            it.copy(
                isBusy = false,
                isError = false,
                statusTitleOverride = null,
                statusMessageOverride = statusSuffix,
                showAudioRationaleDialog = false
            )
        }

        val serviceIntent = Intent(appContext, LanMirrorStreamService::class.java).apply {
            putExtra(LanMirrorStreamService.EXTRA_RESULT_CODE, resultCode)
            putExtra(LanMirrorStreamService.EXTRA_RESULT_DATA, resultData)
        }
        ContextCompat.startForegroundService(appContext, serviceIntent)
    }

    fun startDiscovery() {
        localState.update {
            it.copy(
                isBusy = false,
                isError = false,
                statusTitleOverride = null,
                statusMessageOverride = null
            )
        }
        discoveryClient.startDiscovery()
    }

    fun onPeerSelected(peer: MirrorPeer) {
        discoveryClient.stopDiscovery()
        localState.update {
            it.copy(
                isBusy = false,
                isError = false,
                statusTitleOverride = null,
                statusMessageOverride = appContext.getString(
                    R.string.status_connecting_peer,
                    peer.name
                )
            )
        }
    }

    fun stopSession() {
        discoveryClient.stopDiscovery()
        appContext.stopService(Intent(appContext, LanMirrorStreamService::class.java))
        MirrorSessionBus.updateSenderState(SenderSessionState.Idle)
        localState.update {
            it.copy(
                isBusy = false,
                isError = false,
                statusTitleOverride = appContext.getString(R.string.status_title_idle),
                statusMessageOverride = appContext.getString(R.string.status_session_stopped),
                showAudioRationaleDialog = false
            )
        }
    }

    override fun onCleared() {
        discoveryClient.stopDiscovery()
        super.onCleared()
    }
}
