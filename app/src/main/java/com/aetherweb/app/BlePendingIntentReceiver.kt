package com.aetherweb.app

import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanResult
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.ParcelUuid
import android.util.Log
import com.aetherweb.app.acap.AcapCodec
import com.aetherweb.app.acap.AcapDecodeResult
import com.aetherweb.app.acap.AcapEngine
import com.aetherweb.app.acap.RadioTier
import java.util.UUID

/**
 * Zero-CPU Hardware-Offloaded BLE Wakeup Receiver.
 *
 * When the screen is off / phone is pocketed in Doze mode, Android pushes the static
 * ScanFilter down into the Bluetooth controller silicon. The main CPU sleeps at microamps
 * instead of draining 15%–40%/day via continuous ScanCallback loops, and wakes this
 * receiver ONLY when a matching AirChat / ACAP v1 advertisement hits the air.
 */
class BlePendingIntentReceiver : BroadcastReceiver() {

    companion object {
        const val ACTION_BLE_WAKE_MATCH = "com.aetherweb.app.ACTION_BLE_WAKE_MATCH"
        val ACAP_ADV_UUID: UUID = UUID.fromString("0000FEAF-0000-1000-8000-00805F9B34FB")
        val ACAP_ADV_PARCEL_UUID = ParcelUuid(ACAP_ADV_UUID)
        val MESH_SERVICE_UUID: UUID = UUID.fromString("0000FEAA-0000-1000-8000-00805F9B34FB")
        private const val TAG = "BlePendingIntentRx"
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_BLE_WAKE_MATCH) return
        val errorCode = intent.getIntExtra(BluetoothLeScanner.EXTRA_ERROR_CODE, -1)
        if (errorCode != -1) {
            Log.w(TAG, "Hardware-offload scan errorCode=$errorCode")
            return
        }

        @Suppress("DEPRECATION")
        val results: ArrayList<ScanResult>? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableArrayListExtra(BluetoothLeScanner.EXTRA_LIST_SCAN_RESULT, ScanResult::class.java)
        } else {
            intent.getParcelableArrayListExtra(BluetoothLeScanner.EXTRA_LIST_SCAN_RESULT)
        }
        if (results.isNullOrEmpty()) return

        AcapEngine.init(context.applicationContext)
        var wokeForTraffic = false

        for (result in results) {
            val rssi = result.rssi
            val deviceAddr = result.device?.address ?: continue
            val record = result.scanRecord ?: continue

            // Check connectionless ACAP v1 Extended Advertising frame first
            val acapBytes = record.getServiceData(ACAP_ADV_PARCEL_UUID)
            if (acapBytes != null && acapBytes.isNotEmpty()) {
                val tier = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && result.primaryPhy == android.bluetooth.BluetoothDevice.PHY_LE_CODED) {
                    RadioTier.BLE_CODED_PHY
                } else {
                    RadioTier.BLE_LEGACY
                }
                AcapEngine.recordNeighborSeen(
                    nodeId = deviceAddr,
                    radioTier = tier,
                    rssiDbm = rssi,
                    delivered = true
                )
                if (AcapCodec.decode(acapBytes, autoDecompress = false) is AcapDecodeResult.Ok) {
                    MeshNetworkManager.bleMeshManager?.onConnectionlessAcapFrameReceived(deviceAddr, acapBytes, tier, rssi)
                    wokeForTraffic = true
                }
                continue
            }

            // Otherwise record compact legacy AirChat beacon presence & wake burst window if needed
            val legacyBytes = record.getServiceData(ParcelUuid(MESH_SERVICE_UUID))
            if (legacyBytes != null && legacyBytes.size >= 6 && legacyBytes[0] == 0xBC.toByte()) {
                AcapEngine.recordNeighborSeen(
                    nodeId = deviceAddr,
                    radioTier = RadioTier.BLE_LEGACY,
                    rssiDbm = rssi,
                    delivered = true
                )
                wokeForTraffic = true
            }
        }

        if (wokeForTraffic) {
            AcapEngine.recordWakeEvent()
            MeshNetworkManager.bleMeshManager?.triggerBurstWindow()
        }
    }
}
