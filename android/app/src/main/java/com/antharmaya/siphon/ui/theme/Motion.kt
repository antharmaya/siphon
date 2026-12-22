package com.antharmaya.siphon.ui.theme

import android.content.Context
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo

/**
 * True when nothing should loop or travel: animations are off on the phone, or battery saver is on.
 * Looked at again each time the app comes back into focus.
 */
@Composable
fun rememberCalmMotion(): Boolean {
    val context = LocalContext.current
    val focused = LocalWindowInfo.current.isWindowFocused
    return remember(context, focused) {
        val scale = Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        val power = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        scale == 0f || power?.isPowerSaveMode == true
    }
}
