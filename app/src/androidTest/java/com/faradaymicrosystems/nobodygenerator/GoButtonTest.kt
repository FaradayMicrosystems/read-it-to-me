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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Uses the app the way a person does: share some text to it, tap Go, get an MP3. */
@RunWith(AndroidJUnit4::class)
class GoButtonTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    private fun find(node: AccessibilityNodeInfo?, text: String): AccessibilityNodeInfo? {
        node ?: return null
        if (node.text?.toString() == text) return node
        for (i in 0 until node.childCount) find(node.getChild(i), text)?.let { return it }
        return null
    }

    private fun waitFor(text: String): AccessibilityNodeInfo? {
        repeat(60) {
            find(instrumentation.uiAutomation.rootInActiveWindow, text)?.let { return it }
            Thread.sleep(500)
        }
        return null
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
            assertNotNull("the app didn't open", waitFor("Read It To Me"))
            assertNotNull("shared text didn't arrive", waitFor("Hello there. This was shared from another app."))
            withTimeout(150_000) {
                // The button wakes up once the voices have loaded.
                while (Jobs.state.value is JobState.Idle) {
                    var button = waitFor("Go")
                    while (button != null && !button.isClickable) button = button.parent
                    button?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                    Thread.sleep(1000)
                }
                val end = Jobs.state.first { it is JobState.Finished || it is JobState.Failed }
                Log.i("NobodyTest", "Go button: $end")
                assertTrue("$end", end is JobState.Finished && end.file.length() > 5_000)
                (end as JobState.Finished).file.delete()
            }
        }
    }
}
