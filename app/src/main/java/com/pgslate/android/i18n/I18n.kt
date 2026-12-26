package com.pgslate.android.i18n

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

enum class AppLang(val code: String) {
    En("en"),
    Es("es"),
    ;

    companion object {
        fun fromCode(code: String?): AppLang =
            if (code.equals("es", ignoreCase = true)) Es else En
    }
}

object I18n {
    var lang by mutableStateOf(AppLang.En)

    fun tr(es: String, en: String): String =
        if (lang == AppLang.Es) es else en
}

fun tr(es: String, en: String): String = I18n.tr(es, en)
