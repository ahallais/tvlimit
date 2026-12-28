package fr.hallais.tvlimit

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.math.BigInteger
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketException
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.interfaces.RSAPrivateCrtKey
import java.security.spec.PKCS8EncodedKeySpec
import javax.crypto.Cipher

/**
 * Minimal ADB client that talks to the TV's own adbd, so the app can run the same commands as a PC would.
 * Supports classic ADB over TCP (port 5555), where the TV shows an "Allow debugging?" prompt on first use.
 * It does not support the paired TLS mode of Android 11+ "Wireless debugging".
 */
class SelfAdb(
    private val keyFile: File,
    private val host: String = "127.0.0.1",
    private val port: Int = 5555,
    private val approvalTimeoutMs: Int = 90_000,
) {
    class Unreachable : IOException()
    class NotAuthorized : IOException()
    class TlsOnly : IOException()

    /** Runs [command] in the TV's shell and returns its output. Blocking: call it off the main thread. */
    fun shell(command: String): String = Socket().use { socket ->
        try {
            socket.connect(InetSocketAddress(host, port), 3_000)
        } catch (e: IOException) {
            throw Unreachable().apply { initCause(e) }
        }
        socket.tcpNoDelay = true
        socket.soTimeout = 10_000
        handshake(socket)
        run(socket, command)
    }

    private fun handshake(socket: Socket) {
        val key by lazy(::loadKey)
        var signed = false
        var askedUser = false
        send(socket, CNXN, VERSION, MAX_DATA, "host::\u0000".toByteArray())
        while (true) {
            val message = try {
                receive(socket)
            } catch (e: IOException) {
                val refused = e is SocketTimeoutException || e is EOFException || e is SocketException
                throw if (askedUser && refused) NotAuthorized() else e
            }
            when (message.command) {
                CNXN -> {
                    socket.soTimeout = 10_000
                    return
                }
                STLS -> throw TlsOnly()
                AUTH -> if (message.arg0 == AUTH_TOKEN) {
                    if (!signed) {
                        signed = true
                        send(socket, AUTH, AUTH_SIGNATURE, 0, sign(key, message.data))
                    } else if (!askedUser) {
                        // Unknown key: offer it, which makes the TV ask the user.
                        askedUser = true
                        socket.soTimeout = approvalTimeoutMs
                        send(socket, AUTH, AUTH_PUBLIC_KEY, 0, publicKey(key))
                    } else {
                        throw NotAuthorized()
                    }
                }
            }
        }
    }

    private fun run(socket: Socket, command: String): String {
        val local = 1
        val output = ByteArrayOutputStream()
        send(socket, OPEN, local, 0, "shell:$command\u0000".toByteArray())
        while (true) {
            val message = receive(socket)
            if (message.arg1 != local) continue
            when (message.command) {
                WRTE -> {
                    output.write(message.data)
                    send(socket, OKAY, local, message.arg0)
                }
                CLSE -> {
                    send(socket, CLSE, local, message.arg0)
                    return output.toString("UTF-8").trim()
                }
            }
        }
    }

    private class Message(val command: Int, val arg0: Int, val arg1: Int, val data: ByteArray)

    private fun send(socket: Socket, command: Int, arg0: Int, arg1: Int, data: ByteArray = ByteArray(0)) {
        val buffer = ByteBuffer.allocate(24 + data.size).order(ByteOrder.LITTLE_ENDIAN)
        buffer.putInt(command).putInt(arg0).putInt(arg1).putInt(data.size)
        buffer.putInt(data.sumOf { it.toInt() and 0xff }).putInt(command.inv()).put(data)
        socket.getOutputStream().apply { write(buffer.array()); flush() }
    }

    private fun receive(socket: Socket): Message {
        val input = DataInputStream(socket.getInputStream())
        val header = ByteArray(24).also(input::readFully)
        val buffer = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
        val command = buffer.int
        val arg0 = buffer.int
        val arg1 = buffer.int
        val length = buffer.int
        buffer.int // checksum, redundant over TCP
        if (buffer.int != command.inv() || length !in 0..MAX_PAYLOAD) throw IOException("Not an ADB server")
        return Message(command, arg0, arg1, ByteArray(length).also(input::readFully))
    }

    private fun loadKey(): RSAPrivateCrtKey {
        val factory = KeyFactory.getInstance("RSA")
        if (!keyFile.exists()) {
            val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(KEY_BITS) }.generateKeyPair()
            val temp = File(keyFile.path + ".tmp")
            temp.writeBytes(pair.private.encoded)
            if (!temp.renameTo(keyFile)) throw IOException("Cannot save the ADB key")
        }
        return factory.generatePrivate(PKCS8EncodedKeySpec(keyFile.readBytes())) as RSAPrivateCrtKey
    }

    companion object {
        private const val CNXN = 0x4e584e43
        private const val AUTH = 0x48545541
        private const val STLS = 0x534c5453
        private const val OPEN = 0x4e45504f
        private const val OKAY = 0x59414b4f
        private const val WRTE = 0x45545257
        private const val CLSE = 0x45534c43

        private const val AUTH_TOKEN = 1
        private const val AUTH_SIGNATURE = 2
        private const val AUTH_PUBLIC_KEY = 3

        private const val VERSION = 0x01000000
        private const val MAX_DATA = 4096
        private const val MAX_PAYLOAD = 1024 * 1024
        private const val KEY_BITS = 2048
        private const val KEY_WORDS = KEY_BITS / 32

        /** ASN.1 header of a SHA-1 digest: adbd treats its 20-byte token as if it were already a SHA-1 hash. */
        private val SHA1_PREFIX =
            byteArrayOf(0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e, 0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14)

        internal fun sign(key: RSAPrivateCrtKey, token: ByteArray): ByteArray =
            Cipher.getInstance("RSA/ECB/PKCS1Padding").run {
                init(Cipher.ENCRYPT_MODE, key)
                doFinal(SHA1_PREFIX + token)
            }

        /** Android's own RSA public key layout (see mincrypt / android_pubkey), base64-encoded, plus a label. */
        internal fun publicKey(key: RSAPrivateCrtKey): ByteArray {
            val n = key.modulus
            val word = BigInteger.ONE.shiftLeft(32)
            val buffer = ByteBuffer.allocate(12 + 2 * KEY_BITS / 8).order(ByteOrder.LITTLE_ENDIAN)
            buffer.putInt(KEY_WORDS)
            buffer.putInt(word.subtract(n.modInverse(word)).toInt())
            buffer.putWords(n)
            buffer.putWords(BigInteger.ONE.shiftLeft(2 * KEY_BITS).mod(n))
            buffer.putInt(key.publicExponent.toInt())
            return (base64(buffer.array()) + " tvlimit@tv\u0000").toByteArray()
        }

        private fun ByteBuffer.putWords(value: BigInteger) {
            for (i in 0 until KEY_WORDS) putInt(value.shiftRight(32 * i).toInt())
        }

        private fun base64(data: ByteArray) =
            android.util.Base64.encodeToString(data, android.util.Base64.NO_WRAP)
    }
}
