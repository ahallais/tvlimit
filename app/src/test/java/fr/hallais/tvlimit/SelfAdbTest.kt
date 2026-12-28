package fr.hallais.tvlimit

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.DataInputStream
import java.io.File
import java.math.BigInteger
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyFactory
import java.security.spec.RSAPublicKeySpec
import java.util.Base64
import javax.crypto.Cipher
import kotlin.concurrent.thread

/** Runs [SelfAdb] against a small stand-in for adbd that checks keys and signatures as the real one does. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class SelfAdbTest {
    @get:Rule val folder = TemporaryFolder()

    private class Packet(val cmd: String, val arg0: Int, val arg1: Int, val data: ByteArray)

    private class FakeAdbd(val userAccepts: Boolean, val tls: Boolean = false) : AutoCloseable {
        val server = ServerSocket(0)
        var known: Pair<BigInteger, BigInteger>? = null
        var prompts = 0
        @Volatile var command = ""

        init { thread(isDaemon = true) { while (true) runCatching { server.accept().use(::serve) }.onFailure { if (server.isClosed) return@thread } } }

        fun read(s: Socket): Packet {
            val input = DataInputStream(s.getInputStream())
            val h = ByteBuffer.wrap(ByteArray(24).also(input::readFully)).order(ByteOrder.LITTLE_ENDIAN)
            val cmd = h.int; val a = h.int; val b = h.int; val len = h.int; val sum = h.int
            check(h.int == cmd.inv())
            val data = ByteArray(len).also(input::readFully)
            check(sum == data.sumOf { it.toInt() and 255 })
            val name = String(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(cmd).array())
            return Packet(name, a, b, data)
        }

        fun write(s: Socket, cmd: String, a: Int, b: Int, data: ByteArray = ByteArray(0)) {
            val c = ByteBuffer.wrap(cmd.toByteArray()).order(ByteOrder.LITTLE_ENDIAN).int
            s.getOutputStream().write(
                ByteBuffer.allocate(24 + data.size).order(ByteOrder.LITTLE_ENDIAN).putInt(c).putInt(a).putInt(b)
                    .putInt(data.size).putInt(data.sumOf { it.toInt() and 255 }).putInt(c.inv()).put(data).array()
            )
        }

        fun serve(s: Socket) {
            check(read(s).cmd == "CNXN")
            if (tls) { write(s, "STLS", 0x01000000, 0); s.getInputStream().read(); return }
            val token = ByteArray(20) { (it * 11).toByte() }
            while (true) {
                write(s, "AUTH", 1, 0, token)
                val p = read(s)
                check(p.cmd == "AUTH")
                if (p.arg0 == 2) {
                    val k = known ?: continue
                    val pub = KeyFactory.getInstance("RSA").generatePublic(RSAPublicKeySpec(k.first, k.second))
                    val plain = Cipher.getInstance("RSA/ECB/PKCS1Padding").run { init(Cipher.DECRYPT_MODE, pub); doFinal(p.data) }
                    assertArrayEquals(token, plain.copyOfRange(15, 35))
                    break
                }
                prompts++
                known = parseKey(p.data)
                if (!userAccepts) { s.getInputStream().read(); return }
                break
            }
            write(s, "CNXN", 0x01000000, 4096, "device::".toByteArray())
            val open = read(s)
            command = String(open.data).trimEnd('\u0000')
            write(s, "OKAY", 7, open.arg0)
            for (part in listOf("hello ", "tv\n")) {
                write(s, "WRTE", 7, open.arg0, part.toByteArray())
                check(read(s).run { cmd == "OKAY" && arg1 == 7 })
            }
            write(s, "CLSE", 7, open.arg0)
            read(s)
        }

        fun parseKey(data: ByteArray): Pair<BigInteger, BigInteger> {
            check(data.last() == 0.toByte())
            val raw = Base64.getDecoder().decode(String(data).substringBefore(' '))
            assertEquals(524, raw.size)
            val b = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
            assertEquals(64, b.int)
            val n0inv = b.int
            val n = BigInteger(1, ByteArray(256).also(b::get).reversedArray())
            val rr = BigInteger(1, ByteArray(256).also(b::get).reversedArray())
            assertEquals(-1, n.toInt() * n0inv)
            assertEquals(BigInteger.TWO.pow(4096).mod(n), rr)
            return n to BigInteger.valueOf(b.int.toLong())
        }

        override fun close() = server.close()
    }

    private fun client(adbd: FakeAdbd) =
        SelfAdb(File(folder.root, "key"), "127.0.0.1", adbd.server.localPort, approvalTimeoutMs = 500)

    @Test fun asksOnceThenReusesTheKey() = FakeAdbd(userAccepts = true).use { adbd ->
        assertEquals("hello tv", client(adbd).shell("id"))
        assertEquals("shell:id", adbd.command)
        assertEquals("hello tv", client(adbd).shell("ls"))
        assertEquals(1, adbd.prompts)
    }

    @Test fun reportsRefusal() = FakeAdbd(userAccepts = false).use { adbd ->
        assertThrows(SelfAdb.NotAuthorized::class.java) { client(adbd).shell("id") }
        assertTrue(adbd.prompts == 1)
    }

    @Test fun reportsTlsOnly() = FakeAdbd(userAccepts = true, tls = true).use { adbd ->
        assertThrows(SelfAdb.TlsOnly::class.java) { client(adbd).shell("id") }
        Unit
    }

    @Test fun reportsUnreachable() {
        val port = ServerSocket(0).use { it.localPort }
        assertThrows(SelfAdb.Unreachable::class.java) {
            SelfAdb(File(folder.root, "key"), "127.0.0.1", port).shell("id")
        }
    }
}
