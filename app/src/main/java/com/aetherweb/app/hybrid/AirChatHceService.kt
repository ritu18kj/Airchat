package com.aetherweb.app.hybrid

import android.nfc.cardemulation.HostApduService
import android.os.Bundle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class HceState(
    val armed: Boolean = false,
    val mode: String = "Idle",
    val lastTapMs: Long = 0L,
    val tapCount: Int = 0
)

/**
 * Emulates an NFC Forum Type 4 Tag carrying either:
 * - `application/vnd.wfa.wsc` Wi-Fi credentials (Android phones natively prompt to join hotspot!)
 * - or a Dual Drop URL NDEF URI record.
 */
class AirChatHceService : HostApduService() {
    companion object {
        val tagMachine = NdefType4TagMachine()
        private val _state = MutableStateFlow(HceState())
        val state: StateFlow<HceState> = _state.asStateFlow()

        fun armWifiTapToJoin(ssid: String, password: String) {
            tagMachine.setNdefMessage(WifiWscPayload.buildWifiNdefMessage(ssid, password))
            _state.value = _state.value.copy(armed = true, mode = "Wi-Fi Tap: $ssid")
        }

        fun armDropLink(url: String) {
            tagMachine.setNdefMessage(WifiWscPayload.buildUriNdefMessage(url))
            _state.value = _state.value.copy(armed = true, mode = "Drop Link Tap")
        }

        fun disarm() {
            tagMachine.reset()
            tagMachine.setNdefMessage(ByteArray(0))
            _state.value = _state.value.copy(armed = false, mode = "Idle")
        }
    }

    override fun processCommandApdu(commandApdu: ByteArray?, extras: Bundle?): ByteArray {
        if (!_state.value.armed) return NdefType4TagMachine.SW_CONDITIONS_NOT_SATISFIED
        val reply = tagMachine.processApdu(commandApdu)
        if (commandApdu != null && commandApdu.size >= 2 && (commandApdu[1].toInt() and 0xFF) == 0xB0) {
            val cur = _state.value
            _state.value = cur.copy(lastTapMs = System.currentTimeMillis(), tapCount = cur.tapCount + 1)
        }
        return reply
    }

    override fun onDeactivated(reason: Int) {
        tagMachine.reset()
    }
}
