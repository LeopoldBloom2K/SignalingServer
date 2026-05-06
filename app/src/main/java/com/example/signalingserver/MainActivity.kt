package com.example.signalingserver

import android.Manifest
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.signalingserver.ui.theme.SignalingServerTheme
import org.webrtc.IceCandidate
import org.webrtc.PeerConnection
import org.webrtc.SessionDescription

// ── 에뮬레이터:   ws://10.0.2.2:8080
// ── 실제 기기:    ws://[PC의 로컬 IP]:8080  (같은 Wi-Fi 필수)
private const val SERVER_URL = "ws://10.0.2.2:8080"

enum class CallState { IDLE, CONNECTING, CONNECTED, IN_CALL }

class MainActivity : ComponentActivity() {

    private lateinit var signalingClient: SignalingClient
    private lateinit var webRTCManager: WebRTCManager

    private var callState by mutableStateOf(CallState.IDLE)
    private var statusMessage by mutableStateOf("서버에 연결하려면 Connect를 누르세요")

    // Fix #3: runtime permission launcher
    private val micPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) setupAndConnect()
        else statusMessage = "마이크 권한이 필요합니다"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            SignalingServerTheme {
                CallScreen(
                    state = callState,
                    status = statusMessage,
                    onConnectClick = { requestMicThenConnect() },
                    onStartCallClick = { startCall() },
                    onHangUpClick = { endCall() }
                )
            }
        }
    }

    private fun requestMicThenConnect() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            == PackageManager.PERMISSION_GRANTED
        ) {
            setupAndConnect()
        } else {
            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun setupAndConnect() {
        callState = CallState.CONNECTING
        statusMessage = "서버에 연결 중..."

        signalingClient = SignalingClient(
            serverUrl = SERVER_URL,
            onOfferReceived = { sdp ->
                Log.d(TAG, "Offer 수신 — Answer 생성 중")
                runOnUiThread { statusMessage = "Offer 수신, 응답 중..." }
                webRTCManager.setRemoteDescription(sdp, SessionDescription.Type.OFFER)
                webRTCManager.createAnswer()
            },
            onAnswerReceived = { sdp ->
                Log.d(TAG, "Answer 수신")
                runOnUiThread { statusMessage = "Answer 수신, 연결 완료 대기 중..." }
                webRTCManager.setRemoteDescription(sdp, SessionDescription.Type.ANSWER)
            },
            onIceCandidateReceived = { sdp, sdpMid, sdpMLineIndex ->
                webRTCManager.addIceCandidate(IceCandidate(sdpMid, sdpMLineIndex, sdp))
            },
            onConnected = {
                runOnUiThread {
                    callState = CallState.CONNECTED
                    statusMessage = "서버 연결됨 — 한 기기에서 Start Call을 누르세요"
                }
            },
            onDisconnected = {
                runOnUiThread {
                    callState = CallState.IDLE
                    statusMessage = "서버 연결 끊김"
                }
            }
        )

        webRTCManager = WebRTCManager(this, signalingClient)
        webRTCManager.init()
        webRTCManager.createLocalAudioTrack()

        val observer = PeerConnectionObserver(
            onIceCandidate = { candidate: IceCandidate ->
                signalingClient.sendIceCandidate(candidate)
            },
            onConnectionStateChange = { state: PeerConnection.PeerConnectionState ->
                runOnUiThread {
                    when (state) {
                        PeerConnection.PeerConnectionState.CONNECTED -> {
                            callState = CallState.IN_CALL
                            statusMessage = "통화 중"
                        }
                        PeerConnection.PeerConnectionState.DISCONNECTED,
                        PeerConnection.PeerConnectionState.FAILED -> {
                            callState = CallState.IDLE
                            statusMessage = "연결 끊김 (${state.name})"
                            restoreAudio()
                        }
                        else -> {}
                    }
                }
            }
        )

        webRTCManager.createPeerConnection(observer)

        // Fix #4: route audio to speaker before call starts
        setupAudio()
        signalingClient.connect()
    }

    private fun startCall() {
        statusMessage = "전화 거는 중..."
        webRTCManager.createOffer()
    }

    private fun endCall() {
        if (::webRTCManager.isInitialized) webRTCManager.close()
        if (::signalingClient.isInitialized) signalingClient.disconnect()
        restoreAudio()
        callState = CallState.IDLE
        statusMessage = "통화 종료"
    }

    // Fix #4: speaker output for P2P audio
    private fun setupAudio() {
        val am = getSystemService(AUDIO_SERVICE) as AudioManager
        am.mode = AudioManager.MODE_IN_COMMUNICATION
        am.isSpeakerphoneOn = true
    }

    private fun restoreAudio() {
        val am = getSystemService(AUDIO_SERVICE) as AudioManager
        am.mode = AudioManager.MODE_NORMAL
        am.isSpeakerphoneOn = false
    }

    override fun onDestroy() {
        super.onDestroy()
        endCall()
    }

    companion object {
        private const val TAG = "MainActivity"
    }
}

@Composable
fun CallScreen(
    state: CallState,
    status: String,
    onConnectClick: () -> Unit,
    onStartCallClick: () -> Unit,
    onHangUpClick: () -> Unit
) {
    Scaffold(modifier = Modifier.fillMaxSize()) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text("WebRTC 음성 통화", style = MaterialTheme.typography.headlineMedium)
            Spacer(Modifier.height(24.dp))
            Text(status, style = MaterialTheme.typography.bodyLarge)
            Spacer(Modifier.height(48.dp))

            when (state) {
                CallState.IDLE -> {
                    Button(onClick = onConnectClick, modifier = Modifier.fillMaxWidth()) {
                        Text("Connect")
                    }
                }
                CallState.CONNECTING -> {
                    CircularProgressIndicator()
                }
                CallState.CONNECTED -> {
                    Button(onClick = onStartCallClick, modifier = Modifier.fillMaxWidth()) {
                        Text("Start Call (발신)")
                    }
                    Spacer(Modifier.height(12.dp))
                    OutlinedButton(onClick = onHangUpClick, modifier = Modifier.fillMaxWidth()) {
                        Text("Disconnect")
                    }
                }
                CallState.IN_CALL -> {
                    Button(
                        onClick = onHangUpClick,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error
                        )
                    ) {
                        Text("Hang Up")
                    }
                }
            }
        }
    }
}