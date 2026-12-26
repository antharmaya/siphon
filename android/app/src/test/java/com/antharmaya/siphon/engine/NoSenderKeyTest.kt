package com.antharmaya.siphon.engine

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NoSenderKeyTest {
    private fun thrown(message: String, from: String) = IllegalArgumentException(message).apply {
        stackTrace = arrayOf(StackTraceElement(from, "getCurrentControllerInfo", "X.java", 1), StackTraceElement("android.os.Handler", "dispatchMessage", "Handler.java", 106))
    }

    @Test
    fun onlyTheMediaLibrarysEmptySenderIsDropped() {
        assertTrue(NoSenderKey.isIt(thrown("packageName should be nonempty", "androidx.media3.session.legacy.MediaSessionManager\$RemoteUserInfo")))
        assertFalse("the same words from anywhere else still close the app", NoSenderKey.isIt(thrown("packageName should be nonempty", "com.antharmaya.siphon.data.Below")))
        assertFalse(NoSenderKey.isIt(thrown("something else", "androidx.media3.session.MediaSessionLegacyStub")))
        assertFalse(NoSenderKey.isIt(IllegalStateException("packageName should be nonempty")))
    }
}
