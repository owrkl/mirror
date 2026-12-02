package com.example.ui

import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.StopCircle
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.mirror.MirrorReceiverClient
import com.example.mirror.ReceiverStreamState
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LanMirrorColors

@Composable
fun ReceiverScreen(
    peerName: String,
    host: String,
    port: Int,
    onStopAndExit: () -> Unit
) {
    val client = remember(host, port) { MirrorReceiverClient(host, port) }
    val streamState by client.state.collectAsStateWithLifecycle()
    var hudVisible by remember { mutableStateOf(true) }

    LaunchedEffect(client) {
        client.start()
    }

    DisposableEffect(client) {
        onDispose {
            client.stop()
        }
    }

    BackHandler {
        client.stop()
        onStopAndExit()
    }

    val statusText = when (val s = streamState) {
        is ReceiverStreamState.Connecting -> {
            "${stringResource(R.string.receiver_connecting)}\n$host:$port"
        }
        is ReceiverStreamState.Connected -> {
            if (s.videoActive) {
                stringResource(R.string.receiver_connected)
            } else {
                "${stringResource(R.string.receiver_connected)}\n${stringResource(R.string.receiver_connected_hint)}"
            }
        }
        is ReceiverStreamState.Disconnected -> {
            stringResource(R.string.receiver_disconnected, s.message)
        }
    }

    val statusDotColor = when (val s = streamState) {
        is ReceiverStreamState.Connecting -> LanMirrorColors.Amber
        is ReceiverStreamState.Connected -> if (s.videoActive) LanMirrorColors.Mint else LanMirrorColors.Amber
        is ReceiverStreamState.Disconnected -> LanMirrorColors.ErrorDot
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(LanMirrorColors.Ink)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = { hudVisible = !hudVisible }
            )
            .testTag("receiver_toggle_hud_surface")
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                SurfaceView(ctx).apply {
                    keepScreenOn = true
                    holder.addCallback(object : SurfaceHolder.Callback {
                        override fun surfaceCreated(holder: SurfaceHolder) {
                            client.attachSurface(holder.surface)
                        }

                        override fun surfaceChanged(
                            holder: SurfaceHolder,
                            format: Int,
                            width: Int,
                            height: Int
                        ) {
                            client.attachSurface(holder.surface)
                        }

                        override fun surfaceDestroyed(holder: SurfaceHolder) {
                            client.detachSurface()
                        }
                    })
                }
            }
        )

        AnimatedVisibility(
            visible = hudVisible || streamState !is ReceiverStreamState.Connected,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                Surface(
                    color = LanMirrorColors.Ink.copy(alpha = 0.85f),
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(16.dp)
                        .fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(9.dp)
                                    .clip(CircleShape)
                                    .background(statusDotColor)
                            )
                            Text(
                                text = peerName,
                                style = MaterialTheme.typography.titleSmall,
                                color = LanMirrorColors.White
                            )
                            Text(
                                text = "$host:$port",
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                color = LanMirrorColors.Mint
                            )
                        }
                        Text(
                            text = statusText,
                            style = MaterialTheme.typography.bodySmall,
                            color = LanMirrorColors.TextOnInkSoft,
                            textAlign = TextAlign.Center
                        )
                    }
                }

                Button(
                    onClick = {
                        client.stop()
                        onStopAndExit()
                    },
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = LanMirrorColors.Mint,
                        contentColor = LanMirrorColors.Ink
                    ),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(18.dp)
                        .heightIn(min = 50.dp)
                        .testTag("receiver_stop_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.StopCircle,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.receiver_stop_button),
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }
        }
    }
}
