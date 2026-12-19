package com.asterfall.accountbook.domain.result

sealed interface AppResult<out T> {
    data class Success<T>(val data: T) : AppResult<T>

    data class Failure(val error: AppError) : AppResult<Nothing>
}

enum class AppError {
    INVALID_AMOUNT,
    NAME_TOO_LONG,
    EMPTY_NAME,
    INVALID_NAME_CHARACTER,
    INVALID_CATEGORY,
    TRANSACTION_NOT_FOUND,
    TRANSACTION_CONFLICT,
    CATEGORY_DUPLICATE,
    LAST_ENABLED_CATEGORY,
    INVALID_ICON,
    INVALID_DATE,
    WRITE_FAILED,
    NO_SPACE,
    REVISION_LIMIT,
    STALE_SESSION,
    LEDGER_CHANGED,
    INVALID_BACKUP,
    BACKUP_LIMIT,
    RECOVERY_MISSING,
    RECOVERY_FAILED,
    DIRECTORY_UNAVAILABLE,
    BACKUP_IO,
    LEDGER_UNAVAILABLE,
    LEDGER_INCOMPLETE,
    LEDGER_MISMATCH,
    LEDGER_CORRUPT,
    UNSUPPORTED_VERSION,
    MIGRATION_FAILED
}
