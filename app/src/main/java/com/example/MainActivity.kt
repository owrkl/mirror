package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.example.ui.HomeScreen
import com.example.ui.LanMirrorViewModel
import com.example.ui.ReceiverScreen
import com.example.ui.theme.LanMirrorTheme
import kotlinx.serialization.Serializable

@Serializable
object HomeRoute

@Serializable
data class ReceiverRoute(
    val name: String,
    val host: String,
    val port: Int
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            LanMirrorTheme {
                val navController = rememberNavController()
                val viewModel: LanMirrorViewModel = viewModel()

                NavHost(
                    navController = navController,
                    startDestination = HomeRoute
                ) {
                    composable<HomeRoute> {
                        HomeScreen(
                            viewModel = viewModel,
                            onConnectPeer = { peer ->
                                navController.navigate(
                                    ReceiverRoute(
                                        name = peer.name,
                                        host = peer.host,
                                        port = peer.port
                                    )
                                )
                            }
                        )
                    }
                    composable<ReceiverRoute> { backStackEntry ->
                        val route = backStackEntry.toRoute<ReceiverRoute>()
                        ReceiverScreen(
                            peerName = route.name,
                            host = route.host,
                            port = route.port,
                            onStopAndExit = {
                                viewModel.stopSession()
                                navController.popBackStack()
                            }
                        )
                    }
                }
            }
        }
    }
}
