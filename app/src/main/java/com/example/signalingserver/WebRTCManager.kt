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

    // nullable로 관리해서 dispose 후 null 세팅
    private var localAudioTrack: AudioTrack? = null
    private var audioSource: AudioSource? = null

    private val pendingIceCandidates = mutableListOf<IceCandidate>()
    private var isRemoteDescriptionSet = false

    @Volatile private var isClosed = false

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
        audioSource = source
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
        localAudioTrack?.let { peerConnection?.addTrack(it, listOf("stream_0")) }
    }

    fun createOffer() {
        if (isClosed) return
        peerConnection?.createOffer(sdpObserver("createOffer") { sdp ->
            if (isClosed) return@sdpObserver
            peerConnection?.setLocalDescription(sdpObserver("setLocalDesc(offer)"), sdp)
            signalingClient.sendOffer(sdp.description)
        }, MediaConstraints())
    }

    fun createAnswer() {
        if (isClosed) return
        peerConnection?.createAnswer(sdpObserver("createAnswer") { sdp ->
            if (isClosed) return@sdpObserver
            peerConnection?.setLocalDescription(sdpObserver("setLocalDesc(answer)"), sdp)
            signalingClient.sendAnswer(sdp.description)
        }, MediaConstraints())
    }

    fun setRemoteDescription(sdp: String, type: SessionDescription.Type) {
        if (isClosed) return
        val sessionDescription = SessionDescription(type, sdp)
        peerConnection?.setRemoteDescription(object : SdpObserver {
            override fun onSetSuccess() {
                if (isClosed) return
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
        if (isClosed) return
        if (isRemoteDescriptionSet) {
            peerConnection?.addIceCandidate(candidate)
        } else {
            synchronized(pendingIceCandidates) {
                pendingIceCandidates.add(candidate)
            }
            Log.d(TAG, "ICE candidate queued (remote desc not set yet)")
        }
    }

    fun close() {
        if (isClosed) return
        isClosed = true  // 먼저 세팅 → 이후 네이티브 콜백에서 isClosed 확인 가능
        isRemoteDescriptionSet = false
        synchronized(pendingIceCandidates) { pendingIceCandidates.clear() }

        // 해제 순서: PeerConnection → AudioTrack → AudioSource → Factory
        // peerConnection.close() 후 반드시 dispose() 로 JNI 메모리 해제
        peerConnection?.close()
        peerConnection?.dispose()
        peerConnection = null

        localAudioTrack?.setEnabled(false)
        localAudioTrack?.dispose()
        localAudioTrack = null

        audioSource?.dispose()
        audioSource = null

        // 모든 자식 객체가 dispose된 뒤 팩토리 해제
        if (::peerConnectionFactory.isInitialized) {
            peerConnectionFactory.dispose()
        }
    }

    private fun sdpObserver(tag: String, onSuccess: (SessionDescription) -> Unit = {}): SdpObserver =
        object : SdpObserver {
            override fun onCreateSuccess(sdp: SessionDescription) {
                // close() 이후 해제된 네이티브 SDP 객체 접근 방지
                if (isClosed) {
                    Log.d(TAG, "$tag: skipping SDP callback — already closed")
                    return
                }
                onSuccess(sdp)
            }
            override fun onSetSuccess() {}
            override fun onCreateFailure(error: String) { Log.e(TAG, "$tag createFailure: $error") }
            override fun onSetFailure(error: String) { Log.e(TAG, "$tag setFailure: $error") }
        }

    companion object {
        private const val TAG = "WebRTCManager"
        @Volatile private var factoryInitialized = false
    }
}