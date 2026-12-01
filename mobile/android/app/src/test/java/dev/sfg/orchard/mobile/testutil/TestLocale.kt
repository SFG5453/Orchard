package dev.sfg.orchard.mobile.testutil

import java.util.Locale

internal fun <T> withTestLocale(locale: Locale, action: () -> T): T = synchronized(Locale::class.java) {
    val previous = Locale.getDefault()
    try {
        Locale.setDefault(locale)
        action()
    } finally {
        Locale.setDefault(previous)
    }
}
