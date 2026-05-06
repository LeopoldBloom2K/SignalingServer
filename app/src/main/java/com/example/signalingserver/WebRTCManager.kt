package com.example.signalingserver

import android.content.Context
import android.util.Log
import org.webrtc.*

class WebRTCManager(
    private val context: Context,
    private val signalingClient: SignalingClient
) {
    private lateinit var peerConnectionFactory: PeerConnectionFactory
    private var peerConnection: PeerConnection? = null
    private lateinit var localAudioTrack: AudioTrack

    // Fix #1: Queue ICE candidates until remote description is set
    private val pendingIceCandidates = mutableListOf<IceCandidate>()
    private var isRemoteDescriptionSet = false
    private var isClosed = false

    fun init() {
        if (!factoryInitialized) {
            PeerConnectionFactory.initialize(
                PeerConnectionFactory.InitializationOptions
                    .builder(context)
                    .createInitializationOptions()
            )
            factoryInitialized = true
        }
        isClosed = false
        peerConnectionFactory = PeerConnectionFactory.builder()
            .setOptions(PeerConnectionFactory.Options())
            .createPeerConnectionFactory()
    }

    fun createLocalAudioTrack() {
        val source = peerConnectionFactory.createAudioSource(MediaConstraints())
        localAudioTrack = peerConnectionFactory.createAudioTrack("audio_track_0", source)
    }

    fun createPeerConnection(observer: PeerConnection.Observer) {
        val iceServers = listOf(
            PeerConnection.IceServer.builder("stun:stun.l.google.com:19302")
                .createIceServer()
        )
        val rtcConfig = PeerConnection.RTCConfiguration(iceServers).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
        }
        peerConnection = peerConnectionFactory.createPeerConnection(rtcConfig, observer)
        peerConnection?.addTrack(localAudioTrack, listOf("stream_0"))
    }

    fun createOffer() {
        // Unified Plan에서는 addTrack()으로 sendrecv transceiver가 이미 설정되므로
        // OfferToReceiveAudio 같은 Plan B 레거시 제약을 넣으면 M120+ 에서 예외 발생
        peerConnection?.createOffer(sdpObserver("createOffer") { sdp ->
            peerConnection?.setLocalDescription(sdpObserver("setLocalDesc(offer)"), sdp)
            signalingClient.sendOffer(sdp.description)
        }, MediaConstraints())
    }

    fun createAnswer() {
        peerConnection?.createAnswer(sdpObserver("createAnswer") { sdp ->
            peerConnection?.setLocalDescription(sdpObserver("setLocalDesc(answer)"), sdp)
            signalingClient.sendAnswer(sdp.description)
        }, MediaConstraints())
    }

    // Fix #1 continued: flush queued candidates after remote description is set
    fun setRemoteDescription(sdp: String, type: SessionDescription.Type) {
        val sessionDescription = SessionDescription(type, sdp)
        peerConnection?.setRemoteDescription(object : SdpObserver {
            override fun onSetSuccess() {
                isRemoteDescriptionSet = true
                synchronized(pendingIceCandidates) {
                    Log.d(TAG, "Remote desc set — flushing ${pendingIceCandidates.size} queued ICE candidates")
                    pendingIceCandidates.forEach { peerConnection?.addIceCandidate(it) }
                    pendingIceCandidates.clear()
                }
            }
            override fun onSetFailure(error: String) { Log.e(TAG, "setRemoteDesc failed: $error") }
            override fun onCreateSuccess(sdp: SessionDescription) {}
            override fun onCreateFailure(error: String) {}
        }, sessionDescription)
    }

    fun addIceCandidate(candidate: IceCandidate) {
        if (isRemoteDescriptionSet) {
            peerConnection?.addIceCandidate(candidate)
        } else {
            synchronized(pendingIceCandidates) {
                pendingIceCandidates.add(candidate)
            }
            Log.d(TAG, "ICE candidate queued (remote desc not set yet)")
        }
    }

    // double-close 방지: Hang Up → onDestroy 순서로 두 번 호출돼도 안전
    fun close() {
        if (isClosed) return
        isClosed = true
        isRemoteDescriptionSet = false
        synchronized(pendingIceCandidates) { pendingIceCandidates.clear() }
        peerConnection?.close()
        peerConnection = null
        if (::peerConnectionFactory.isInitialized) {
            peerConnectionFactory.dispose()
        }
    }

    // Helper to reduce SdpObserver boilerplate while keeping error logging
    private fun sdpObserver(tag: String, onSuccess: (SessionDescription) -> Unit = {}): SdpObserver =
        object : SdpObserver {
            override fun onCreateSuccess(sdp: SessionDescription) { onSuccess(sdp) }
            override fun onSetSuccess() {}
            override fun onCreateFailure(error: String) { Log.e(TAG, "$tag createFailure: $error") }
            override fun onSetFailure(error: String) { Log.e(TAG, "$tag setFailure: $error") }
        }

    companion object {
        private const val TAG = "WebRTCManager"
        // PeerConnectionFactory.initialize()는 앱 전체에서 1회만 호출해야 함
        @Volatile private var factoryInitialized = false
    }
}