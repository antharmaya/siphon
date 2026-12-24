package com.antharmaya.siphon.engine

import android.webkit.WebSettings
import androidx.webkit.UserAgentMetadata
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature

/**
 * What Siphon's browser says it is. A page can ask twice: in the one line every browser sends, and in the newer, separate
 * answers beside it. Android changes only the first when it is set, and the second goes on saying "a view inside an app",
 * so the two contradict each other on every request. Here they say the same: a Chromium browser on this phone, or, for
 * a desktop page, the same browser on a computer.
 */
object Self {
    /** The phone's own browser, without the marks of a view inside an app. */
    fun phone(line: String): String = line.replace("; wv)", ")").replace(Regex(" Version/[0-9.]+"), "")

    /** The same browser, on a computer. */
    fun computer(line: String): String = phone(line).replace(Regex("""\(Linux; [^)]*\)"""), "(X11; Linux x86_64)").replace(" Mobile ", " ")

    fun say(s: WebSettings, computer: Boolean = false) {
        val own = s.userAgentString
        s.userAgentString = if (computer) computer(own) else phone(own)
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA)) return
        val told = WebSettingsCompat.getUserAgentMetadata(s)
        val b = UserAgentMetadata.Builder(told).setBrandVersionList(brands(told.brandVersionList, s.userAgentString))
        WebSettingsCompat.setUserAgentMetadata(s, if (computer) b.setMobile(false).setPlatform("Linux").setPlatformVersion("").setModel("").build() else b.build())
    }

    /** The engine's own name stays, and the one that says "inside an app" goes. An engine that names nothing gets its name and number from the line. */
    private fun brands(told: List<UserAgentMetadata.BrandVersion>, line: String): List<UserAgentMetadata.BrandVersion> {
        val left = told.filterNot { it.brand.contains("WebView", true) }
        if (left.any { it.brand == "Chromium" }) return left
        val full = Regex("""Chrome/([0-9.]+)""").find(line)?.groupValues?.get(1) ?: return left
        return left + UserAgentMetadata.BrandVersion.Builder().setBrand("Chromium").setMajorVersion(full.substringBefore('.')).setFullVersion(full).build()
    }
}
