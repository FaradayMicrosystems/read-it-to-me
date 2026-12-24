package com.faradaymicrosystems.nobodygenerator

import android.content.Context
import com.faradaymicrosystems.nobodygenerator.service.Generation
import com.faradaymicrosystems.nobodygenerator.text.DocumentLoader
import com.faradaymicrosystems.nobodygenerator.text.Source
import com.faradaymicrosystems.nobodygenerator.tts.KokoroModel
import com.faradaymicrosystems.nobodygenerator.tts.KokoroVoices
import kotlinx.coroutines.runBlocking
import java.io.File

val VERSION: String = System.getProperty("readittome.version") ?: "dev"

val HELP = """
    Read It To Me $VERSION

      ReadItToMe [FILE or LINK]                     open the app, with a document ready to go
      ReadItToMe --make-mp3 FILE-or-LINK OUT.mp3    make an MP3 without opening a window
          --voice NAME      e.g. ${KokoroVoices.all.take(3).joinToString { it.displayName }} (default ${KokoroVoices.default.displayName})
          --speed 1.0       0.5 to 2.0
      ReadItToMe --version
""".trimIndent()

/** "--make-mp3 IN OUT [--voice NAME] [--speed N]". Returns the exit code. */
fun makeMp3(args: List<String>): Int {
    val plain = mutableListOf<String>()
    var voice = KokoroVoices.default
    var speed = 1f
    val rest = args.iterator()
    while (rest.hasNext()) {
        when (val arg = rest.next()) {
            "--voice" -> {
                val name = if (rest.hasNext()) rest.next() else ""
                voice = KokoroVoices.all.firstOrNull { it.displayName.equals(name, true) || it.id == name } ?: run {
                    System.err.println("No voice called \"$name\". Choose from: ${KokoroVoices.all.joinToString { it.displayName }}")
                    return 2
                }
            }
            "--speed" -> speed = (if (rest.hasNext()) rest.next().toFloatOrNull() else null)?.takeIf { it in 0.5f..2f } ?: run {
                System.err.println("--speed needs a number from 0.5 to 2.0")
                return 2
            }
            else -> plain += arg
        }
    }
    if (plain.size != 2) {
        System.err.println(HELP)
        return 2
    }
    val (input, output) = plain
    val file = File(input)
    val source = if (file.isFile) Source.LocalFile(file.absolutePath, file.name) else DocumentLoader.fromInputText(input)
    if (source is Source.PastedText) {
        System.err.println("Can't find $input")
        return 2
    }
    val context = Context()
    return try {
        runBlocking {
            if (!KokoroModel.isReady(context)) {
                System.err.println("Downloading the voices (${KokoroModel.DOWNLOAD_MB} MB, once only)…")
                KokoroModel.install(context)
            }
            var last = ""
            val made = Generation(context) { _, stage, _, _ ->
                if (stage != last) System.err.println(stage)
                last = stage
            }.run(Generation.Request(source, voice.optionName, speed, 1f))
            made.file.copyTo(File(output), overwrite = true)
            made.file.delete()
        }
        println(File(output).absolutePath)
        0
    } catch (e: Exception) {
        System.err.println(Generation.friendly(e))
        1
    }
}
