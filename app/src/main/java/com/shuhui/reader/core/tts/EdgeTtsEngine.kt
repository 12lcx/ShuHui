package com.shuhui.reader.core.tts

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Collections
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.roundToInt

data class EdgeVoiceOption(
    val id: String,
    val shortName: String,
    val description: String
)

/**
 * 免 API Key 微软 Edge 在线自然语音引擎（纯 Kotlin + OkHttp WebSocket）：
 * - 完整实现 2026 Sec-MS-GEC v2 DRM 令牌（CS64 + 定制 SHA256）与时钟偏差自动校准
 * - 零额外 APK 体积，支持多款高拟真中文/英文神经音色
 * - 配合 MediaPlayer 播放与下一句预取，实现低延迟连播
 */
@OptIn(ExperimentalUnsignedTypes::class)
class EdgeTtsEngine(context: Context) {

    companion object {
        private const val BASE_URL = "speech.platform.bing.com/consumer/speech/synthesize/readaloud"
        private const val TRUSTED_CLIENT_TOKEN = "6A5AA1D4EAFF4E9FB37E23D68491D6F4"
        private const val CHROMIUM_FULL_VERSION = "143.0.3650.75"
        private const val CHROMIUM_MAJOR = "143"
        private const val SEC_MS_GEC_VERSION = "2-$CHROMIUM_FULL_VERSION"
        private const val WIN_EPOCH_SECONDS = 11644473600L

        val VOICE_OPTIONS = listOf(
            EdgeVoiceOption("zh-CN-XiaoxiaoNeural", "晓晓", "温暖自然女声"),
            EdgeVoiceOption("zh-CN-YunxiNeural", "云希", "清朗阳光男声"),
            EdgeVoiceOption("zh-CN-XiaoyiNeural", "晓伊", "细腻柔和女声"),
            EdgeVoiceOption("zh-CN-YunyangNeural", "云扬", "沉稳叙事男声"),
            EdgeVoiceOption("zh-CN-liaoning-XiaobeiNeural", "晓北", "东北爽朗女声"),
            EdgeVoiceOption("en-US-JennyNeural", "Jenny", "英文自然女声")
        )

        @Volatile
        private var clockSkewSeconds: Double = 0.0
        private val secureRandom = SecureRandom()

        // ==================== Sec-MS-GEC v2 令牌算法（对齐 rany2/edge-tts drm.py） ====================

        private val SHA256_INITIAL = uintArrayOf(
            0x6A09E667u, 0xBB67AE85u, 0x3C6EF372u, 0xA54FF53Au,
            0x510E527Fu, 0x9B05688Cu, 0x1F83D9ABu, 0x5BE0CD19u
        )
        private val SHA256_STATE = uintArrayOf(
            0xFD9FBEA2u, 0x91243CE7u, 0xBE499094u, 0xCD2E1E0Au,
            0x6C006F49u, 0x04BD35ABu, 0xFEB0A7E4u, 0x03EFFBD2u
        )
        private val SHA256_SCHEDULE = uintArrayOf(
            0xEB24BF9Eu, 0x1558691Fu, 0xA0C09EE2u, 0x0CFA32BAu,
            0xA622EE8Cu, 0xD1DD9491u, 0xC0DD25A0u, 0xF9E70AB6u,
            0xF0C31573u, 0x7058CE4Eu, 0x7188E606u, 0x00E5AB33u,
            0xD258B060u, 0x72766564u
        )
        private val SHA256_K = uintArrayOf(
            0x428A2F98u, 0x71374491u, 0xB5C0FBCFu, 0xE9B5DBA5u, 0x3956C25Bu, 0x59F111F1u, 0x923F82A4u, 0xAB1C5ED5u,
            0xD807AA98u, 0x12835B01u, 0x243185BEu, 0x550C7DC3u, 0x72BE5D74u, 0x80DEB1FEu, 0x9BDC06A7u, 0xC19BF174u,
            0xE49B69C1u, 0xEFBE4786u, 0x0FC19DC6u, 0x240CA1CCu, 0x2DE92C6Fu, 0x4A7484AAu, 0x5CB0A9DCu, 0x76F988DAu,
            0x983E5152u, 0xA831C66Du, 0xB00327C8u, 0xBF597FC7u, 0xC6E00BF3u, 0xD5A79147u, 0x06CA6351u, 0x14292967u,
            0x27B70A85u, 0x2E1B2138u, 0x4D2C6DFCu, 0x53380D13u, 0x650A7354u, 0x766A0ABBu, 0x81C2C92Eu, 0x92722C85u,
            0xA2BFE8A1u, 0xA81A664Bu, 0xC24B8B70u, 0xC76C51A3u, 0xD192E819u, 0xD6990624u, 0xF40E3585u, 0x106AA070u,
            0x19A4C116u, 0x1E376C08u, 0x2748774Cu, 0x34B0BCB5u, 0x391C0CB3u, 0x4ED8AA4Au, 0x5B9CCA4Fu, 0x682E6FF3u,
            0x748F82EEu, 0x78A5636Fu, 0x84C87814u, 0x8CC70208u, 0x90BEFFFAu, 0xA4506CEBu, 0xBEF9A3F7u, 0xC67178F2u
        )
        private const val SHA256_ADJ = 0xC9DC06A7u
        private val SHA256_BLOCK_K = UIntArray(64) { idx -> if (idx == 14) SHA256_ADJ else SHA256_K[idx] }
        private const val SHA256_SIGMA0_ADJ = 0x059C0B80u
        private const val SHA256_SIGMA1_ADJ = 0x000B92C0u

        private val CS64_COEFF = arrayOf(
            0xE82E91B1u to 0xB32700D0u,
            0x44DE24C6u to 0x88DFF51Du,
            0x3BEB65BCu to 0x29514038u,
            0xC89C5933u to 0xB328CBDFu,
            0x8D1EC211u to 0xD405B4D5u,
            0x314EF5D5u to 0x26E55F3Cu,
            0xE92491B1u to 0x607801C6u,
            0xF0A5B9D5u to 0x82B2C1FBu,
            0x06064CF3u to 0xFA51A3DAu,
            0xDA79FA60u to 0x207CC464u,
            0xBED20560u to 0x3C3C74F3u,
            0x89F9C9F8u to 0xD2D14B61u,
            0x35FA38C6u to 0xBB04A2C1u,
            0xCB49E3C6u to 0xC5626167u
        )
        private const val CS64_FACTOR = 0x82893933u
        private const val CS64_ADJ0 = 0xF2F90B1Au
        private const val CS64_ADJ1 = 0x0B1A0000u

        private fun rotr32(v: UInt, n: Int): UInt = (v shr n) or (v shl (32 - n))
        private fun rol16(v: UInt): UInt = (v shl 16) or (v shr 16)
        private fun sigma0(v: UInt): UInt = rotr32(v, 7) xor rotr32(v, 18) xor (v shr 3)
        private fun sigma1(v: UInt): UInt = rotr32(v, 17) xor rotr32(v, 19) xor (v shr 10)

        private fun expandSchedule(w: UIntArray, from: Int = 16) {
            for (i in from until 64) {
                w[i] = sigma1(w[i - 2]) + w[i - 7] + sigma0(w[i - 15]) + w[i - 16]
            }
        }

        private fun sha256Rounds(state: UIntArray, w: UIntArray, firstRound: Int = 0): UIntArray {
            var a = state[0]; var b = state[1]; var c = state[2]; var d = state[3]
            var e = state[4]; var f = state[5]; var g = state[6]; var h = state[7]
            val k = if (firstRound == 14) SHA256_BLOCK_K else SHA256_K
            for (i in firstRound until 64) {
                val s1 = rotr32(e, 6) xor rotr32(e, 11) xor rotr32(e, 25)
                val ch = g xor (e and (f xor g))
                val t1 = h + s1 + ch + k[i] + w[i]
                val s0 = rotr32(a, 2) xor rotr32(a, 13) xor rotr32(a, 22)
                val maj = (a and b) or (c and (a or b))
                val t2 = s0 + maj
                h = g; g = f; f = e; e = d + t1
                d = c; c = b; b = a; a = t1 + t2
            }
            return uintArrayOf(a, b, c, d, e, f, g, h)
        }

        private fun sha256Init(head7: ByteArray): UIntArray {
            val w = UIntArray(64)
            w[14] = ((head7[0].toInt() and 0xFF) shl 16).toUInt() or
                ((head7[1].toInt() and 0xFF) shl 8).toUInt() or
                (head7[2].toInt() and 0xFF).toUInt()
            w[15] = ((head7[3].toInt() and 0xFF) shl 24).toUInt() or
                ((head7[4].toInt() and 0xFF) shl 16).toUInt() or
                ((head7[5].toInt() and 0xFF) shl 8).toUInt() or
                (head7[6].toInt() and 0xFF).toUInt()
            for (i in 16 until 30) {
                var v = SHA256_SCHEDULE[i - 16]
                if (i - 2 >= 14) {
                    v += if (i == 16) (sigma1(w[i - 2]) xor SHA256_SIGMA1_ADJ) else sigma1(w[i - 2])
                }
                if (i - 7 >= 14) v += w[i - 7]
                if (i - 15 >= 14) {
                    v += if (i == 29) (sigma0(w[i - 15]) xor SHA256_SIGMA0_ADJ) else sigma0(w[i - 15])
                }
                w[i] = v
            }
            w[30] = sigma1(w[28]) + w[23] + sigma0(w[15]) + w[14] + SHA256_ADJ - SHA256_K[14]
            expandSchedule(w, 31)
            val working = sha256Rounds(SHA256_STATE, w, 14)
            return UIntArray(8) { idx -> SHA256_INITIAL[idx] + working[idx] }
        }

        private fun sha256Digest(data: ByteArray): ByteArray {
            val totalLen = 57 + data.size
            val tail = data.copyOfRange(7, data.size)
            val zeroPadLen = ((55 - totalLen) % 64 + 64) % 64
            val padded = ByteArray(tail.size + 1 + zeroPadLen + 8)
            System.arraycopy(tail, 0, padded, 0, tail.size)
            padded[tail.size] = 0x80.toByte()
            val bitLen = totalLen.toLong() * 8L
            for (b in 0 until 8) {
                padded[padded.size - 1 - b] = ((bitLen ushr (b * 8)) and 0xFFL).toByte()
            }
            val state = sha256Init(data.copyOfRange(0, 7))
            var off = 0
            while (off < padded.size) {
                val w = UIntArray(64)
                for (i in 0 until 16) {
                    val p = off + i * 4
                    w[i] = ((padded[p].toInt() and 0xFF) shl 24).toUInt() or
                        ((padded[p + 1].toInt() and 0xFF) shl 16).toUInt() or
                        ((padded[p + 2].toInt() and 0xFF) shl 8).toUInt() or
                        (padded[p + 3].toInt() and 0xFF).toUInt()
                }
                expandSchedule(w, 16)
                val working = sha256Rounds(state, w, 0)
                for (i in 0 until 8) state[i] = state[i] + working[i]
                off += 64
            }
            val out = ByteArray(32)
            for (i in 0 until 8) {
                val v = state[i].toInt()
                out[i * 4] = (v ushr 24).toByte()
                out[i * 4 + 1] = (v ushr 16).toByte()
                out[i * 4 + 2] = (v ushr 8).toByte()
                out[i * 4 + 3] = v.toByte()
            }
            return out
        }

        private fun readU32Le(bytes: ByteArray, offset: Int): UInt {
            val b0 = if (offset < bytes.size) (bytes[offset].toInt() and 0xFF) else 0
            val b1 = if (offset + 1 < bytes.size) (bytes[offset + 1].toInt() and 0xFF) else 0
            val b2 = if (offset + 2 < bytes.size) (bytes[offset + 2].toInt() and 0xFF) else 0
            val b3 = if (offset + 3 < bytes.size) (bytes[offset + 3].toInt() and 0xFF) else 0
            return (b0 or (b1 shl 8) or (b2 shl 16) or (b3 shl 24)).toUInt()
        }

        private fun cs64Digest(data: ByteArray, digest: ByteArray): Pair<UInt, UInt> {
            val keyA = readU32Le(digest, 0) or 1u
            val keyB = readU32Le(digest, 4) or 1u
            val fA = keyA * CS64_FACTOR
            val fB = keyB * CS64_FACTOR

            val prefixed = ByteArray(data.size + 1)
            System.arraycopy(data, 0, prefixed, 1, data.size)
            val wordCountRaw = (prefixed.size + 3) / 4
            val wordCountEven = if (wordCountRaw % 2 == 1) wordCountRaw + 1 else wordCountRaw

            val totalTerms = CS64_COEFF.size + wordCountEven
            val terms = UIntArray(totalTerms)
            val offsets = UIntArray(totalTerms)
            for (i in CS64_COEFF.indices) {
                terms[i] = CS64_COEFF[i].first * (if (i % 2 == 0) fA else fB)
                offsets[i] = CS64_COEFF[i].second
            }
            for (i in 0 until wordCountEven) {
                val word = readU32Le(prefixed, i * 4)
                var term = word * (if (i % 2 == 0) keyA else keyB)
                var offVal = rol16(word) * (if (i % 2 == 0) 0xEF0569FBu else 0xC31713DBu)
                if (i == 0) {
                    term += CS64_ADJ0 * fA
                    offVal += CS64_ADJ1
                }
                terms[CS64_COEFF.size + i] = term
                offsets[CS64_COEFF.size + i] = offVal
            }

            var swapAcc = 0u
            var swapLast = 0u
            var st = 0u
            var acc = 0u
            var i = 0
            while (i < totalTerms) {
                val x = terms[i]
                val y = terms[i + 1]
                var t = rol16(offsets[i] + x)
                var q = t * 0x76F50F34u
                swapAcc += rol16(q) * 0xC3EFEA97u + q
                t = rol16(offsets[i + 1] + y)
                q = t * 0x1881CE3Cu
                swapLast = rol16(q) * 0x35BD1EC9u + q
                swapAcc += swapLast

                st = st * keyA + x
                st = rol16(st) * 0xCF98B111u
                st = rol16(st) * 0x87085B9Fu
                st = rol16(st) * 0x12CEB96Du
                st = rol16(st) * 0x257E1D83u
                acc += st
                t = st * keyB + y
                t = rol16(t) * 0xA27416F5u
                t = rol16(t) * 0xD38396FFu
                st = rol16(rol16(t) * 0x7C932B89u) * 0xBFA49F69u
                acc += st
                i += 2
            }
            return (swapLast xor st) to (swapAcc xor acc)
        }

        private fun generateSecMsGecV2(): String {
            val nowSec = System.currentTimeMillis() / 1000.0 + clockSkewSeconds
            var ticks = (nowSec + WIN_EPOCH_SECONDS).toLong()
            ticks -= (ticks % 300L)
            val fileTimeTicks = ticks * 10_000_000L
            val raw = "${fileTimeTicks}$TRUSTED_CLIENT_TOKEN".toByteArray(Charsets.US_ASCII)
            val sha = sha256Digest(raw)
            val (c0, c1) = cs64Digest(raw, sha)
            val csBytes = ByteArray(8)
            val v0 = c0.toInt(); val v1 = c1.toInt()
            csBytes[0] = v0.toByte(); csBytes[1] = (v0 ushr 8).toByte()
            csBytes[2] = (v0 ushr 16).toByte(); csBytes[3] = (v0 ushr 24).toByte()
            csBytes[4] = v1.toByte(); csBytes[5] = (v1 ushr 8).toByte()
            csBytes[6] = (v1 ushr 16).toByte(); csBytes[7] = (v1 ushr 24).toByte()
            val csHex = csBytes.joinToString("") { "%02X".format(it) }
            val shaHex = sha.joinToString("") { "%02X".format(it) }
            return "$csHex-$shaHex"
        }

        private fun generateMuid(): String {
            val bytes = ByteArray(16)
            secureRandom.nextBytes(bytes)
            return bytes.joinToString("") { "%02X".format(it) }
        }

        private fun adjustClockSkewFromDateHeader(dateHeader: String?) {
            if (dateHeader.isNullOrBlank()) return
            runCatching {
                val fmt = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US).apply {
                    timeZone = TimeZone.getTimeZone("GMT")
                }
                val serverMs = fmt.parse(dateHeader)?.time ?: return
                val clientSec = System.currentTimeMillis() / 1000.0 + clockSkewSeconds
                clockSkewSeconds += (serverMs / 1000.0 - clientSec)
            }
        }

        private fun escapeXml(raw: String): String = raw
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&apos;")
            .replace(Regex("""[\u0000-\u0008\u000B\u000C\u000E-\u001F]"""), " ")

        private fun formatRatePercent(speed: Float): String {
            val pct = ((speed - 1.0f) * 100f).roundToInt().coerceIn(-50, 100)
            return if (pct >= 0) "+$pct%" else "$pct%"
        }
    }

    private val cacheDir = File(context.cacheDir, "edge_tts_audio").apply { mkdirs() }
    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(10, TimeUnit.SECONDS)
            .build()
    }

    @Volatile
    private var activePlayer: MediaPlayer? = null
    private val activeSockets: MutableSet<WebSocket> = Collections.newSetFromMap(ConcurrentHashMap())

    suspend fun synthesizeSentence(text: String, voiceId: String, speed: Float): ByteArray =
        withContext(Dispatchers.IO) {
            val clean = text.trim()
            if (clean.isEmpty()) return@withContext ByteArray(0)
            try {
                synthesizeOnce(clean, voiceId, speed)
            } catch (e: ClockSkewRetryException) {
                synthesizeOnce(clean, voiceId, speed)
            }
        }

    private class ClockSkewRetryException : Exception("Clock skew adjusted")

    private suspend fun synthesizeOnce(text: String, voiceId: String, speed: Float): ByteArray =
        withTimeout(15_000L) {
            suspendCancellableCoroutine { cont ->
                val connId = UUID.randomUUID().toString().replace("-", "")
                val gec = generateSecMsGecV2()
                val url = "wss://$BASE_URL/edge/v1?TrustedClientToken=$TRUSTED_CLIENT_TOKEN" +
                    "&ConnectionId=$connId&Sec-MS-GEC=$gec&Sec-MS-GEC-Version=$SEC_MS_GEC_VERSION"
                val ua = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                    "(KHTML, like Gecko) Chrome/$CHROMIUM_MAJOR.0.0.0 Safari/537.36 Edg/$CHROMIUM_MAJOR.0.0.0"

                val req = Request.Builder()
                    .url(url)
                    .header("User-Agent", ua)
                    .header("Origin", "chrome-extension://jdiccldimpdaibmpdkjnbmckianbfold")
                    .header("Pragma", "no-cache")
                    .header("Cache-Control", "no-cache")
                    .header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8")
                    .header("Cookie", "muid=${generateMuid()};")
                    .build()

                val audioOut = ByteArrayOutputStream()
                val finished = AtomicBoolean(false)

                fun finishSuccess(data: ByteArray) {
                    if (finished.compareAndSet(false, true) && cont.isActive) {
                        cont.resume(data)
                    }
                }

                fun finishError(err: Throwable) {
                    if (finished.compareAndSet(false, true) && cont.isActive) {
                        cont.resumeWithException(err)
                    }
                }

                val ws = client.newWebSocket(req, object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        val ts = SimpleDateFormat("EEE MMM dd yyyy HH:mm:ss 'GMT+0000 (Coordinated Universal Time)'", Locale.US).apply {
                            timeZone = TimeZone.getTimeZone("GMT")
                        }.format(Date())

                        val configMsg = "X-Timestamp:$ts\r\n" +
                            "Content-Type:application/json; charset=utf-8\r\n" +
                            "Path:speech.config\r\n\r\n" +
                            """{"context":{"synthesis":{"audio":{"metadataoptions":{"sentenceBoundaryEnabled":"false","wordBoundaryEnabled":"false"},"outputFormat":"audio-24khz-48kbitrate-mono-mp3"}}}}"""
                        webSocket.send(configMsg)

                        val rateStr = formatRatePercent(speed)
                        val ssml = "<speak version='1.0' xmlns='http://www.w3.org/2001/10/synthesis' xml:lang='zh-CN'>" +
                            "<voice name='$voiceId'><prosody pitch='+0Hz' rate='$rateStr' volume='+0%'>" +
                            escapeXml(text) +
                            "</prosody></voice></speak>"
                        val ssmlMsg = "X-RequestId:$connId\r\n" +
                            "Content-Type:application/ssml+xml\r\n" +
                            "X-Timestamp:${ts}Z\r\n" +
                            "Path:ssml\r\n\r\n$ssml"
                        webSocket.send(ssmlMsg)
                    }

                    override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                        val raw = bytes.toByteArray()
                        if (raw.size < 2) return
                        val headerLen = ((raw[0].toInt() and 0xFF) shl 8) or (raw[1].toInt() and 0xFF)
                        val payloadStart = 2 + headerLen
                        if (payloadStart >= raw.size) return
                        val headerText = String(raw, 2, headerLen, Charsets.UTF_8)
                        if (headerText.contains("Path:audio")) {
                            audioOut.write(raw, payloadStart, raw.size - payloadStart)
                        }
                    }

                    override fun onMessage(webSocket: WebSocket, text: String) {
                        if (text.contains("Path:turn.end")) {
                            activeSockets.remove(webSocket)
                            webSocket.close(1000, "done")
                            finishSuccess(audioOut.toByteArray())
                        }
                    }

                    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                        activeSockets.remove(webSocket)
                        if (response?.code == 403) {
                            adjustClockSkewFromDateHeader(response.header("Date"))
                            finishError(ClockSkewRetryException())
                        } else {
                            finishError(IllegalStateException(t.message ?: "Edge TTS 连接失败 (${response?.code ?: 0})"))
                        }
                    }

                    override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                        activeSockets.remove(webSocket)
                        if (!finished.get()) {
                            val data = audioOut.toByteArray()
                            if (data.isNotEmpty()) finishSuccess(data)
                            else finishError(IllegalStateException("Edge TTS 连接已关闭 ($code)"))
                        }
                    }
                })
                activeSockets.add(ws)
                cont.invokeOnCancellation {
                    activeSockets.remove(ws)
                    runCatching { ws.cancel() }
                }
            }
        }

    suspend fun playMp3Bytes(mp3Bytes: ByteArray): Unit = withContext(Dispatchers.IO) {
        if (mp3Bytes.isEmpty()) return@withContext
        // 仅停止旧播放器，切勿取消 WebSocket，否则会误杀下一句的后台预取流！
        stopMediaPlayerOnly()
        val tmpFile = File(cacheDir, "utt_${System.nanoTime()}.mp3")
        tmpFile.writeBytes(mp3Bytes)
        try {
            suspendCancellableCoroutine<Unit> { cont: CancellableContinuation<Unit> ->
                val mp = MediaPlayer()
                activePlayer = mp
                val completed = AtomicBoolean(false)
                fun cleanup() {
                    if (activePlayer === mp) activePlayer = null
                    runCatching { mp.release() }
                    runCatching { tmpFile.delete() }
                }
                mp.setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                mp.setOnCompletionListener {
                    cleanup()
                    if (completed.compareAndSet(false, true) && cont.isActive) cont.resume(Unit)
                }
                mp.setOnErrorListener { _, what, extra ->
                    cleanup()
                    if (completed.compareAndSet(false, true) && cont.isActive) {
                        cont.resumeWithException(IllegalStateException("音频播放异常 ($what/$extra)"))
                    }
                    true
                }
                cont.invokeOnCancellation {
                    runCatching { mp.stop() }
                    cleanup()
                }
                try {
                    mp.setDataSource(tmpFile.absolutePath)
                    mp.prepare()
                    mp.start()
                } catch (e: Throwable) {
                    cleanup()
                    if (completed.compareAndSet(false, true) && cont.isActive) {
                        cont.resumeWithException(e)
                    }
                }
            }
        } finally {
            runCatching { tmpFile.delete() }
        }
    }

    private fun stopMediaPlayerOnly() {
        val mp = activePlayer
        activePlayer = null
        if (mp != null) {
            runCatching {
                if (mp.isPlaying) mp.stop()
                mp.release()
            }
        }
    }

    fun stopPlayback() {
        val sockets = activeSockets.toList()
        activeSockets.clear()
        sockets.forEach { runCatching { it.cancel() } }
        stopMediaPlayerOnly()
    }
}
