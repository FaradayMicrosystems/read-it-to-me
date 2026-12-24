package com.faradaymicrosystems.nobodygenerator

import android.Manifest
import android.content.Intent
import android.os.Build
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.faradaymicrosystems.nobodygenerator.service.JobState
import com.faradaymicrosystems.nobodygenerator.service.Jobs
import com.faradaymicrosystems.nobodygenerator.tts.KokoroModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith

/** Uses the app the way a person does: share some text to it, tap Go, get an MP3. */
@RunWith(AndroidJUnit4::class)
class GoButtonTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    private fun find(node: AccessibilityNodeInfo?, test: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        node ?: return null
        if (test(node)) return node
        for (i in 0 until node.childCount) find(node.getChild(i), test)?.let { return it }
        return null
    }

    private fun onScreen(test: (AccessibilityNodeInfo) -> Boolean) = find(instrumentation.uiAutomation.rootInActiveWindow, test)

    /** Keeps trying for [seconds], then fails and logs what was on the screen. */
    private suspend fun waitFor(what: String, seconds: Int = 40, test: () -> Boolean) {
        repeat(seconds * 2) {
            if (test()) return
            delay(500)
        }
        onScreen {
            Log.i("NobodyTest", "On screen: ${it.className} \"${it.text}\" click=${it.isClickable} scroll=${it.isScrollable} on=${it.isEnabled}")
            false
        }
        fail("Gave up waiting: $what (job: ${Jobs.state.value})")
    }

    @Test
    fun sharedTextBecomesAnMp3(): Unit = runBlocking {
        if (Build.VERSION.SDK_INT >= 33) {
            instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.POST_NOTIFICATIONS)
        }
        KokoroModel.install(context) // so there's a voice whatever the phone has
        Jobs.dismiss()
        val share = Intent(context, MainActivity::class.java)
            .setAction(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, "Hello there. This was shared from another app.")
        ActivityScenario.launch<MainActivity>(share).use {
            waitFor("the app to open") { onScreen { it.text?.toString() == "Read It To Me" } != null }
            waitFor("the shared text to arrive") { onScreen { it.text?.contains("shared from another app") == true } != null }
            waitFor("the Go button to work") {
                var button = onScreen { it.text?.toString() == "Go" }
                while (button != null && !button.isClickable) button = button.parent
                if (button != null) {
                    // It wakes up once the voices have loaded.
                    if (button.isEnabled) button.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                } else {
                    // Small screen: it's further down.
                    onScreen { it.isScrollable }?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
                }
                Jobs.state.value !is JobState.Idle
            }
            withTimeout(150_000) {
                val end = Jobs.state.first { it is JobState.Finished || it is JobState.Failed }
                Log.i("NobodyTest", "Go button: $end")
                assertTrue("$end", end is JobState.Finished && end.file.length() > 5_000)
                (end as JobState.Finished).file.delete()
            }
        }
    }
}
