package com.example.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.CastConnected
import androidx.compose.material.icons.rounded.FiberManualRecord
import androidx.compose.material.icons.rounded.Monitor
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.ScreenShare
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.StopCircle
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.WifiTethering
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.mirror.MirrorPeer
import com.example.mirror.MirrorRole
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LanMirrorColors

@Composable
fun HomeScreen(
    viewModel: LanMirrorViewModel,
    onConnectPeer: (MirrorPeer) -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current

    var pendingAudioGranted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var pendingNotificationsGranted by remember {
        mutableStateOf(
            Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        )
    }

    val projectionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            viewModel.startCasting(
                resultCode = result.resultCode,
                resultData = data,
                audioAllowed = pendingAudioGranted,
                notificationsAllowed = pendingNotificationsGranted
            )
        } else {
            viewModel.onProjectionDenied()
        }
    }

    val launchMediaProjection = {
        viewModel.onPreparingProjection()
        val manager = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        projectionLauncher.launch(manager.createScreenCaptureIntent())
    }

    val notificationsPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        pendingNotificationsGranted = granted
        launchMediaProjection()
    }

    val proceedWithNotificationsThenProjection = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notificationsPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            pendingNotificationsGranted = true
            launchMediaProjection()
        }
    }

    val audioPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        pendingAudioGranted = granted
        proceedWithNotificationsThenProjection()
    }

    val startSenderFlow = {
        val hasAudio = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (hasAudio) {
            pendingAudioGranted = true
            proceedWithNotificationsThenProjection()
        } else {
            viewModel.showAudioRationale(true)
        }
    }

    if (state.showAudioRationaleDialog) {
        AlertDialog(
            onDismissRequest = { viewModel.stopSession() },
            containerColor = LanMirrorColors.White,
            titleContentColor = LanMirrorColors.TextPrimary,
            textContentColor = LanMirrorColors.TextMuted,
            title = {
                Text(
                    text = stringResource(R.string.dialog_audio_title),
                    style = MaterialTheme.typography.titleMedium
                )
            },
            text = {
                Text(
                    text = stringResource(R.string.dialog_audio_message),
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.showAudioRationale(false)
                        audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = LanMirrorColors.Mint,
                        contentColor = LanMirrorColors.Ink
                    ),
                    modifier = Modifier.testTag("audio_dialog_continue")
                ) {
                    Text(
                        text = stringResource(R.string.dialog_audio_continue),
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        viewModel.showAudioRationale(false)
                        pendingAudioGranted = false
                        proceedWithNotificationsThenProjection()
                    },
                    modifier = Modifier.testTag("audio_dialog_video_only")
                ) {
                    Text(
                        text = stringResource(R.string.dialog_audio_video_only),
                        color = LanMirrorColors.TextPrimary,
                        style = MaterialTheme.typography.labelMedium
                    )
                }
            }
        )
    }

    Scaffold(
        containerColor = LanMirrorColors.Paper,
        contentWindowInsets = WindowInsets.safeDrawing
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 600.dp)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 14.dp)
            ) {
                HeaderSection()

                Spacer(modifier = Modifier.height(20.dp))

                HeroStatusCard(state = state)

                Spacer(modifier = Modifier.height(22.dp))

                Text(
                    text = stringResource(R.string.section_choose_role),
                    style = MaterialTheme.typography.titleMedium,
                    color = LanMirrorColors.TextPrimary
                )

                Spacer(modifier = Modifier.height(12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(11.dp)
                ) {
                    RoleCard(
                        selected = state.role == MirrorRole.SENDER,
                        icon = Icons.Rounded.ScreenShare,
                        title = stringResource(R.string.role_sender_title),
                        subtitle = stringResource(R.string.role_sender_sub),
                        enabled = !state.isActive && !state.isBusy && !state.isDiscovering,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("role_sender_card"),
                        onClick = { viewModel.selectRole(MirrorRole.SENDER) }
                    )
                    RoleCard(
                        selected = state.role == MirrorRole.RECEIVER,
                        icon = Icons.Rounded.Monitor,
                        title = stringResource(R.string.role_receiver_title),
                        subtitle = stringResource(R.string.role_receiver_sub),
                        enabled = !state.isActive && !state.isBusy && !state.isDiscovering,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("role_receiver_card"),
                        onClick = { viewModel.selectRole(MirrorRole.RECEIVER) }
                    )
                }

                Spacer(modifier = Modifier.height(16.dp))

                PrimaryActionButton(
                    role = state.role,
                    isActive = state.isActive,
                    isBusy = state.isBusy,
                    isDiscovering = state.isDiscovering,
                    onStartSender = startSenderFlow,
                    onStartDiscovery = { viewModel.startDiscovery() },
                    onStop = { viewModel.stopSession() }
                )

                Spacer(modifier = Modifier.height(14.dp))

                AnimatedVisibility(visible = state.role == MirrorRole.SENDER) {
                    SenderNoteCard()
                }

                AnimatedVisibility(visible = state.role == MirrorRole.RECEIVER) {
                    DiscoveredPeersCard(
                        isDiscovering = state.isDiscovering,
                        peers = state.peers,
                        onSelectPeer = { peer ->
                            viewModel.onPeerSelected(peer)
                            onConnectPeer(peer)
                        }
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))

                PrivacyLimitsCard()

                Spacer(modifier = Modifier.height(14.dp))

                Text(
                    text = stringResource(R.string.footer_native_ready),
                    style = MaterialTheme.typography.labelSmall,
                    fontSize = 10.sp,
                    color = LanMirrorColors.TextMuted,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(12.dp))
            }
        }
    }
}

@Composable
private fun HeaderSection() {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(11.dp)
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(LanMirrorColors.Ink),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.CastConnected,
                contentDescription = stringResource(R.string.cd_app_mark),
                tint = LanMirrorColors.Mint,
                modifier = Modifier.size(26.dp)
            )
        }

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.header_eyebrow),
                style = MaterialTheme.typography.labelSmall,
                color = LanMirrorColors.TextMuted
            )
            Text(
                text = stringResource(R.string.app_name),
                style = MaterialTheme.typography.headlineSmall,
                color = LanMirrorColors.TextPrimary
            )
        }

        Surface(
            color = LanMirrorColors.MintSoft,
            shape = RoundedCornerShape(20.dp)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Wifi,
                    contentDescription = stringResource(R.string.cd_lan_badge),
                    tint = LanMirrorColors.Ink,
                    modifier = Modifier.size(15.dp)
                )
                Text(
                    text = stringResource(R.string.badge_lan_only),
                    style = MaterialTheme.typography.labelMedium,
                    color = LanMirrorColors.Ink
                )
            }
        }
    }
}

@Composable
private fun HeroStatusCard(state: MirrorHomeUiState) {
    val isLiveOrSearching = state.isActive || state.isDiscovering || state.isBusy
    val dotColor = when {
        state.isActive && state.role == MirrorRole.SENDER -> LanMirrorColors.Amber
        state.isActive -> LanMirrorColors.Mint
        state.isDiscovering || state.isBusy -> LanMirrorColors.Amber
        else -> LanMirrorColors.ErrorDot
    }

    val pulseAlpha = if (isLiveOrSearching) {
        val transition = rememberInfiniteTransition(label = "signal_pulse")
        val animated by transition.animateFloat(
            initialValue = 0.45f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 900),
                repeatMode = RepeatMode.Reverse
            ),
            label = "pulse_alpha"
        )
        animated
    } else {
        1f
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(26.dp))
            .background(
                Brush.linearGradient(
                    colors = listOf(LanMirrorColors.Ink, LanMirrorColors.InkSurface)
                )
            )
            .padding(20.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.hero_label),
                    style = MaterialTheme.typography.bodyMedium,
                    color = LanMirrorColors.TextOnInkMuted
                )
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .alpha(pulseAlpha)
                        .clip(CircleShape)
                        .background(dotColor)
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            Row(
                modifier = Modifier.height(92.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.PhoneAndroid,
                    contentDescription = stringResource(R.string.cd_phone_sender),
                    tint = LanMirrorColors.Mint,
                    modifier = Modifier.size(52.dp)
                )
                Icon(
                    imageVector = Icons.Rounded.WifiTethering,
                    contentDescription = stringResource(R.string.cd_signal_bridge),
                    tint = LanMirrorColors.Mint.copy(alpha = pulseAlpha),
                    modifier = Modifier.size(34.dp)
                )
                Icon(
                    imageVector = Icons.Rounded.Monitor,
                    contentDescription = stringResource(R.string.cd_monitor_receiver),
                    tint = LanMirrorColors.TextOnInkSoft,
                    modifier = Modifier.size(54.dp)
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = state.statusTitle,
                style = MaterialTheme.typography.titleLarge,
                color = LanMirrorColors.White,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = state.statusMessage,
                style = MaterialTheme.typography.bodyMedium,
                color = LanMirrorColors.TextOnInkMuted,
                textAlign = TextAlign.Center
            )

            if (!state.endpointLabel.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(10.dp))
                Surface(
                    color = LanMirrorColors.InkDivider,
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text(
                        text = state.endpointLabel,
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = LanMirrorColors.Mint,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
            }

            if (state.isBusy || state.isDiscovering) {
                Spacer(modifier = Modifier.height(12.dp))
                CircularProgressIndicator(
                    color = LanMirrorColors.Mint,
                    strokeWidth = 2.5.dp,
                    modifier = Modifier.size(22.dp)
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            HorizontalDivider(color = LanMirrorColors.InkDivider)

            Spacer(modifier = Modifier.height(12.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Security,
                    contentDescription = stringResource(R.string.cd_local_shield),
                    tint = LanMirrorColors.Mint,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = stringResource(R.string.hero_local_banner),
                    style = MaterialTheme.typography.labelSmall,
                    color = LanMirrorColors.TextOnInkSoft
                )
            }
        }
    }
}

@Composable
private fun RoleCard(
    selected: Boolean,
    icon: ImageVector,
    title: String,
    subtitle: String,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val containerColor = if (selected) LanMirrorColors.MintSurface else LanMirrorColors.White
    val borderColor = if (selected) LanMirrorColors.Mint else LanMirrorColors.Line
    val iconContainer = if (selected) LanMirrorColors.Mint else LanMirrorColors.IconNeutralBg

    Surface(
        modifier = modifier
            .heightIn(min = 142.dp)
            .minimumInteractiveComponentSize()
            .alpha(if (enabled) 1f else 0.65f)
            .clip(RoundedCornerShape(20.dp))
            .clickable(
                enabled = enabled,
                role = Role.RadioButton,
                onClick = onClick
            ),
        color = containerColor,
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(1.5.dp, borderColor)
    ) {
        Box(modifier = Modifier.padding(14.dp)) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .size(17.dp)
                    .clip(CircleShape)
                    .background(
                        if (selected) LanMirrorColors.Mint else Color.Transparent
                    )
                    .border(
                        width = 1.5.dp,
                        color = if (selected) LanMirrorColors.Ink else LanMirrorColors.RadioUnselected,
                        shape = CircleShape
                    )
            )

            Column(modifier = Modifier.fillMaxWidth()) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(iconContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = LanMirrorColors.Ink,
                        modifier = Modifier.size(22.dp)
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))

                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = LanMirrorColors.TextPrimary
                )

                Spacer(modifier = Modifier.height(4.dp))

                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = LanMirrorColors.TextMuted
                )
            }
        }
    }
}

@Composable
private fun PrimaryActionButton(
    role: MirrorRole,
    isActive: Boolean,
    isBusy: Boolean,
    isDiscovering: Boolean,
    onStartSender: () -> Unit,
    onStartDiscovery: () -> Unit,
    onStop: () -> Unit
) {
    val isStopMode = if (role == MirrorRole.SENDER) {
        isActive || isBusy
    } else {
        isDiscovering
    }

    val buttonLabel = when {
        role == MirrorRole.SENDER && isStopMode -> stringResource(R.string.action_stop_session)
        role == MirrorRole.SENDER -> stringResource(R.string.action_start_cast)
        isStopMode -> stringResource(R.string.action_stop_discovery)
        else -> stringResource(R.string.action_start_discovery)
    }

    val buttonIcon = when {
        isStopMode -> Icons.Rounded.StopCircle
        role == MirrorRole.SENDER -> Icons.Rounded.Cast
        else -> Icons.Rounded.Search
    }

    Button(
        onClick = {
            when {
                isStopMode -> onStop()
                role == MirrorRole.SENDER -> onStartSender()
                else -> onStartDiscovery()
            }
        },
        enabled = !isBusy || isStopMode,
        shape = RoundedCornerShape(17.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = LanMirrorColors.Mint,
            contentColor = LanMirrorColors.Ink
        ),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 54.dp)
            .testTag("primary_action_button")
    ) {
        Icon(
            imageVector = buttonIcon,
            contentDescription = null,
            modifier = Modifier.size(21.dp)
        )
        Spacer(modifier = Modifier.width(9.dp))
        Text(
            text = buttonLabel,
            style = MaterialTheme.typography.labelLarge
        )
    }
}

@Composable
private fun SenderNoteCard() {
    Surface(
        color = LanMirrorColors.White,
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, LanMirrorColors.Line),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(11.dp),
            verticalAlignment = Alignment.Top
        ) {
            Icon(
                imageVector = Icons.Rounded.FiberManualRecord,
                contentDescription = null,
                tint = LanMirrorColors.Ink,
                modifier = Modifier
                    .padding(top = 2.dp)
                    .size(18.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.note_projection_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontSize = 13.sp,
                    color = LanMirrorColors.TextPrimary
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.note_projection_body),
                    style = MaterialTheme.typography.labelSmall,
                    color = LanMirrorColors.TextMuted
                )
            }
        }
    }
}

@Composable
private fun DiscoveredPeersCard(
    isDiscovering: Boolean,
    peers: List<MirrorPeer>,
    onSelectPeer: (MirrorPeer) -> Unit
) {
    Surface(
        color = LanMirrorColors.White,
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, LanMirrorColors.Line),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(
                text = stringResource(R.string.section_discovered_peers),
                style = MaterialTheme.typography.titleMedium,
                color = LanMirrorColors.TextPrimary
            )
            Spacer(modifier = Modifier.height(8.dp))

            if (peers.isEmpty()) {
                Text(
                    text = stringResource(
                        if (isDiscovering) R.string.peers_empty_discovering
                        else R.string.peers_empty_idle
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = LanMirrorColors.TextMuted
                )
            } else {
                peers.forEachIndexed { index, peer ->
                    if (index > 0) {
                        HorizontalDivider(color = LanMirrorColors.Line)
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { onSelectPeer(peer) }
                            .padding(vertical = 10.dp, horizontal = 4.dp)
                            .testTag("peer_item_card_${peer.host}_${peer.port}"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CastConnected,
                            contentDescription = stringResource(R.string.cd_connect_peer),
                            tint = LanMirrorColors.Ink,
                            modifier = Modifier.size(20.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = peer.name,
                                style = MaterialTheme.typography.titleSmall,
                                fontSize = 15.sp,
                                color = LanMirrorColors.TextPrimary
                            )
                            Text(
                                text = "${peer.host}:${peer.port}",
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 11.sp,
                                color = LanMirrorColors.TextMuted
                            )
                        }
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                            contentDescription = null,
                            tint = LanMirrorColors.TextMuted,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PrivacyLimitsCard() {
    Surface(
        color = LanMirrorColors.AmberSurface,
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, LanMirrorColors.AmberBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            Text(
                text = stringResource(R.string.limits_title),
                style = MaterialTheme.typography.titleSmall,
                fontSize = 13.sp,
                color = LanMirrorColors.TextPrimary
            )
            Text(
                text = stringResource(R.string.limits_bullet_1),
                style = MaterialTheme.typography.labelSmall,
                lineHeight = 18.sp,
                color = LanMirrorColors.LimitText
            )
            Text(
                text = stringResource(R.string.limits_bullet_2),
                style = MaterialTheme.typography.labelSmall,
                lineHeight = 18.sp,
                color = LanMirrorColors.LimitText
            )
            Text(
                text = stringResource(R.string.limits_bullet_3),
                style = MaterialTheme.typography.labelSmall,
                lineHeight = 18.sp,
                color = LanMirrorColors.LimitText
            )
        }
    }
}
