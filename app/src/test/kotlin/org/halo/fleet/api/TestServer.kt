package org.halo.fleet.api

import org.halo.fleet.session.ServerAddress
import java.io.Closeable
import java.io.IOException
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** A tiny HTTP/1.1 server whose tests answer each request by hand, one connection per request. */
class TestServer : Closeable {
    private val socket = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
    private val exchanges = LinkedBlockingQueue<Exchange>()

    val address = (ServerAddress.parse("http://127.0.0.1:${socket.localPort}") as ServerAddress.Parsed.Valid).address

    init {
        thread(isDaemon = true, name = "TestServer") {
            while (true) {
                val connection = try {
                    socket.accept()
                } catch (_: IOException) {
                    break
                }
                exchanges.put(Exchange(connection))
            }
        }
    }

    fun take(): Exchange = exchanges.poll(10, TimeUnit.SECONDS) ?: error("No request arrived")

    fun poll(millis: Long): Exchange? = exchanges.poll(millis, TimeUnit.MILLISECONDS)

    override fun close() = socket.close()

    class Exchange(private val socket: Socket) {
        private val output: OutputStream = socket.getOutputStream()
        val requestLine: String
        val headers: Map<String, String>

        init {
            val lines = generateSequence { readLine() }.takeWhile(String::isNotEmpty).toList()
            requestLine = lines.first()
            headers = lines.drop(1).associate { it.substringBefore(':').lowercase() to it.substringAfter(':').trim() }
        }

        private fun readLine(): String {
            val line = StringBuilder()
            while (true) {
                val byte = socket.getInputStream().read()
                if (byte == -1 || byte == '\n'.code) return line.toString().removeSuffix("\r")
                line.append(byte.toChar())
            }
        }

        val method: String get() = requestLine.substringBefore(' ')
        val path: String get() = requestLine.substringAfter(' ').substringBefore(' ')

        /** Reads the request's body, as long as its Content-Length says. */
        fun body(): ByteArray = socket.getInputStream().readNBytes(headers["content-length"]?.toInt() ?: 0)

        fun respond(status: Int, body: String = "", type: String = "application/json", headers: Map<String, String> = emptyMap()) {
            val bytes = body.encodeToByteArray()
            val extra = headers.entries.joinToString("") { (name, value) -> "$name: $value\r\n" }
            write("HTTP/1.1 $status X\r\nContent-Type: $type\r\nContent-Length: ${bytes.size}\r\n${extra}Connection: close\r\n\r\n")
            output.write(bytes)
            output.flush()
            socket.close()
        }

        /** Starts an event stream that lasts until [end]. */
        fun stream(type: String = "text/event-stream") =
            write("HTTP/1.1 200 OK\r\nContent-Type: $type\r\nConnection: close\r\n\r\n")

        fun write(text: String) {
            output.write(text.encodeToByteArray())
            output.flush()
        }

        fun end() = socket.close()

        /** Waits for the client to close its end of the connection. */
        fun awaitClientClose(millis: Int): Boolean {
            socket.soTimeout = millis
            return try {
                socket.getInputStream().read() == -1
            } catch (_: SocketTimeoutException) {
                false
            } catch (_: IOException) {
                true
            }
        }
    }
}
