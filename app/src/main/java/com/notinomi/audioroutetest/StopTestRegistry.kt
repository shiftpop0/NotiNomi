package com.notinomi.audioroutetest

object StopTestRegistry {
    @Volatile
    private var callback: ((String) -> Unit)? = null

    fun register(callback: (String) -> Unit) {
        this.callback = callback
    }

    fun clear(callback: (String) -> Unit) {
        if (this.callback === callback) this.callback = null
    }

    fun request(reason: String) {
        callback?.invoke(reason)
    }
}

