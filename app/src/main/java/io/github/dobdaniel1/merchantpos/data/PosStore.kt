package io.github.dobdaniel1.merchantpos.data

interface PosStore {
    var terminal: TerminalConfig?
    var lastStan: Int
    val pendingReversals: List<PendingReversal>
    fun addPending(reversal: PendingReversal)
    fun removePending(reversal: PendingReversal)
}

class MemoryPosStore : PosStore {
    override var terminal: TerminalConfig? = null
    override var lastStan = 0
    override val pendingReversals = mutableListOf<PendingReversal>()
    override fun addPending(reversal: PendingReversal) {
        pendingReversals += reversal
    }
    override fun removePending(reversal: PendingReversal) {
        pendingReversals -= reversal
    }
}
