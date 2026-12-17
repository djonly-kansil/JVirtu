package com.example.container

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Manifest-registered proxy receiver and per-slot broadcast isolation bus.
 * Ensures dynamic broadcasts dispatched inside a virtual slot never leak across slots.
 */
object SlotBroadcastBus {
    private val listenersBySlot = mutableMapOf<Int, MutableList<(Intent) -> Unit>>()

    @Synchronized
    fun register(slot: Int, listener: (Intent) -> Unit) {
        listenersBySlot.getOrPut(slot) { mutableListOf() }.add(listener)
    }

    @Synchronized
    fun unregister(slot: Int, listener: (Intent) -> Unit) {
        listenersBySlot[slot]?.remove(listener)
    }

    @Synchronized
    fun dispatch(slot: Int, intent: Intent): Int {
        val list = listenersBySlot[slot]?.toList().orEmpty()
        list.forEach { it(intent) }
        return list.size
    }
}

class VirtualBroadcastReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent == null) return
        val targetSlot = intent.getIntExtra(EXTRA_TARGET_SLOT, -1)
        if (targetSlot >= 0) {
            SlotBroadcastBus.dispatch(targetSlot, intent)
        }
    }

    companion object {
        const val EXTRA_TARGET_SLOT = "jvirtu_target_slot"
    }
}
