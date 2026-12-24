package com.faradaymicrosystems.nobodygenerator

import android.content.Context
import android.util.Log
import java.io.File
import java.io.IOException
import java.net.StandardProtocolFamily
import java.net.UnixDomainSocketAddress
import java.nio.channels.Channels
import java.nio.channels.ServerSocketChannel
import java.nio.channels.SocketChannel
import java.nio.file.Files
import kotlin.concurrent.thread

/**
 * Only one copy of the app runs at a time, because two would tidy away each other's half-made files.
 * Opening it again passes the document to the copy that's already open.
 */
object SingleInstance {
    /** False if another copy is running; it has been given [items]. Otherwise [onItems] gets any that arrive later. */
    fun claim(context: Context, items: List<String>, onItems: (List<String>) -> Unit): Boolean {
        val dir = System.getenv("XDG_RUNTIME_DIR")?.let(::File)?.takeIf { it.canWrite() } ?: context.cacheDir
        val socket = File(dir, "read-it-to-me.sock").toPath()
        val address = UnixDomainSocketAddress.of(socket)
        try {
            SocketChannel.open(address).use { channel ->
                Channels.newOutputStream(channel).use { it.write(items.joinToString("\u0000").toByteArray()) }
            }
            return false
        } catch (_: IOException) {
            // Nobody is listening: we're the first, or the last one crashed and left its socket behind.
        }
        try {
            Files.deleteIfExists(socket)
            val server = ServerSocketChannel.open(StandardProtocolFamily.UNIX).bind(address)
            socket.toFile().deleteOnExit()
            thread(name = "single-instance", isDaemon = true) {
                while (true) {
                    try {
                        val text = server.accept().use { Channels.newInputStream(it).readBytes().decodeToString() }
                        onItems(text.split('\u0000').filter { it.isNotEmpty() })
                    } catch (e: IOException) {
                        Log.w("NobodyGenerator", "Couldn't take a document from another window", e)
                        break
                    }
                }
            }
        } catch (e: IOException) {
            Log.w("NobodyGenerator", "Couldn't check for another copy of the app", e)
        }
        return true
    }
}
