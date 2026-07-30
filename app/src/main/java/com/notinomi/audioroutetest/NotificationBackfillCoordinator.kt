package com.notinomi.audioroutetest

object NotificationBackfillCoordinator {
    private var owner: Any? = null
    private var provider: (() -> Unit)? = null

    @Synchronized
    fun install(owner: Any, provider: () -> Unit) {
        this.owner = owner
        this.provider = provider
    }

    @Synchronized
    fun uninstall(owner: Any) {
        if (this.owner === owner) {
            this.owner = null
            provider = null
        }
    }

    fun request() {
        val callback = synchronized(this) { provider }
        callback?.invoke()
    }
}

object BackfillSummaryFormatter {
    fun format(appCounts: List<Pair<String, Int>>): String =
        appCounts
            .filter { it.second > 0 }
            .joinToString("，") { (appName, count) ->
                "${appName}有${count}条未看消息"
            }
}
