package com.example.signalingserver

import android.util.Log
import okhttp3.*
import org.json.JSONObject
import org.webrtc.IceCandidate

class SignalingClient(
    private val serverUrl: String,
    private val onCallRequestReceived: () -> Unit = {},
    private val onCallAccepted: () -> Unit = {},
    private val onCallRejected: () -> Unit = {},
    private val onCallCancelled: () -> Unit = {},
    private val onOfferReceived: (String) -> Unit,
    private val onAnswerReceived: (String) -> Unit,
    private val onIceCandidateReceived: (sdp: String, sdpMid: String, sdpMLineIndex: Int) -> Unit,
    private val onConnected: () -> Unit = {},
    private val onDisconnected: () -> Unit = {}
) {
    private val client = OkHttpClient()
    private var webSocket: WebSocket? = null

    // disconnect()로 의도적으로 닫은 경우 onDisconnected 콜백 억제
    @Volatile private var intentionalDisconnect = false

    fun connect() {
        intentionalDisconnect = false
        val request = Request.Builder().url(serverUrl).build()
        webSocket = client.newWebSocket(request, object : WebSocketListener() {

            override fun onOpen(webSocket: WebSocket, response: Response) {
                Log.d(TAG, "WebSocket connected to $serverUrl")
                onConnected()
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                try {
                    val json = JSONObject(text)
                    when (json.getString("type")) {
                        "call_request" -> onCallRequestReceived()
                        "call_accept"  -> onCallAccepted()
                        "call_reject"  -> onCallRejected()
                        "call_cancel"  -> onCallCancelled()
                        "offer"        -> onOfferReceived(json.getString("sdp"))
                        "answer"       -> onAnswerReceived(json.getString("sdp"))
                        "ice"          -> onIceCandidateReceived(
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
                // 의도적 종료 중 failure가 와도 콜백 억제
                if (!intentionalDisconnect) onDisconnected()
                intentionalDisconnect = false
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                Log.d(TAG, "WebSocket closed: $reason")
                // 의도적 disconnect()로 닫힌 경우 onDisconnected 호출 안 함
                if (!intentionalDisconnect) onDisconnected()
                intentionalDisconnect = false
            }
        })
    }

    fun sendCallRequest() = send(JSONObject().put("type", "call_request"))
    fun sendCallAccept()  = send(JSONObject().put("type", "call_accept"))
    fun sendCallReject()  = send(JSONObject().put("type", "call_reject"))
    fun sendCallCancel()  = send(JSONObject().put("type", "call_cancel"))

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
        intentionalDisconnect = true
        webSocket?.close(1000, "Call ended")
        webSocket = null
    }

    companion object {
        private const val TAG = "SignalingClient"
    }
}
