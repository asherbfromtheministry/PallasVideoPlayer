package com.vizvag.shieldvideo.playback.iptv

/** Main-thread owner: disable every other audio renderer before enabling the focused pane. */
internal class MultiviewAudioRouter {
    private data class Output(val owner: Any, val setEnabled: (Boolean) -> Unit)
    private val outputs = linkedMapOf<Int, Output>()
    private var focusedSlot: Int? = null

    fun attach(slot: Int, owner: Any, setEnabled: (Boolean) -> Unit) {
        outputs.remove(slot)?.setEnabled?.invoke(false)
        outputs[slot] = Output(owner, setEnabled)
        setEnabled(false)
        if (focusedSlot == slot) setEnabled(true)
    }
    fun detach(slot: Int, owner: Any) {
        val output = outputs[slot] ?: return
        if (output.owner !== owner) return
        output.setEnabled(false)
        outputs.remove(slot)
        if (focusedSlot == slot) focusedSlot = null
    }
    fun focus(slot: Int?) {
        if (focusedSlot == slot) return
        focusedSlot = slot
        outputs.values.forEach { it.setEnabled(false) }
        slot?.let { outputs[it]?.setEnabled?.invoke(true) }
    }
    fun blur(slot: Int) {
        // An old pane's delayed focus-loss event must never silence the new owner.
        if (focusedSlot == slot) focus(null)
    }
}
