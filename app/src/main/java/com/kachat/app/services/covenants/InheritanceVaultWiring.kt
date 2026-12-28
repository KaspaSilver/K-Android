package com.kachat.app.services.covenants

import com.kachat.app.services.RawTransaction

/**
 * Timed Vaults doing for Inheritance Vaults what the iPhone's one `WaitingPeriodManager` does for both (iOS 0c5a227d
 * `InheritanceManager.vaultManager`): one action at a time, the coins a vault action spent, the steps that send, the temporary
 * paying address and where backup coins come back to. On the iPhone both kinds share `VaultPlan` / `VaultPayment`; here
 * Inheritance keeps its own [InheritancePlan] / [InheritancePayment], so what goes between them is turned over field by field.
 */
internal class TimedVaultHost(private val vaults: () -> WaitingPeriodManager) : InheritanceVaultHost {
    override val isActing: Boolean get() = vaults().isActing

    override fun isSpentHere(coinName: String): Boolean = vaults().isSpentHere(coinName)

    /** iOS `vaultManager.step(0, transaction, owner:leaves:quiet:).send()`. */
    override suspend fun send(transaction: RawTransaction, owner: String, leaves: Boolean, quiet: Boolean): String =
        vaults().step(0, transaction, owner, leaves, quiet).send()

    override suspend fun pay(sends: List<InheritancePayment>, fund: InheritancePlace, plan: InheritancePlan, payerIndex: Int?, owner: String) {
        val shared = VaultPlan(VaultPlan.Headline.BACK_UP, plan.note, InheritanceVaultPlans.party(plan.to)).apply {
            sompi = plan.sompi
            fee = plan.fee
            through = plan.through
            leavesYou = plan.leavesYou
            fromCanChange = plan.fromCanChange
            from += plan.from.map(InheritanceVaultPlans::party)
        }
        vaults().pay(sends.map { VaultPayment(it.outputs) }, VaultFund(fund.address, fund.key, fund.redeem), shared, payerIndex, owner)
        plan.note = shared.note
        plan.sompi = shared.sompi
        plan.fee = shared.fee
        plan.through = shared.through
        plan.leavesYou = shared.leavesYou
        plan.fromCanChange = shared.fromCanChange
        plan.from = shared.from.map(InheritanceVaultPlans::party)
        for (step in shared.steps) plan.steps.add(InheritancePlan.Step(step.group, step.send))
    }

    override suspend fun homeForReturns(payer: Int?): String? = vaults().homeForReturns(payer)

    override suspend fun isFundingComing(address: String): Boolean = vaults().isFundingComing(address)

    override fun usedTakeOutAddress(address: String) = vaults().usedTakeOutAddress(address)

    override fun isOwnPlace(address: String, script: ByteArray): Boolean = vaults().isOwnPlace(address, script)

    override suspend fun isExpected(isPlace: (String) -> Boolean): Boolean = vaults().isExpected(isPlace)

    override fun isGone(address: String): Boolean = vaults().isGone(address)

    override fun beginAction() = vaults().beginAction()

    override fun endAction() = vaults().endAction()

    override suspend fun urgentRate(): Double = vaults().urgentRate()
}

/** An [InheritancePlan] shown and sent by Timed Vaults' Review (iOS: both are `VaultPlan`s, `VaultActionView`). */
internal object InheritanceVaultPlans {
    /** The iPhone's SF Symbol names Inheritance gives its parties, as Timed Vaults' icons. */
    private fun icon(name: String): VaultPlan.Icon = when (name) {
        "wallet.pass.fill" -> VaultPlan.Icon.WALLET
        "hourglass" -> VaultPlan.Icon.HOURGLASS
        "person.fill" -> VaultPlan.Icon.PERSON
        "person.badge.shield.checkmark.fill" -> VaultPlan.Icon.TRUSTED
        "arrow.uturn.backward" -> VaultPlan.Icon.RESET
        "shield.fill" -> VaultPlan.Icon.SHIELD
        "ellipsis" -> VaultPlan.Icon.MORE
        else -> VaultPlan.Icon.VAULT
    }

    private fun name(icon: VaultPlan.Icon): String = when (icon) {
        VaultPlan.Icon.WALLET -> "wallet.pass.fill"
        VaultPlan.Icon.HOURGLASS -> "hourglass"
        VaultPlan.Icon.PERSON -> "person.fill"
        VaultPlan.Icon.TRUSTED -> "person.badge.shield.checkmark.fill"
        VaultPlan.Icon.RESET -> "arrow.uturn.backward"
        VaultPlan.Icon.SHIELD -> "shield.fill"
        VaultPlan.Icon.MORE -> "ellipsis"
        VaultPlan.Icon.VAULT -> "lock.shield.fill"
    }

    fun party(party: InheritancePlan.Party): VaultPlan.Party = VaultPlan.Party(party.name, party.address, icon(party.icon), party.detail)

    fun party(party: VaultPlan.Party): InheritancePlan.Party = InheritancePlan.Party(party.name, party.address, name(party.icon), party.detail)

    /** The same plan for Timed Vaults' Review: its steps and what runs around them are the very ones [plan] has. */
    fun shown(plan: InheritancePlan): VaultPlan = VaultPlan(VaultPlan.Headline.BACK_UP, plan.note, party(plan.to)).apply {
        title = plan.headline
        from += plan.from.map(::party)
        sompi = plan.sompi
        fee = plan.fee
        groups = plan.groups
        plan.steps.forEach { steps += VaultPlan.Step(it.group, it.send) }
        through = plan.through
        isChained = plan.isChained
        paidBy = plan.paidBy
        leavesYou = plan.leavesYou
        fromCanChange = plan.fromCanChange
        recheck = plan.recheck
        onFirst = plan.onFirst
        afterFirst = plan.afterFirst
        onEnd = plan.onEnd
        madeInheritance = plan.madeInheritance
    }
}
