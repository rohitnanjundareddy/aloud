package com.freetts

import android.content.ComponentName
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture

class MainActivity : ComponentActivity() {

    private var controllerFuture: ListenableFuture<MediaController>? = null
    private val vm: TtsViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Auth.init(this)
        setContent { MaterialTheme { App(vm) } }
    }

    override fun onStart() {
        super.onStart()
        val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        val future = MediaController.Builder(this, token).buildAsync()
        controllerFuture = future
        future.addListener({
            vm.attachPlayer(future.get() as Player)
        }, ContextCompat.getMainExecutor(this))
    }

    override fun onStop() {
        vm.detachPlayer()
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controllerFuture = null
        super.onStop()
    }
}

@Composable
fun App(vm: TtsViewModel) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    if (ui.authStage == AuthStage.LOGGED_IN) Screen(vm) else LoginScreen(vm)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LoginScreen(vm: TtsViewModel) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val signingUp = ui.authMode == AuthMode.SIGN_UP
    Surface(color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .padding(24.dp),
            verticalArrangement = Arrangement.Center
        ) {
            Text("Aloud", fontSize = 34.sp, fontWeight = FontWeight.Black)
            Text(
                if (signingUp) "Create an account." else "Sign in to your account.",
                fontSize = 14.sp,
                color = MaterialTheme.colorScheme.outline,
                modifier = Modifier.padding(top = 4.dp, bottom = 20.dp)
            )

            // Sign in / Sign up toggle
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 16.dp)) {
                FilterChip(
                    selected = !signingUp,
                    onClick = { vm.setAuthMode(AuthMode.SIGN_IN) },
                    label = { Text("Sign in") }
                )
                FilterChip(
                    selected = signingUp,
                    onClick = { vm.setAuthMode(AuthMode.SIGN_UP) },
                    label = { Text("Sign up") }
                )
            }

            OutlinedTextField(
                value = ui.authEmail,
                onValueChange = vm::setAuthEmail,
                label = { Text("Email") },
                singleLine = true,
                enabled = ui.authStage != AuthStage.CODE_SENT,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = ui.authPassword,
                onValueChange = vm::setAuthPassword,
                label = { Text(if (signingUp) "Password (min 6 chars)" else "Password") },
                singleLine = true,
                enabled = ui.authStage != AuthStage.CODE_SENT,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier.fillMaxWidth()
            )

            if (ui.authStage == AuthStage.CODE_SENT) {
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = ui.authCode,
                    onValueChange = vm::setAuthCode,
                    label = { Text("6-digit code") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth()
                )
            }

            Spacer(Modifier.height(18.dp))
            if (ui.authStage == AuthStage.CODE_SENT) {
                Button(onClick = vm::verifyEmail, enabled = !ui.authBusy, modifier = Modifier.fillMaxWidth()) {
                    Text("Verify & continue")
                }
                TextButton(onClick = vm::backToForm, modifier = Modifier.fillMaxWidth()) {
                    Text("Back")
                }
            } else {
                Button(onClick = vm::submitAuth, enabled = !ui.authBusy, modifier = Modifier.fillMaxWidth()) {
                    Text(if (signingUp) "Create account" else "Sign in")
                }
            }

            if (ui.authBusy) {
                Spacer(Modifier.height(12.dp))
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            ui.authNotice?.let {
                Spacer(Modifier.height(12.dp))
                Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
            }
            ui.authError?.let {
                Spacer(Modifier.height(12.dp))
                Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Screen(vm: TtsViewModel) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val ctx = LocalContext.current

    // ask for notification permission (Android 13+) so the media notification shows
    val notifLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {}
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33) {
            notifLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        }
        vm.loadVoices()
    }

    // file picker -> read bytes -> hand to VM
    val filePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        val resolver = ctx.contentResolver
        val mime = resolver.getType(uri) ?: "application/octet-stream"
        var name = "document"
        resolver.query(uri, null, null, null, null)?.use { c ->
            val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && c.moveToFirst()) name = c.getString(idx)
        }
        val bytes = resolver.openInputStream(uri)?.use { it.readBytes() } ?: ByteArray(0)
        vm.setPickedFile(PickedFile(name, mime, bytes))
    }

    Surface(color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .padding(horizontal = 18.dp)
        ) {
            // ---- header ----
            Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.padding(top = 14.dp)) {
                Text("Aloud", fontSize = 30.sp, fontWeight = FontWeight.Black)
                Spacer(Modifier.width(8.dp))
                Text(
                    "read anything",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.outline,
                    modifier = Modifier.padding(bottom = 6.dp)
                )
                Spacer(Modifier.weight(1f))
                TextButton(onClick = vm::logout) { Text("Sign out") }
            }
            Text(
                "Paste text or pick a document, then press Read. Images are ignored.",
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.outline,
                modifier = Modifier.padding(bottom = 12.dp)
            )

            // ---- inputs (scrollable) ----
            Column(
                Modifier
                    .verticalScroll(rememberScrollState())
                    .weight(1f)
            ) {
                // source toggle
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = ui.mode == SourceMode.PASTE,
                        onClick = { vm.setMode(SourceMode.PASTE) },
                        label = { Text("Paste text") }
                    )
                    FilterChip(
                        selected = ui.mode == SourceMode.FILE,
                        onClick = { vm.setMode(SourceMode.FILE) },
                        label = { Text("Document") }
                    )
                }

                Spacer(Modifier.height(10.dp))

                if (ui.mode == SourceMode.PASTE) {
                    OutlinedTextField(
                        value = ui.text,
                        onValueChange = vm::setText,
                        label = { Text("Text to read") },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 140.dp)
                    )
                } else {
                    OutlinedButton(
                        onClick = {
                            filePicker.launch(
                                arrayOf(
                                    "application/pdf",
                                    "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                                    "text/plain"
                                )
                            )
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.UploadFile, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(ui.pickedFileName ?: "Choose PDF / DOCX / TXT")
                    }
                }

                Spacer(Modifier.height(12.dp))

                // voice dropdown
                var expanded by remember { mutableStateOf(false) }
                ExposedDropdownMenuBox(
                    expanded = expanded,
                    onExpandedChange = { expanded = !expanded }
                ) {
                    OutlinedTextField(
                        value = ui.selectedVoice.ifBlank { "—" },
                        onValueChange = {},
                        readOnly = true,
                        label = { Text("Voice") },
                        trailingIcon = {
                            Row {
                                IconButton(onClick = vm::loadVoices) {
                                    Icon(Icons.Default.Refresh, contentDescription = "Reload voices")
                                }
                                ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded)
                            }
                        },
                        modifier = Modifier
                            .menuAnchor()
                            .fillMaxWidth()
                    )
                    ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                        ui.voices.forEach { v ->
                            DropdownMenuItem(
                                text = { Text(v) },
                                onClick = { vm.setVoice(v); expanded = false }
                            )
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))
                LabeledSlider("Speed", "${"%.2f".format(ui.speed)}×", ui.speed, 0.6f, 1.8f, vm::setSpeed)
                LabeledSlider("Volume", "${(ui.volume * 100).toInt()}%", ui.volume, 0f, 1f, vm::setVolume)
            }

            // ---- pinned controls (always on screen) ----
            if (ui.isBusy) {
                LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
            }
            if (ui.status.isNotBlank()) {
                Text(ui.status, fontSize = 12.sp, color = MaterialTheme.colorScheme.outline,
                    modifier = Modifier.padding(top = 8.dp))
            }
            ui.error?.let {
                Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(top = 8.dp))
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.padding(top = 12.dp, bottom = 16.dp)
            ) {
                Button(onClick = vm::play, enabled = !ui.isBusy, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null)
                    Spacer(Modifier.width(6.dp)); Text("Read")
                }
                OutlinedButton(
                    onClick = vm::togglePause,
                    enabled = ui.segments.isNotEmpty(),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        if (ui.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = null
                    )
                    Spacer(Modifier.width(6.dp)); Text(if (ui.isPlaying) "Pause" else "Resume")
                }
                OutlinedButton(onClick = vm::stop, enabled = ui.segments.isNotEmpty()) {
                    Icon(Icons.Default.Stop, contentDescription = "Stop")
                }
            }
        }
    }
}

@Composable
private fun LabeledSlider(
    label: String,
    value: String,
    current: Float,
    min: Float,
    max: Float,
    onChange: (Float) -> Unit
) {
    Column {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
            Text(value, fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
        }
        Slider(value = current, onValueChange = onChange, valueRange = min..max)
    }
}
