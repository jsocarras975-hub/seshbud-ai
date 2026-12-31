package com.seshbud.ai.wear

/**
 * Receives phone acks (dose queue clears only on queued/duplicate)
 * and sesh-status DataItem changes (cached + complication refresh),
 * including while the watch app is closed.
 */

import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class WearSyncListenerService : WearableListenerService() {

    override fun onMessageReceived(event: MessageEvent) {
        if (event.path != WearProtocol.PATH_DOSE_ACK) return
        val raw = try {
            String(event.data, Charsets.UTF_8)
        } catch (_: Exception) { "" }
        val ack = WearProtocol.decodeAck(raw) ?: return
        WearStore.applyAck(this, ack.first, ack.second)
        // If more doses are queued behind this one, keep flushing.
        if (WearStore.queue(this).isNotEmpty()) {
            CoroutineScope(Dispatchers.IO).launch {
                WearSync.flushQueue(this@WearSyncListenerService)
            }
        }
    }

    override fun onDataChanged(events: DataEventBuffer) {
        for (event in events) {
            if (event.type != DataEvent.TYPE_CHANGED) continue
            val item = event.dataItem
            if (item.uri.path != WearProtocol.PATH_SESH_STATUS) continue
            val map = DataMapItem.fromDataItem(item).dataMap
            WearStore.saveStatus(this, WearStore.statusFromDataMap(map))
        }
    }

    override fun onPeerConnected(peer: com.google.android.gms.wearable.Node) {
        // Phone came back: flush anything queued while it was gone.
        CoroutineScope(Dispatchers.IO).launch {
            WearSync.flushQueue(this@WearSyncListenerService)
            WearSync.refreshStatus(this@WearSyncListenerService)
        }
    }
}
