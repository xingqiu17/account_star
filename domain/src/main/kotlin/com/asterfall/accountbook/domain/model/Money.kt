package com.asterfall.accountbook.domain.model

@JvmInline
value class Money(val fen: Long) {
    init {
        require(fen in 1..MAX_FEN)
    }

    companion object {
        const val MAX_FEN = 9_999_999_999L
    }
}
