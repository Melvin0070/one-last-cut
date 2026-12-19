package com.onelastcut.speech

sealed interface MarkingTextResult {
    data class Rendered(val english: String, val hindi: String) : MarkingTextResult
    data class UnsupportedKey(val key: String) : MarkingTextResult
    data class IncorrectArguments(val key: String, val argument: String) : MarkingTextResult
    data class PendingGuidance(val key: String) : MarkingTextResult
}
