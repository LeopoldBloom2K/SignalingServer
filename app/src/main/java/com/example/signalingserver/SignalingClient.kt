package com.example.signalingserver

import android.util.Log
import okhttp3.*
import org.json.JSONObject
import org.webrtc.IceCandidate

class SignalingClient(
    private val serverUrl: String,
    private val onOfferReceived: (String) -> Unit,
    private val onAnswerReceived: (String) -> Unit,
    private val onIceCandidateReceived: (sdp: String, sdpMid: String, sdpMLineIndex: Int) -> Unit,
    // Fix #6: add connection state callbacks
    private val onConnected: () -> Unit = {},
    private val onDisconnected: () -> Unit = {}
) {
    private val client = OkHttpClient()
    private var webSocket: WebSocket? = null

    fun connect() {
        val request = Request.Builder().url(serverUrl).build()
        webSocket = client.newWebSocket(request, object : WebSocketListener() {

            override fun onOpen(webSocket: WebSocket, response: Response) {
                Log.d(TAG, "WebSocket connected to $serverUrl")
                onConnected()
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                // Fix #6: wrap in try-catch to handle malformed messages
                try {
                    val json = JSONObject(text)
                    when (json.getString("type")) {
                        "offer"  -> onOfferReceived(json.getString("sdp"))
                        "answer" -> onAnswerReceived(json.getString("sdp"))
                        "ice"    -> onIceCandidateReceived(
                            json.getString("candidate"),
                            json.getString("sdpMid"),
                            json.getInt("sdpMLineIndex")
                        )
                        else -> Log.w(TAG, "Unknown message type: $text")
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to parse message: $text", e)
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                Log.e(TAG, "WebSocket failure: ${t.message}")
                onDisconnected()
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                Log.d(TAG, "WebSocket closed: $reason")
                onDisconnected()
            }
        })
    }

    fun sendOffer(sdp: String) = send(
        JSONObject().put("type", "offer").put("sdp", sdp)
    )

    fun sendAnswer(sdp: String) = send(
        JSONObject().put("type", "answer").put("sdp", sdp)
    )

    fun sendIceCandidate(candidate: IceCandidate) = send(
        JSONObject()
            .put("type", "ice")
            .put("candidate", candidate.sdp)
            .put("sdpMid", candidate.sdpMid)
            .put("sdpMLineIndex", candidate.sdpMLineIndex)
    )

    private fun send(json: JSONObject) {
        val sent = webSocket?.send(json.toString()) ?: false
        if (!sent) Log.w(TAG, "Send failed (socket not open?): $json")
    }

    fun disconnect() {
        webSocket?.close(1000, "Call ended")
        webSocket = null
    }

    companion object {
        private const val TAG = "SignalingClient"
    }
}