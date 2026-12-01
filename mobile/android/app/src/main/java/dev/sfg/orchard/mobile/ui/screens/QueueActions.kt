package dev.sfg.orchard.mobile.ui.screens

import androidx.compose.runtime.staticCompositionLocalOf

internal val LocalQueueShuffle = staticCompositionLocalOf<(() -> Unit)?> { null }
internal val LocalEnqueueCollection = staticCompositionLocalOf<((dev.sfg.orchard.mobile.model.BrowseDetail) -> Unit)?> { null }
