package com.talke.app

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Link
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import com.talke.app.ui.ForwardingScreen
import com.talke.app.ui.LinkScreen
import com.talke.app.ui.ProfilesScreen
import com.talke.app.ui.StatusScreen
import com.talke.app.ui.TalkeViewModel
import com.talke.app.ui.TalkeTheme
import com.talke.app.ui.UiState

private enum class Destination(val label: String) {
    STATUS("status"),
    PROFILES("esims"),
    FORWARDING("forwarding"),
    LINK("link"),
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            TalkeTheme {
                val model: TalkeViewModel = viewModel()
                val state by model.state.collectAsState()
                AskForPermissions()
                TalkeScaffold(state = state, model = model)
            }
        }
    }
}

/**
 * the permissions this app cannot work without, asked once. forwarding needs
 * CALL_PHONE, the sim lookup needs READ_PHONE_STATE, the link needs RECEIVE_SMS.
 */
@Composable
private fun AskForPermissions() {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { }

    LaunchedEffect(Unit) {
        val wanted = buildList {
            add(Manifest.permission.READ_PHONE_STATE)
            add(Manifest.permission.RECEIVE_SMS)
            add(Manifest.permission.CALL_PHONE)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }.filter { permission ->
            ContextCompat.checkSelfPermission(context, permission) != PackageManager.PERMISSION_GRANTED
        }

        if (wanted.isNotEmpty()) {
            launcher.launch(wanted.toTypedArray())
        }
    }
}

@Composable
private fun TalkeScaffold(state: UiState, model: TalkeViewModel) {
    var destination by remember { mutableStateOf(Destination.STATUS) }
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(state.message) {
        state.message?.let {
            snackbar.showSnackbar(it)
            model.clearMessages()
        }
    }
    LaunchedEffect(state.error) {
        state.error?.let {
            snackbar.showSnackbar(it)
            model.clearMessages()
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = destination == Destination.STATUS,
                    onClick = { destination = Destination.STATUS },
                    icon = { Icon(Icons.Filled.Home, contentDescription = null) },
                    label = { Text("status") },
                )
                NavigationBarItem(
                    selected = destination == Destination.PROFILES,
                    onClick = { destination = Destination.PROFILES },
                    icon = { Icon(Icons.Filled.List, contentDescription = null) },
                    label = { Text("esims") },
                )
                NavigationBarItem(
                    selected = destination == Destination.FORWARDING,
                    onClick = { destination = Destination.FORWARDING },
                    icon = { Icon(Icons.Filled.Call, contentDescription = null) },
                    label = { Text("forward") },
                )
                NavigationBarItem(
                    selected = destination == Destination.LINK,
                    onClick = { destination = Destination.LINK },
                    icon = { Icon(Icons.Filled.Link, contentDescription = null) },
                    label = { Text("link") },
                )
            }
        },
    ) { padding ->
        val contentModifier = Modifier.padding(padding)
        when (destination) {
            Destination.STATUS -> StatusScreen(state, model, contentModifier)
            Destination.PROFILES -> ProfilesScreen(state, model, contentModifier)
            Destination.FORWARDING -> ForwardingScreen(state, model, contentModifier)
            Destination.LINK -> LinkScreen(state, model, contentModifier)
        }
    }
}
