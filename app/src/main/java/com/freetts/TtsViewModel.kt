package com.freetts

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class SourceMode { PASTE, FILE }

enum class AuthStage { LOGGED_OUT, CODE_SENT, LOGGED_IN }

enum class AuthMode { SIGN_IN, SIGN_UP }

data class PickedFile(val name: String, val mime: String, val bytes: ByteArray)

data class UiState(
    val baseUrl: String = "https://rohituic-freetts-backend.hf.space",  // hosted backend
    // auth
    val authStage: AuthStage = AuthStage.LOGGED_OUT,
    val authMode: AuthMode = AuthMode.SIGN_IN,
    val authEmail: String = "",
    val authPassword: String = "",
    val authCode: String = "",
    val authBusy: Boolean = false,
    val authError: String? = null,
    val authNotice: String? = null,
    // reader
    val voices: List<String> = emptyList(),
    val selectedVoice: String = "",
    val speed: Float = 1.0f,                          // 0.6 .. 1.8  (higher = faster)
    val volume: Float = 1.0f,
    val mode: SourceMode = SourceMode.PASTE,
    val text: String = "",
    val pickedFileName: String? = null,
    val segments: List<String> = emptyList(),
    val currentIndex: Int = -1,
    val isPlaying: Boolean = false,
    val isBusy: Boolean = false,
    val status: String = "",
    val error: String? = null,
)

class TtsViewModel : ViewModel() {

    private val _ui = MutableStateFlow(UiState())
    val ui: StateFlow<UiState> = _ui.asStateFlow()

    private var player: Player? = null
    private var pendingFile: PickedFile? = null

    init {
        _ui.update {
            it.copy(
                authEmail = Auth.email ?: "",
                authStage = if (Auth.isLoggedIn) AuthStage.LOGGED_IN else AuthStage.LOGGED_OUT,
            )
        }
    }

    private val listener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            _ui.update { it.copy(isPlaying = isPlaying) }
        }
        override fun onPlaybackStateChanged(state: Int) {
            if (state == Player.STATE_ENDED) {
                _ui.update { it.copy(status = "Done.", isPlaying = false) }
            }
        }
    }

    /** Called once the MediaController connects in MainActivity. */
    fun attachPlayer(p: Player) {
        player?.removeListener(listener)
        player = p
        p.addListener(listener)
        _ui.update {
            it.copy(isPlaying = p.isPlaying)
        }
    }

    fun detachPlayer() {
        player?.removeListener(listener)
        player = null
    }

    // ---- field updates ----
    fun setBaseUrl(v: String) {
        _ui.update { it.copy(baseUrl = v) }
        Auth.saveBaseUrl(v)
    }
    fun setText(v: String) = _ui.update { it.copy(text = v) }

    // ---- auth ----
    fun setAuthEmail(v: String) = _ui.update { it.copy(authEmail = v.trim()) }
    fun setAuthPassword(v: String) = _ui.update { it.copy(authPassword = v) }
    fun setAuthCode(v: String) = _ui.update { it.copy(authCode = v.trim()) }
    fun setAuthMode(m: AuthMode) = _ui.update { it.copy(authMode = m, authError = null, authNotice = null) }
    fun backToForm() = _ui.update { it.copy(authStage = AuthStage.LOGGED_OUT, authCode = "", authError = null, authNotice = null) }

    private fun onLoggedIn(token: String, email: String) {
        Auth.saveLogin(token, email)
        _ui.update {
            it.copy(authBusy = false, authStage = AuthStage.LOGGED_IN, authPassword = "", authCode = "", authNotice = null)
        }
        loadVoices()
    }

    fun submitAuth() {
        val s = _ui.value
        if (s.authEmail.isBlank() || s.authPassword.isBlank()) {
            _ui.update { it.copy(authError = "Enter email and password.") }; return
        }
        viewModelScope.launch {
            _ui.update { it.copy(authBusy = true, authError = null, authNotice = null) }
            try {
                Auth.saveBaseUrl(s.baseUrl)
                val resp = withContext(Dispatchers.IO) {
                    if (s.authMode == AuthMode.SIGN_UP) Api(s.baseUrl).signup(s.authEmail, s.authPassword)
                    else Api(s.baseUrl).signin(s.authEmail, s.authPassword)
                }
                when {
                    resp.needs_verification -> _ui.update {
                        it.copy(
                            authBusy = false,
                            authStage = AuthStage.CODE_SENT,
                            authCode = resp.code ?: "",
                            authNotice = if (resp.dev_mode) "Dev mode: code printed on the server console."
                            else "We emailed a verification code to ${s.authEmail}.",
                        )
                    }
                    !resp.token.isNullOrBlank() -> onLoggedIn(resp.token, resp.email.ifBlank { s.authEmail })
                    else -> _ui.update { it.copy(authBusy = false, authError = "Unexpected server response.") }
                }
            } catch (e: Exception) {
                _ui.update { it.copy(authBusy = false, authError = e.message ?: "Authentication failed.") }
            }
        }
    }

    fun verifyEmail() {
        val s = _ui.value
        if (s.authCode.isBlank()) { _ui.update { it.copy(authError = "Enter the code.") }; return }
        viewModelScope.launch {
            _ui.update { it.copy(authBusy = true, authError = null) }
            try {
                val resp = withContext(Dispatchers.IO) { Api(s.baseUrl).verifyEmail(s.authEmail, s.authCode) }
                if (!resp.token.isNullOrBlank()) onLoggedIn(resp.token, resp.email.ifBlank { s.authEmail })
                else _ui.update { it.copy(authBusy = false, authError = "Verification failed.") }
            } catch (e: Exception) {
                _ui.update { it.copy(authBusy = false, authError = e.message ?: "Verification failed.") }
            }
        }
    }

    fun logout() {
        player?.run { stop(); clearMediaItems() }
        Auth.logout()
        _ui.update {
            it.copy(
                authStage = AuthStage.LOGGED_OUT,
                authPassword = "",
                authCode = "",
                segments = emptyList(),
                status = "",
                error = null,
                isPlaying = false,
            )
        }
    }

    private fun handleAuthError(e: Throwable): Boolean {
        if (e is UnauthorizedException) {
            Auth.logout()
            _ui.update {
                it.copy(
                    authStage = AuthStage.LOGGED_OUT,
                    isBusy = false,
                    error = null,
                    authError = "Session expired. Sign in again.",
                )
            }
            return true
        }
        return false
    }
    fun setMode(m: SourceMode) = _ui.update { it.copy(mode = m) }
    fun setVoice(v: String) = _ui.update { it.copy(selectedVoice = v) }
    fun setSpeed(v: Float) = _ui.update { it.copy(speed = v) }
    fun setVolume(v: Float) {
        _ui.update { it.copy(volume = v) }
        player?.volume = v
    }
    fun setPickedFile(f: PickedFile) {
        pendingFile = f
        _ui.update { it.copy(pickedFileName = f.name, mode = SourceMode.FILE) }
    }

    fun loadVoices() {
        viewModelScope.launch {
            try {
                val resp = withContext(Dispatchers.IO) { Api(_ui.value.baseUrl).voices() }
                _ui.update {
                    it.copy(
                        voices = resp.voices,
                        selectedVoice = it.selectedVoice.ifBlank { resp.voices.firstOrNull().orEmpty() },
                        status = if (resp.voices.isEmpty()) (resp.hint ?: "No voices installed.") else "",
                        error = if (resp.voices.isEmpty()) null else null
                    )
                }
            } catch (e: Exception) {
                if (!handleAuthError(e)) {
                    _ui.update { it.copy(error = "Can't reach server: ${e.message}") }
                }
            }
        }
    }

    fun play() {
        val s = _ui.value
        val p = player ?: run {
            _ui.update { it.copy(error = "Player not ready yet.") }; return
        }
        if (s.selectedVoice.isBlank()) {
            _ui.update { it.copy(error = "Pick a voice first.") }; return
        }
        viewModelScope.launch {
            _ui.update { it.copy(isBusy = true, error = null, status = "Preparing…") }
            try {
                val api = Api(s.baseUrl)
                val resp = withContext(Dispatchers.IO) {
                    if (s.mode == SourceMode.FILE) {
                        val f = pendingFile ?: error("Choose a file first.")
                        api.prepareFile(f.name, f.mime, f.bytes)
                    } else {
                        check(s.text.isNotBlank()) { "Paste some text first." }
                        api.prepareText(s.text)
                    }
                }
                val lengthScale = (1.0 / s.speed)   // server: >1 slower, <1 faster
                // Queue of streamed chunks — ExoPlayer plays each in order and
                // prefetches the next, so big documents stream continuously.
                val items = (0 until resp.chunks).map { i ->
                    MediaItem.Builder()
                        .setUri(api.streamUrl(resp.id, i, s.selectedVoice, lengthScale))
                        .setMimeType(MimeTypes.AUDIO_MPEG)
                        .build()
                }
                p.setMediaItems(items)
                p.volume = s.volume
                p.prepare()
                p.play()
                _ui.update {
                    it.copy(
                        segments = resp.segments,
                        currentIndex = -1,
                        isBusy = false,
                        status = "Streaming ${resp.count} segments in ${resp.chunks} chunks…"
                    )
                }
            } catch (e: Exception) {
                if (!handleAuthError(e)) {
                    _ui.update { it.copy(isBusy = false, status = "", error = e.message ?: "Failed.") }
                }
            }
        }
    }

    fun togglePause() {
        val p = player ?: return
        if (p.isPlaying) p.pause() else p.play()
    }

    fun stop() {
        player?.run { stop(); clearMediaItems() }
        _ui.update { it.copy(isPlaying = false, currentIndex = -1, status = "Stopped.") }
    }

    fun jumpTo(index: Int) {
        val p = player ?: return
        if (index in 0 until p.mediaItemCount) {
            p.seekTo(index, 0L)
            if (!p.isPlaying) p.play()
        }
    }
}
