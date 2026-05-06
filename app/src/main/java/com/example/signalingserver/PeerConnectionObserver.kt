package com.example.signalingserver

import android.util.Log
import org.webrtc.*

class PeerConnectionObserver(
    private val onIceCandidate: (IceCandidate) -> Unit,
    private val onConnectionStateChange: (PeerConnection.PeerConnectionState) -> Unit,
    private val onRemoteAudioTrack: (AudioTrack) -> Unit = {}
) : PeerConnection.Observer {

    override fun onIceCandidate(candidate: IceCandidate) {
        onIceCandidate.invoke(candidate)
    }

    override fun onConnectionChange(newState: PeerConnection.PeerConnectionState) {
        Log.d(TAG, "PeerConnection state: $newState")
        onConnectionStateChange.invoke(newState)
    }

    override fun onTrack(transceiver: RtpTransceiver) {
        val track = transceiver.receiver.track()
        if (track is AudioTrack) {
            track.setEnabled(true)
            onRemoteAudioTrack.invoke(track)
            Log.d(TAG, "Remote audio track received")
        }
    }

    // Fix #8: suppress deprecated overrides required by the interface
    override fun onSignalingChange(state: PeerConnection.SignalingState) {}
    override fun onIceConnectionChange(state: PeerConnection.IceConnectionState) {}
    override fun onIceConnectionReceivingChange(receiving: Boolean) {}
    override fun onIceGatheringChange(state: PeerConnection.IceGatheringState) {}
    override fun onIceCandidatesRemoved(candidates: Array<IceCandidate>) {}
    @Suppress("OVERRIDE_DEPRECATION") override fun onAddStream(stream: MediaStream) {}
    @Suppress("OVERRIDE_DEPRECATION") override fun onRemoveStream(stream: MediaStream) {}
    override fun onDataChannel(channel: DataChannel) {}
    override fun onRenegotiationNeeded() {}

    companion object {
        private const val TAG = "PeerConnectionObserver"
    }
}