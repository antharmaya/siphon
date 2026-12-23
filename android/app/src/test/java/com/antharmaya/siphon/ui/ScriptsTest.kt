package com.antharmaya.siphon.ui

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.antharmaya.siphon.ui.app.Big
import com.antharmaya.siphon.ui.app.Say
import com.antharmaya.siphon.ui.app.needsRoom
import com.antharmaya.siphon.ui.theme.*
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Siphon's own text styles in scripts that are taller than Latin or join their letters. Looked at by eye: build/screens/scripts.png. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w390dp-h1300dp-xhdpi")
class ScriptsTest {
    @get:Rule val rule = createComposeRule()
    private val words = listOf(
        "Telugu" to "మీ ఫోన్‌లో స్టోరేజ్ నిండిపోయింది, కొంచెం ఖాళీ చేయండి", "Hindi" to "फ़ोन में जगह नहीं बची, कुछ फ़ाइलें हटाकर फिर कोशिश करें",
        "Tamil" to "டவுன்லோடு ஆகிறது, கொஞ்சம் பொறுங்கள், முடிந்துவிடும்", "Bengali" to "ডাউনলোড হচ্ছে, একটু পরেই শেষ হয়ে যাবে",
        "Arabic" to "جارٍ التنزيل، باقي حوالي ثلاث دقائق", "Urdu" to "ڈاؤن لوڈ ہو رہا ہے، تقریباً تین منٹ باقی ہیں",
        "Thai" to "กำลังดาวน์โหลด เหลืออีกประมาณสามนาทีที่นี่", "Vietnamese" to "Đang tải xuống, còn khoảng ba phút nữa là xong",
    )

    @Test fun onlyScriptsThatNeedItGetMoreRoom() {
        listOf("English", "Tiếng Việt", "Русский", "日本語", "한국어", "“Quoted” … 3×").forEach { assertFalse(it, needsRoom(it)) }
        listOf("తెలుగు", "हिन्दी", "தமிழ்", "ไทย", "العربية", "My film తెలుగు").forEach { assertTrue(it, needsRoom(it)) }
    }

    @Test fun scripts() {
        rule.setContent { SiphonTheme(Look(motion = Motion.STILL)) {
            Column(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Black).padding(16.dp)) { words.forEach { (n, w) ->
                Say(n, size = 12.sp)
                Big(w, 26.sp, Modifier.width(350.dp)); Say(w, modifier = Modifier.padding(bottom = 14.dp))
            } }
        } }
        rule.onNode(isRoot()).captureRoboImage("build/screens/scripts.png")
    }
}
