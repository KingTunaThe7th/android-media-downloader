package dev.mediagrab.data.convert

import java.io.File

sealed interface ConvertResult {
    data class Success(
        val file: File,
        val mimeType: String,
        val description: String? = null,
    ) : ConvertResult

    data class Failure(val message: String) : ConvertResult
}
