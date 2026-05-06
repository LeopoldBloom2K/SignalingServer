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

// 에뮬레이터: ws://10.0.2.2:8080  /  실제 기기: ws://[PC IP]:8080 (같은 Wi-Fi 필수)
private const val SERVER_URL = "ws://10.0.2.2:8080"

enum class CallState { IDLE, CONNECTING, CONNECTED, INCOMING_CALL, CALLING, IN_CALL }

class MainActivity : ComponentActivity() {

    private lateinit var signalingClient: SignalingClient
    private lateinit var webRTCManager: WebRTCManager

    private var callState by mutableStateOf(CallState.IDLE)
    private var statusMessage by mutableStateOf("서버에 연결하려면 Connect를 누르세요")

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
                    onAcceptCallClick = { acceptCall() },
                    onRejectCallClick = { rejectCall() },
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
            onCallRequestReceived = {
                // 상대방이 전화를 걸었을 때 수신 UI 표시
                runOnUiThread {
                    callState = CallState.INCOMING_CALL
                    statusMessage = "전화가 오고 있습니다..."
                }
            },
            onCallAccepted = {
                // 상대방이 전화를 수락했을 때 CONNECTING으로 전환 후 WebRTC offer 생성
                runOnUiThread {
                    callState = CallState.CONNECTING
                    statusMessage = "연결 중..."
                }
                webRTCManager.createOffer()
            },
            onCallRejected = {
                runOnUiThread {
                    callState = CallState.CONNECTED
                    statusMessage = "상대방이 전화를 거절했습니다"
                }
            },
            onCallCancelled = {
                // 발신자가 수신 대기 중 취소했을 때
                runOnUiThread {
                    callState = CallState.CONNECTED
                    statusMessage = "서버 연결됨 — 한 기기에서 Start Call을 누르세요"
                }
            },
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
                    // endCall()이 이미 IDLE로 전환한 경우 stale 콜백 무시
                    if (callState == CallState.IDLE) return@runOnUiThread
                    when (state) {
                        PeerConnection.PeerConnectionState.CONNECTED -> {
                            callState = CallState.IN_CALL
                            statusMessage = "통화 중"
                        }
                        PeerConnection.PeerConnectionState.DISCONNECTED,
                        PeerConnection.PeerConnectionState.FAILED -> {
                            callState = CallState.IDLE
                            statusMessage = "상대방이 통화를 종료했습니다"
                            restoreAudio()
                        }
                        else -> {}
                    }
                }
            }
        )

        webRTCManager.createPeerConnection(observer)
        setupAudio()
        signalingClient.connect()
    }

    // Start Call 버튼 → call_request 전송 (WebRTC offer는 상대 수락 후 전송)
    private fun startCall() {
        callState = CallState.CALLING
        statusMessage = "상대방이 응답하기를 기다리는 중..."
        signalingClient.sendCallRequest()
    }

    // 수신자가 "전화 받기" 누를 때 → call_accept 전송 → 발신자가 offer 생성
    private fun acceptCall() {
        callState = CallState.CONNECTING
        statusMessage = "전화 연결 중..."
        signalingClient.sendCallAccept()
    }

    // 수신자가 "거절" 누를 때
    private fun rejectCall() {
        callState = CallState.CONNECTED
        statusMessage = "서버 연결됨 — 한 기기에서 Start Call을 누르세요"
        signalingClient.sendCallReject()
    }

    private fun endCall() {
        // 발신 대기 중 취소하거나 수신 중 앱 종료 시 상대에게 알림
        when (callState) {
            CallState.CALLING -> if (::signalingClient.isInitialized) signalingClient.sendCallCancel()
            CallState.INCOMING_CALL -> if (::signalingClient.isInitialized) signalingClient.sendCallReject()
            else -> {}
        }
        if (::webRTCManager.isInitialized) webRTCManager.close()
        if (::signalingClient.isInitialized) signalingClient.disconnect()
        restoreAudio()
        callState = CallState.IDLE
        statusMessage = "통화 종료"
    }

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
    onAcceptCallClick: () -> Unit,
    onRejectCallClick: () -> Unit,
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
                CallState.INCOMING_CALL -> {
                    Text("전화가 오고 있습니다!", style = MaterialTheme.typography.headlineSmall)
                    Spacer(Modifier.height(24.dp))
                    Button(
                        onClick = onAcceptCallClick,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("전화 받기")
                    }
                    Spacer(Modifier.height(12.dp))
                    OutlinedButton(
                        onClick = onRejectCallClick,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("거절")
                    }
                }
                CallState.CALLING -> {
                    CircularProgressIndicator()
                    Spacer(Modifier.height(24.dp))
                    OutlinedButton(onClick = onHangUpClick, modifier = Modifier.fillMaxWidth()) {
                        Text("취소")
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