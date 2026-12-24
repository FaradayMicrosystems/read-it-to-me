@file:JvmName("ReadItToMe")

package com.faradaymicrosystems.nobodygenerator

import android.content.Context
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.awtTransferable
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.faradaymicrosystems.nobodygenerator.data.Recording
import com.faradaymicrosystems.nobodygenerator.service.JobState
import com.faradaymicrosystems.nobodygenerator.tts.VOICE_WORKER
import com.faradaymicrosystems.nobodygenerator.tts.runVoiceWorker
import com.faradaymicrosystems.nobodygenerator.ui.AppScreen
import com.faradaymicrosystems.nobodygenerator.ui.NobodyTheme
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import java.awt.Dimension
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.Transferable
import java.awt.datatransfer.UnsupportedFlavorException
import java.io.File
import java.net.URI
import kotlin.system.exitProcess

fun main(args: Array<String>) {
    when (args.firstOrNull()) {
        VOICE_WORKER -> return runVoiceWorker(args.drop(1))
        "--make-mp3" -> exitProcess(makeMp3(args.drop(1)))
        "--version" -> return println("Read It To Me $VERSION")
        "--help", "-h" -> return println(HELP)
    }
    val context = Context()
    // Relative paths only make sense from here, not from a copy that's already running.
    val items = args.map { if ("://" in it) it else File(it).absolutePath }
    val incoming = Channel<List<String>>(Channel.UNLIMITED)
    if (!SingleInstance.claim(context, items) { incoming.trySend(it) }) return
    if (items.isNotEmpty()) incoming.trySend(items)
    runApp(context, incoming)
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalComposeUiApi::class)
private fun runApp(context: Context, incoming: Channel<List<String>>) = application(exitProcessOnExit = true) {
    val model = remember {
        val scope = MainScope()
        AppModel(context, scope, DesktopPlatform(context, scope))
    }
    val scope = rememberCoroutineScope()
    var tab by remember { mutableIntStateOf(0) }
    var askBeforeQuitting by remember { mutableStateOf(false) }

    fun open(item: String) {
        val file = if (item.startsWith("file:")) runCatching { File(URI(item)) }.getOrNull() else File(item)
        when {
            file != null && file.isFile -> model.setPicked(PickedFile(file.absolutePath, file.name))
            item.startsWith("http://") || item.startsWith("https://") -> model.receiveText(item)
            else -> return model.showMessage("Couldn't open $item")
        }
        tab = 0
    }

    fun quit() {
        model.close()
        exitApplication()
    }

    Window(
        onCloseRequest = { if (model.job.value is JobState.Running) askBeforeQuitting = true else quit() },
        state = rememberWindowState(size = DpSize(520.dp, 860.dp)),
        title = "Read It To Me",
        icon = painterResource("icon.png"),
        onPreviewKeyEvent = { e ->
            // Ctrl+Enter is Go.
            (e.isCtrlPressed && e.key == Key.Enter && e.type == KeyEventType.KeyDown).also { if (it) model.go() }
        },
    ) {
        LaunchedEffect(Unit) {
            window.minimumSize = Dimension(360, 480)
            for (items in incoming) {
                items.firstOrNull()?.let(::open)
                window.toFront()
                window.requestFocus()
            }
        }
        val dropTarget = remember {
            object : DragAndDropTarget {
                override fun onDrop(event: DragAndDropEvent): Boolean {
                    val dropped = event.awtTransferable
                    if (dropped.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) {
                        val files = dropped.getTransferData(DataFlavor.javaFileListFlavor) as List<*>
                        (files.firstOrNull() as? File)?.let { open(it.path) }
                    } else if (dropped.isDataFlavorSupported(DataFlavor.stringFlavor)) {
                        model.receiveText((dropped.getTransferData(DataFlavor.stringFlavor) as String).trim())
                        tab = 0
                    } else {
                        return false
                    }
                    return true
                }
            }
        }
        NobodyTheme {
            Box(Modifier.fillMaxSize().dragAndDropTarget(shouldStartDragAndDrop = { true }, target = dropTarget)) {
                AppScreen(
                    model = model,
                    tab = tab,
                    onTab = { tab = it },
                    onPickFile = { scope.launch { FileDialogs.open()?.let { open(it.path) } } },
                    onSave = { rec -> scope.launch { FileDialogs.save("${rec.title}.mp3")?.let { f -> model.export(rec) { f.outputStream() } } } },
                    onShare = { rec ->
                        copyFile(rec)
                        model.showMessage("MP3 copied. Paste it into an email, chat or folder.")
                    },
                    onSpeechSettings = {},
                )
            }
            if (askBeforeQuitting) {
                AlertDialog(
                    onDismissRequest = { askBeforeQuitting = false },
                    title = { Text("Still making your MP3") },
                    text = { Text("If you quit now, the unfinished MP3 is lost.") },
                    confirmButton = { TextButton(onClick = { askBeforeQuitting = false }) { Text("Keep going") } },
                    dismissButton = { TextButton(onClick = ::quit) { Text("Quit") } },
                )
            }
        }
    }
}

/** Linux has no share sheet, so Share puts the MP3 itself on the clipboard. */
private fun copyFile(rec: Recording) {
    Toolkit.getDefaultToolkit().systemClipboard.setContents(
        object : Transferable {
            override fun getTransferDataFlavors() = arrayOf(DataFlavor.javaFileListFlavor)
            override fun isDataFlavorSupported(flavor: DataFlavor) = flavor == DataFlavor.javaFileListFlavor
            override fun getTransferData(flavor: DataFlavor): Any {
                if (!isDataFlavorSupported(flavor)) throw UnsupportedFlavorException(flavor)
                return listOf(rec.file)
            }
        },
        null,
    )
}
