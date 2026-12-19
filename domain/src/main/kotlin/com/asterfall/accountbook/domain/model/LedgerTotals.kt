package com.asterfall.accountbook.domain.model

data class LedgerTotals(val incomeFen: Long = 0, val expenseFen: Long = 0) {
    init {
        require(incomeFen >= 0 && expenseFen >= 0)
    }

    val balanceFen: Long get() = Math.subtractExact(incomeFen, expenseFen)

    fun add(type: TransactionType, amount: Money): LedgerTotals = when (type) {
        TransactionType.INCOME -> copy(incomeFen = Math.addExact(incomeFen, amount.fen))
        TransactionType.EXPENSE -> copy(expenseFen = Math.addExact(expenseFen, amount.fen))
    }
}
