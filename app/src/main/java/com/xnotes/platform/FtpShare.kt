package com.xnotes.platform

import android.os.Environment
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

/**
 * File sharing between two devices on the same Wi-Fi, over plain FTP: the sender's phone runs a
 * small FTP server, the receiver connects to it — from this app's Receive screen or any FTP app —
 * and the files move straight across. No hotspot, no internet, no server anywhere else: the two
 * devices talk to each other.
 */
object FtpShare {

    /** The port the share listens on; 2121 needs no special rights and no other app wants it. */
    const val PORT = 2121

    /** The user name the other side gives. */
    const val USER = "xnotes"

    /** Where files sent to this device land: Downloads/Xnotes, where the explorer sees them too. */
    fun receiveDir(): File {
        val base = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val dir = File(base, "Xnotes")
        runCatching { dir.mkdirs() }
        return if (dir.isDirectory) dir else base
    }

    /**
     * This device's address on the Wi-Fi it is on, for the other device to dial; null when it is on
     * none. The Wi-Fi interface is preferred by name — the mobile-data interface would show an
     * address no other device on the network could ever reach.
     */
    fun wifiAddress(): String? = runCatching {
        val interfaces = (NetworkInterface.getNetworkInterfaces()?.toList() ?: emptyList())
            .filter { runCatching { it.isUp }.getOrDefault(false) && !runCatching { it.isLoopback }.getOrDefault(true) }
        fun addresses(of: List<NetworkInterface>): List<String> =
            of.flatMap { it.inetAddresses.toList() }
                .filterIsInstance<Inet4Address>()
                .filter { !it.isLoopbackAddress }
                .mapNotNull { it.hostAddress }
        val wifi = interfaces.filter {
            val name = it.name.lowercase(Locale.ROOT)
            name.startsWith("wlan") || name.startsWith("wifi") || name.startsWith("ap") || name.startsWith("swlan")
        }
        (addresses(wifi) + addresses(interfaces)).firstOrNull()
    }.getOrNull()

    /** A running share: where it can be reached, the password it wants, and what it hands out. */
    class Running(val address: String?, val port: Int, val password: String, val files: List<File>) {
        internal var server: Server? = null
    }

    /**
     * The share now running, or null, as state the screen can watch — the moment a share starts or
     * stops, everything showing it updates. (A plain var here meant the sender's screen never
     * redrew after "Start share", and the address and password were never shown.)
     */
    private val _running = MutableStateFlow<Running?>(null)
    val running: StateFlow<Running?> = _running.asStateFlow()

    /** Starts handing [files] out over Wi-Fi; null when the port could not be taken. */
    fun start(files: List<File>): Running? {
        stop()
        val password = (1000..9999).random().toString()
        val server = Server(PORT, files, receiveDir(), password)
        if (!server.start()) return null
        val r = Running(wifiAddress(), PORT, password, files.filter { it.isFile })
        r.server = server
        _running.value = r
        return r
    }

    fun stop() {
        _running.value?.server?.shutdown()
        _running.value = null
    }

    // ---------- the sending side: a small, real FTP server ----------

    /**
     * An FTP server (RFC 959, the passive-mode subset every client speaks) handing out the chosen
     * files and taking any file sent back, which lands in the receive directory. One flat directory
     * — there is nothing to navigate, only the files on offer.
     */
    internal class Server(
        private val port: Int,
        files: List<File>,
        private val uploadDir: File,
        private val password: String,
    ) {
        private val shared: Map<String, File> = files.filter { it.isFile }.associateBy { it.name }
        private var listener: ServerSocket? = null

        @Volatile
        private var alive = false

        fun start(): Boolean {
            val socket = runCatching { ServerSocket(port) }.getOrNull() ?: return false
            listener = socket
            alive = true
            thread(name = "xnotes-ftp-server", isDaemon = true) {
                while (alive) {
                    val client = runCatching { socket.accept() }.getOrNull() ?: break
                    thread(name = "xnotes-ftp-conn", isDaemon = true) { runCatching { serve(client) } }
                }
            }
            return true
        }

        fun shutdown() {
            alive = false
            runCatching { listener?.close() }
            listener = null
        }

        private fun serve(ctrl: Socket) {
            ctrl.soTimeout = 120_000
            val input = BufferedReader(InputStreamReader(ctrl.getInputStream(), Charsets.ISO_8859_1))
            val output = BufferedWriter(OutputStreamWriter(ctrl.getOutputStream(), Charsets.ISO_8859_1))
            fun reply(code: Int, text: String) {
                output.write("$code $text\r\n")
                output.flush()
            }
            var dataListener: ServerSocket? = null
            fun takeData(): Socket? {
                val l = dataListener ?: return null
                dataListener = null
                return try {
                    l.soTimeout = 20_000
                    val s = l.accept()
                    l.close()
                    s
                } catch (e: Exception) {
                    runCatching { l.close() }
                    null
                }
            }
            reply(220, "Xnotes Wi-Fi share")
            var loggedIn = false
            var wrongPasswords = 0
            var line: String? = input.readLine()
            while (line != null && alive) {
                val cmd = line.substringBefore(' ').uppercase(Locale.ROOT)
                val arg = line.substringAfter(' ', "").trim()
                // Nothing is listed, sent or taken until the password on the sender's screen was given.
                if (!loggedIn && cmd !in setOf("USER", "PASS", "QUIT", "NOOP", "SYST", "FEAT")) {
                    reply(530, "Log in first: user and password are on the sender's screen")
                    line = input.readLine()
                    continue
                }
                when (cmd) {
                    "USER" -> reply(331, "Password, please")
                    "PASS" -> if (arg == password) {
                        loggedIn = true
                        reply(230, "Logged in")
                    } else {
                        wrongPasswords++
                        reply(530, "That is not the password on the sender's screen")
                        // Four digits can be guessed given endless tries: five wrong ones end the visit.
                        if (wrongPasswords >= 5) {
                            reply(421, "Too many wrong passwords")
                            break
                        }
                    }
                    "SYST" -> reply(215, "UNIX Type: L8")
                    "FEAT" -> {
                        output.write("211-Features\r\n UTF8\r\n EPSV\r\n SIZE\r\n211 End\r\n")
                        output.flush()
                    }
                    "OPTS" -> reply(200, "UTF-8 always")
                    "PWD", "XPWD" -> reply(257, "\"/\" is where everything is")
                    "CWD", "XCWD", "CDUP", "XCUP" -> reply(250, "One flat directory, and you are in it")
                    "TYPE" -> reply(200, "Binary it is")
                    "PASV" -> {
                        runCatching { dataListener?.close() }
                        val l = runCatching { ServerSocket(0) }.getOrNull()
                        if (l == null) {
                            reply(425, "No data port could be opened")
                        } else {
                            dataListener = l
                            val ip = (ctrl.localAddress as? Inet4Address)?.hostAddress?.replace('.', ',') ?: "127,0,0,1"
                            val p = l.localPort
                            reply(227, "Entering Passive Mode ($ip,${p / 256},${p % 256})")
                        }
                    }
                    "EPSV" -> {
                        runCatching { dataListener?.close() }
                        val l = runCatching { ServerSocket(0) }.getOrNull()
                        if (l == null) {
                            reply(425, "No data port could be opened")
                        } else {
                            dataListener = l
                            reply(229, "Entering Extended Passive Mode (|||${l.localPort}|)")
                        }
                    }
                    "LIST", "NLST" -> {
                        reply(150, "Here is what is on offer")
                        val data = takeData()
                        if (data == null) {
                            reply(425, "No data connection came")
                        } else {
                            runCatching {
                                data.getOutputStream().bufferedWriter(Charsets.ISO_8859_1).use { w ->
                                    for ((name, file) in shared) {
                                        if (cmd == "NLST") w.write("$name\r\n") else w.write(listLine(name, file))
                                    }
                                }
                            }
                            runCatching { data.close() }
                            reply(226, "That is everything")
                        }
                    }
                    "SIZE" -> {
                        val file = shared[arg.trimStart('/')]
                        if (file != null) reply(213, file.length().toString()) else reply(550, "No such file here")
                    }
                    "RETR" -> {
                        val file = shared[arg.trimStart('/')]
                        if (file == null || !file.isFile) {
                            reply(550, "No such file here")
                        } else {
                            reply(150, "Sending ${file.name}")
                            val data = takeData()
                            if (data == null) {
                                reply(425, "No data connection came")
                            } else {
                                val sent = runCatching {
                                    file.inputStream().use { source -> data.getOutputStream().use { source.copyTo(it) } }
                                }.isSuccess
                                runCatching { data.close() }
                                if (sent) reply(226, "Sent") else reply(426, "The transfer broke off")
                            }
                        }
                    }
                    "STOR" -> {
                        val name = arg.substringAfterLast('/').trim()
                        if (name.isEmpty() || name == "." || name == "..") {
                            reply(553, "That is not a file name")
                        } else {
                            reply(150, "Send it")
                            val data = takeData()
                            if (data == null) {
                                reply(425, "No data connection came")
                            } else {
                                val target = uniqueInto(uploadDir, name)
                                val got = runCatching {
                                    data.getInputStream().use { source -> target.outputStream().use { source.copyTo(it) } }
                                }.isSuccess
                                runCatching { data.close() }
                                if (got) reply(226, "Saved as ${target.name} in Downloads/Xnotes") else reply(426, "The transfer broke off")
                            }
                        }
                    }
                    "REST", "APPE" -> reply(502, "Not supported here — send the whole file")
                    "NOOP" -> reply(200, "Still here")
                    "QUIT" -> {
                        reply(221, "Bye")
                        break
                    }
                    else -> reply(502, "Not needed here: USER, PASS, LIST, RETR and STOR are enough")
                }
                line = input.readLine()
            }
            runCatching { dataListener?.close() }
            runCatching { ctrl.close() }
        }

        /** A LIST line in the long form every client parses. */
        private fun listLine(name: String, file: File): String {
            val stamp = SimpleDateFormat("MMM dd HH:mm", Locale.US).format(Date(file.lastModified()))
            return "-rw-r--r-- 1 xnotes xnotes ${file.length()} $stamp $name\r\n"
        }

        private fun uniqueInto(dir: File, name: String): File {
            var candidate = File(dir, name)
            val stem = name.substringBeforeLast('.')
            val ext = name.substringAfterLast('.', "")
            var i = 1
            while (candidate.exists()) {
                candidate = File(dir, if (ext.isEmpty()) "$stem ($i)" else "$stem ($i).$ext")
                i++
            }
            return candidate
        }
    }

    // ---------- the receiving side: a small FTP client ----------

    /** One file the other device is offering. */
    data class RemoteFile(val name: String, val size: Long)

    /**
     * A connection to another device's share. Connects, lists what is on offer, takes files and
     * sends files back. Every call blocks — call it off the main thread.
     */
    class Client(private val host: String, private val port: Int) {

        private var ctrl: Socket? = null
        private var input: BufferedReader? = null
        private var output: BufferedWriter? = null

        /** Connects and logs in; null on success, or what went wrong. A failed try leaves nothing open. */
        fun connect(password: String): String? {
            val socket = runCatching { Socket().apply { connect(java.net.InetSocketAddress(host, port), 8_000); soTimeout = 30_000 } }.getOrNull()
                ?: return "Could not reach $host:$port — is the share running and are both phones on the same Wi-Fi?"
            ctrl = socket
            input = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.ISO_8859_1))
            output = BufferedWriter(OutputStreamWriter(socket.getOutputStream(), Charsets.ISO_8859_1))
            fun fail(why: String): String {
                runCatching { socket.close() }
                ctrl = null
                input = null
                output = null
                return why
            }
            val hello = readReply() ?: return fail("The other device answered nothing")
            if (hello.first != 220) return fail("The other device answered: ${hello.second}")
            val user = command("USER $USER") ?: return fail("The connection was lost")
            if (user.first != 331 && user.first != 230) return fail("The other device refused the login: ${user.second}")
            if (user.first == 331) {
                val pass = command("PASS $password") ?: return fail("The connection was lost")
                if (pass.first != 230) return fail("The password was not accepted — it is shown on the sender's screen")
            }
            command("TYPE I")
            return null
        }

        /** What the other device is handing out. */
        fun list(): List<RemoteFile> {
            val data = openPassive() ?: return emptyList()
            val reply = command("LIST")
            if (reply == null || (reply.first != 150 && reply.first != 125)) {
                runCatching { data.close() }
                return emptyList()
            }
            val files = mutableListOf<RemoteFile>()
            runCatching {
                data.soTimeout = 30_000
                data.getInputStream().bufferedReader(Charsets.ISO_8859_1).use { reader ->
                    reader.lineSequence().forEach { raw ->
                        val line = raw.trim()
                        if (line.isEmpty() || line.startsWith("total") || line.startsWith("d")) return@forEach
                        val parts = line.split(Regex("\\s+"), limit = 9)
                        if (parts.size >= 9) files += RemoteFile(parts[8], parts[4].toLongOrNull() ?: 0L)
                    }
                }
            }
            runCatching { data.close() }
            readReply()
            return files
        }

        /** Takes [name] from the other device into [into]; the saved file, or null. */
        fun download(name: String, into: File, onProgress: (Long, Long) -> Unit = { _, _ -> }): File? {
            val size = command("SIZE $name")?.second?.trim()?.toLongOrNull() ?: 0L
            val data = openPassive() ?: return null
            val reply = command("RETR $name")
            if (reply == null || (reply.first != 150 && reply.first != 125)) {
                runCatching { data.close() }
                return null
            }
            val stem = name.substringBeforeLast('.')
            val ext = name.substringAfterLast('.', "")
            var target = File(into, name)
            var i = 1
            while (target.exists()) {
                target = File(into, if (ext.isEmpty()) "$stem ($i)" else "$stem ($i).$ext")
                i++
            }
            val ok = runCatching {
                data.soTimeout = 30_000
                data.getInputStream().use { source ->
                    target.outputStream().use { sink ->
                        val buffer = ByteArray(64 * 1024)
                        var done = 0L
                        while (true) {
                            val n = source.read(buffer)
                            if (n < 0) break
                            sink.write(buffer, 0, n)
                            done += n
                            onProgress(done, size)
                        }
                    }
                }
            }.isSuccess
            runCatching { data.close() }
            val done = readReply()
            return if (ok && done?.first == 226) target else null
        }

        /** Sends [file] to the other device, where it lands in its Downloads/Xnotes. */
        fun upload(file: File): Boolean {
            val data = openPassive() ?: return false
            val reply = command("STOR ${file.name}")
            if (reply == null || (reply.first != 150 && reply.first != 125)) {
                runCatching { data.close() }
                return false
            }
            val sent = runCatching {
                data.getOutputStream().use { sink -> file.inputStream().use { it.copyTo(sink) } }
            }.isSuccess
            runCatching { data.close() }
            val done = readReply()
            return sent && done?.first == 226
        }

        fun quit() {
            runCatching { command("QUIT") }
            runCatching { ctrl?.close() }
            ctrl = null
        }

        // -- the wire --

        private fun command(line: String): Pair<Int, String>? {
            val out = output ?: return null
            val r = runCatching {
                out.write("$line\r\n")
                out.flush()
            }.getOrNull() ?: return null
            return readReply()
        }

        /** One reply, following the 4th-character dash when the server answers in several lines. */
        private fun readReply(): Pair<Int, String>? {
            val inp = input ?: return null
            return try {
                var line = inp.readLine() ?: return null
                val code = line.take(3).toIntOrNull() ?: return null
                val text = StringBuilder(line.drop(4))
                if (line.length >= 4 && line[3] == '-') {
                    while (true) {
                        line = inp.readLine() ?: break
                        if (line.take(3) == code.toString() && line.length >= 4 && line[3] == ' ') break
                        text.append('\n').append(line)
                    }
                }
                code to text.toString()
            } catch (e: Exception) {
                null
            }
        }

        /** A data connection: extended passive mode first, plain passive if the server is old. */
        private fun openPassive(): Socket? {
            val epsv = command("EPSV")
            if (epsv != null && epsv.first == 229) {
                val port = Regex("\\|\\|\\|(\\d+)\\|").find(epsv.second)?.groupValues?.get(1)?.toIntOrNull()
                if (port != null) return dial(port)
            }
            val pasv = command("PASV") ?: return null
            if (pasv.first != 227) return null
            val numbers = Regex("(\\d+),(\\d+),(\\d+),(\\d+),(\\d+),(\\d+)").find(pasv.second) ?: return null
            val g = numbers.groupValues
            val port = (g[5].toIntOrNull() ?: return null) * 256 + (g[6].toIntOrNull() ?: return null)
            return dial(port)
        }

        private fun dial(port: Int): Socket? = runCatching {
            Socket().apply { connect(java.net.InetSocketAddress(host, port), 8_000); soTimeout = 30_000 }
        }.getOrNull()
    }
}
