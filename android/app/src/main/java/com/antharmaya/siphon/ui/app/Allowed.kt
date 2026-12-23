package com.antharmaya.siphon.ui.app

import com.antharmaya.siphon.model.say
import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.antharmaya.siphon.R
import com.antharmaya.siphon.ui.theme.LocalLook
import com.antharmaya.siphon.ui.theme.Night

/**
 * What the phone may let Siphon do. Each is asked for once, at the moment it is good for something; here they stand
 * together, to be seen and changed. Everything else works without any of them.
 */
enum class Allow(@param:DrawableRes val icon: Int, private val name1: Int, private val good1: Int) {
    SHOW(R.drawable.ph_bell, R.string.allow_show, R.string.allow_show_line),
    RUN(R.drawable.ph_battery_charging, R.string.allow_run, R.string.allow_run_line);

    val title get() = say(name1)
    val good get() = say(good1)

    fun given(c: Context): Boolean = when (this) {
        SHOW -> c.getSystemService(NotificationManager::class.java)?.areNotificationsEnabled() == true
        RUN -> c.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(c.packageName) == true
    }

    /** Android's own page or question for it. */
    @SuppressLint("BatteryLife") // a download someone started is what this is for
    fun ask(c: Context) {
        val me = Uri.parse("package:${c.packageName}")
        val first = when (this) {
            SHOW -> Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, c.packageName)
            RUN -> if (given(c)) Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS) else Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, me)
        }
        runCatching { c.startActivity(first.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { runCatching { c.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, me).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
    }

    companion object {
        /** What has to be asked in Android's own dialog as a download starts; empty when there is nothing left to ask. */
        fun atStart(c: Context, askedForNotices: Boolean): List<String> = buildList {
            if (Build.VERSION.SDK_INT >= 33 && !askedForNotices) add(Manifest.permission.POST_NOTIFICATIONS)
            // Before Android 10 the Downloads folder is only open to apps that ask.
            if (Build.VERSION.SDK_INT <= 28) add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }.filter { ContextCompat.checkSelfPermission(c, it) != PackageManager.PERMISSION_GRANTED }
    }
}

/** Both as they stand. Read again each time the person comes back from Android's settings. */
@Composable
fun Allowed(given: ((Allow) -> Boolean)? = null) {
    val c = LocalContext.current
    val here = LocalWindowInfo.current.isWindowFocused
    Column(Modifier.fillMaxWidth()) {
        Allow.entries.forEach { a ->
            val on = remember(here) { given?.invoke(a) ?: a.given(c) }
            Tap({ a.ask(c) }, Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(vertical = 8.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                    Ic(a.icon, null, 26.dp, if (on) Night.Good else Night.Muted)
                    Column(Modifier.weight(1f)) {
                        Text(a.title, color = Night.Ink, fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold)
                        Say(a.good, size = 14.5.sp)
                    }
                    Text(if (on) say(R.string.on) else say(R.string.allow), color = if (on) Night.Muted else LocalLook.current.accent.color, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}
