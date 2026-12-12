package io.earlisreal.ejournal.domain.alpaca

object AlpacaSettings {
    const val LAST_SYNCED_AT = "alpaca.lastSyncedAt"
    const val LAST_SYNCED_SOURCE = "alpaca.lastSyncedSource"
    const val FEE_ALLOCATION_VERSION = "alpaca.feeAllocationVersion"
    // Replay historical fills and fees once to recover previously skipped short sales.
    const val FEE_ALLOCATION_VERSION_VALUE = "2"
    const val AUTO_SYNC_ON_STARTUP = "alpaca.autoSyncOnStartup"
    const val AUTO_SYNC_DEFAULT = false

    fun source(environment: AlpacaEnvironment, accountId: String): String =
        "${environment.name.lowercase()}:$accountId"
}
