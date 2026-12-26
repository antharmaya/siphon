package com.antharmaya.siphon

import com.antharmaya.siphon.model.say
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import com.antharmaya.siphon.ui.app.BrightFrame
import com.antharmaya.siphon.data.SiphonRepository
import com.antharmaya.siphon.engine.WhyClosed
import com.antharmaya.siphon.engine.guarded
import okhttp3.OkHttpClient

class SiphonApp : Application(), SingletonImageLoader.Factory {
    lateinit var repository: SiphonRepository
        private set

    override fun onCreate() {
        super.onCreate()
        com.antharmaya.siphon.model.Words.use(this)
        val why = WhyClosed(this)
        if (!isTheApp()) return why.listen(aside = true) // the torrent process: none of the app is needed there
        // The test app's pages can be looked into from the computer (chrome://inspect); never the app people get.
        // Only here: a browser started in the torrent process as well would make it fall over at once.
        if (BuildConfig.DEBUG) android.webkit.WebView.setWebContentsDebuggingEnabled(true)
        why.listen()
        com.antharmaya.siphon.engine.NoSenderKey.guard()
        createChannels()
        repository = SiphonRepository(this, why)
    }

    /** Named here rather than found by reflection, so a shrunken release build keeps them. */
    override fun newImageLoader(context: coil3.PlatformContext): ImageLoader = ImageLoader.Builder(context).components {
        add(OkHttpNetworkFetcherFactory(callFactory = { OkHttpClient().guarded() }))
        add(BrightFrame())
        add(com.antharmaya.siphon.data.CoverInside.Factory())
        if (Build.VERSION.SDK_INT >= 29) add(com.antharmaya.siphon.data.PhoneThumbs.Factory())
    }.build()

    /** The names of its notifications follow the phone's language too. */
    override fun onConfigurationChanged(now: android.content.res.Configuration) {
        super.onConfigurationChanged(now)
        if (isTheApp()) createChannels()
    }

    /** False in the process torrents have to themselves. */
    private fun isTheApp(): Boolean {
        val name = if (Build.VERSION.SDK_INT >= 28) getProcessName() else runCatching { java.io.File("/proc/self/cmdline").readText().trim('\u0000', ' ') }.getOrDefault(packageName)
        return !name.endsWith(":torrents")
    }

    private fun createChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_PROGRESS,
                    say(R.string.note_active),
                    NotificationManager.IMPORTANCE_LOW,
                ),
            )
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_COMPLETE,
                    say(R.string.note_done),
                    NotificationManager.IMPORTANCE_DEFAULT,
                ),
            )
        }
    }

    companion object {
        const val CHANNEL_PROGRESS = "siphon_downloads"
        const val CHANNEL_COMPLETE = "siphon_complete"
    }
}
