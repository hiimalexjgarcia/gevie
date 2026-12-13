package app.gvoicewv.account

/**
 * Pure-Kotlin coordinator keeping the in-memory active account synchronized with persisted
 * [AccountRegistry] state across user selections, notification/call switches, account add/remove,
 * and Activity startup/recreation.
 */
internal class ActiveAccountCoordinator(initialAccountId: String) {

    data class SwitchDecision(
        val targetAccountId: String,
        val shouldSwitchEngine: Boolean,
        val generation: Long,
    )

    private var currentId: String = initialAccountId
    private var generation: Long = 0L

    val activeAccountId: String
        get() = currentId

    val currentGeneration: Long
        get() = generation

    /**
     * Records an explicit switch (user tap in the account switcher, notification click, or
     * incoming-call intent). Always advances [currentGeneration] so any in-flight startup restore
     * or superseded persist write knows it has been overtaken.
     */
    fun requestExplicitSwitch(
        accountId: String,
        engineActiveId: String = currentId,
    ): SwitchDecision? {
        val target = accountId.trim()
        if (target.isEmpty()) return null
        val gen = ++generation
        val shouldSwitch = target != currentId || target != engineActiveId
        currentId = target
        return SwitchDecision(
            targetAccountId = target,
            shouldSwitchEngine = shouldSwitch,
            generation = gen,
        )
    }

    /**
     * Decides whether the initial [persistedAccountId] read on startup should be applied.
     * Ignored when [hasExplicitIntentTarget] is true or when an explicit selection has already
     * happened after [startupGeneration].
     */
    fun applyStartupPersisted(
        persistedAccountId: String,
        startupGeneration: Long,
        hasExplicitIntentTarget: Boolean,
        engineActiveId: String = currentId,
    ): Boolean {
        if (hasExplicitIntentTarget || generation != startupGeneration) {
            return false
        }
        val target = persistedAccountId.trim().ifEmpty { Account.DEFAULT_ID }
        val shouldSwitch = target != currentId || target != engineActiveId
        currentId = target
        return shouldSwitch
    }

    /**
     * Reserves a generation token for a registry mutation (`addAccount` / `removeAccount`) before
     * suspending so callers can tell if a newer selection superseded it.
     */
    fun beginRegistryMutation(): Long = ++generation

    /**
     * Applies the active account produced by an account registry mutation (`addAccount` /
     * `removeAccount`) if no newer explicit switch superseded [mutationGeneration].
     */
    fun applyRegistryResult(
        accountId: String,
        mutationGeneration: Long,
        engineActiveId: String = currentId,
    ): Boolean {
        if (generation != mutationGeneration) {
            return false
        }
        val target = accountId.trim().ifEmpty { Account.DEFAULT_ID }
        val shouldSwitch = target != currentId || target != engineActiveId
        currentId = target
        return shouldSwitch
    }

    /** Returns true if [mutationGeneration] is still the latest active-account operation. */
    fun isLatest(mutationGeneration: Long): Boolean = generation == mutationGeneration
}
