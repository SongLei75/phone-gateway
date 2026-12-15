package io.phonegateway.android.telephony

import android.content.Context
import android.se.omapi.SEService
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit

/** GSMA ES10c over Android OMAPI. Does not access another app or bypass ARA-M rules. */
internal class EuiccCard(private val context: Context, private val slot: Int) {
    data class Profile(val iccid: String, val label: String, val enabled: Boolean)

    private val isdrAid = byteArrayOf(
        0xA0.toByte(), 0, 0, 0x05, 0x59, 0x10, 0x10,
        0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(),
        0x89.toByte(), 0, 0, 1, 0
    )

    // SIM management and the read-only slot overview must not open concurrent channels.
    private fun <T> withChannel(preview: Boolean = false, block: (android.se.omapi.Channel) -> T): T =
        synchronized(channelLock) { useChannel(preview, block) }

    private fun <T> useChannel(preview: Boolean, block: (android.se.omapi.Channel) -> T): T {
        val latch = CountDownLatch(1)
        val service = SEService(context, Executor { it.run() }, SEService.OnConnectedListener {
            latch.countDown()
        })
        try {
            check(latch.await(if (preview) 1 else 7, TimeUnit.SECONDS) && service.isConnected) {
                "Android OMAPI 服务未连接"
            }
            val reader = service.readers.firstOrNull {
                it.name.equals("SIM${slot + 1}", ignoreCase = true)
            } ?: error("卡槽 $slot 没有 OMAPI UICC 读卡器")
            check(reader.isSecureElementPresent) { "卡槽 $slot 无可访问的安全芯片" }
            // Following a profile switch, Android may briefly refresh its ARA-M access
            // rules. Retry only opening the channel, never executing an APDU command.
            var opened: Pair<android.se.omapi.Session, android.se.omapi.Channel>? = null
            val attempts = if (preview) 1 else 3
            for (attempt in 1..attempts) {
                try {
                    val session = reader.openSession()
                    try {
                        val channel = session.openLogicalChannel(isdrAid)
                        if (channel != null) {
                            opened = session to channel
                            break
                        }
                    } finally {
                        if (opened == null) session.close()
                    }
                } catch (e: SecurityException) {
                    if (attempt == attempts) throw e
                }
                if (attempt < attempts) Thread.sleep(1200)
            }
            val (session, channel) = opened
                ?: error("无法打开 ISD-R 通道；请检查卡片授权或等待访问规则刷新")
            try {
                return block(channel)
            } finally {
                channel.close()
                session.close()
            }
        } catch (e: SecurityException) {
            throw SecurityException("Android 拒绝 eUICC 访问：可能是证书未获授权或切卡后访问规则仍在刷新", e)
        } finally {
            service.shutdown()
        }
    }

    private fun exchange(channel: android.se.omapi.Channel, data: ByteArray): ByteArray {
        require(data.size <= 255) { "APDU 数据超长" }
        val command = byteArrayOf(0x80.toByte(), 0xE2.toByte(), 0x91.toByte(), 0, data.size.toByte()) + data
        val output = ByteArrayOutputStream()
        var response = channel.transmit(command)
        var round = 0
        while (true) {
            check(response.size >= 2) { "卡片返回不完整" }
            val sw1 = response[response.size - 2].toInt() and 0xff
            val sw2 = response[response.size - 1].toInt() and 0xff
            val length = response.size - 2
            check(length <= 16384 - output.size()) { "卡片返回超长" }
            output.write(response, 0, length)
            if (sw1 == 0x61 && round++ < 40) {
                response = channel.transmit(byteArrayOf(0, 0xC0.toByte(), 0, 0, sw2.toByte()))
                continue
            }
            check(sw1 == 0x90 && sw2 == 0 || sw1 == 0x91 && sw2 == 0) {
                "卡片拒绝指令：SW=${"%02X%02X".format(sw1, sw2)}"
            }
            return output.toByteArray()
        }
    }

    private data class Tlv(val tag: Int, val value: ByteArray)

    private fun decodeTlv(bytes: ByteArray): List<Tlv> {
        val result = ArrayList<Tlv>()
        var position = 0
        while (position < bytes.size) {
            var tag = bytes[position++].toInt() and 0xff
            if (tag and 0x1F == 0x1F) {
                var count = 0
                do {
                    check(position < bytes.size && ++count <= 3) { "TLV 标签错误" }
                    val b = bytes[position++].toInt() and 0xff
                    tag = (tag shl 8) or b
                } while (b and 0x80 != 0)
            }
            check(position < bytes.size) { "TLV 长度缺失" }
            val lenByte = bytes[position++].toInt() and 0xff
            val length = if (lenByte and 0x80 == 0) lenByte else {
                val bytesCount = lenByte and 0x7f
                check(bytesCount in 1..2 && position + bytesCount <= bytes.size) { "TLV 长度无效" }
                var size = 0
                repeat(bytesCount) { size = (size shl 8) or (bytes[position++].toInt() and 0xff) }
                size
            }
            check(length <= bytes.size - position) { "TLV 数据不完整" }
            result += Tlv(tag, bytes.copyOfRange(position, position + length))
            position += length
        }
        return result
    }

    private fun findAll(tree: ByteArray, tag: Int, depth: Int = 0): List<Tlv> {
        if (depth > 5) return emptyList()
        return decodeTlv(tree).flatMap {
            if (it.tag == tag) listOf(it)
            else if (it.tag in listOf(0xBF2D, 0xA0)) findAll(it.value, tag, depth + 1)
            else emptyList()
        }
    }

    private fun decodeIccid(bcd: ByteArray): String = buildString {
        for (byte in bcd) {
            val low = byte.toInt() and 0x0f
            val high = (byte.toInt() ushr 4) and 0x0f
            if (low < 10) append(low)
            if (high < 10) append(high)
        }
    }

    private fun encodeIccid(digits: String): ByteArray {
        require(digits.length in 18..22 && digits.all(Char::isDigit)) { "ICCID 格式无效" }
        val padded = if (digits.length % 2 == 0) digits else "${digits}F"
        return ByteArray(padded.length / 2) {
            val low = padded[it * 2].digitToInt(16)
            val high = padded[it * 2 + 1].digitToInt(16)
            ((high shl 4) or low).toByte()
        }
    }

    private fun tlv(tag: Int, value: ByteArray): ByteArray {
        val encodedTag = if (tag <= 0xff) byteArrayOf(tag.toByte())
            else byteArrayOf((tag ushr 8).toByte(), tag.toByte())
        val encodedSize = when {
            value.size < 128 -> byteArrayOf(value.size.toByte())
            value.size <= 255 -> byteArrayOf(0x81.toByte(), value.size.toByte())
            else -> byteArrayOf(0x82.toByte(), (value.size ushr 8).toByte(), value.size.toByte())
        }
        return encodedTag + encodedSize + value
    }

    fun profiles(): List<Profile> = withChannel(block = ::getProfilesOnChannel)

    /** Optional metadata. Ordinary SIMs need not provide an accessible ISD-R channel. */
    fun preview(): List<Profile>? = try {
        withChannel(preview = true, block = ::getProfilesOnChannel)
    } catch (e: InterruptedException) {
        throw e
    } catch (_: Exception) {
        null
    }

    fun switchProfile(iccid: String): String = withChannel { channel ->
        val before = getProfilesOnChannel(channel)
        val target = before.firstOrNull { it.iccid == iccid } ?: error("卡内不存在指定 ICCID")
        if (target.enabled) return@withChannel "该配置已经启用：${target.label}"
        val selector = tlv(0xA0, tlv(0x5A, encodeIccid(iccid)))
        val payload = tlv(0xBF31, selector + tlv(0x81, byteArrayOf(0xFF.toByte())))
        val reply = exchange(channel, payload)
        val result = decodeTlv(reply).firstOrNull { it.tag == 0xBF31 }
            ?.let { decodeTlv(it.value).firstOrNull { item -> item.tag == 0x80 } }
            ?.value?.firstOrNull()?.toInt()?.and(0xff)
        check(result == 0) { "eUICC 切换失败，结果码：${result ?: "缺失"}" }
        // This may invalidate the channel if the baseband/card refreshes. Do not report
        // network activation based only on ES10c's successful acknowledgement.
        val profileConfirmed = runCatching {
            getProfilesOnChannel(channel).any { it.iccid == iccid && it.enabled }
        }.getOrDefault(false)
        if (profileConfirmed) {
            "eUICC 配置 ${target.label} 已报告启用；仍需确认移动网络重新注册"
        } else {
            "eUICC 已受理启用 ${target.label} 的请求；配置状态尚未确认，请重新查询"
        }
    }

    private fun getProfilesOnChannel(channel: android.se.omapi.Channel): List<Profile> {
        val reply = exchange(channel, byteArrayOf(0xBF.toByte(), 0x2D, 0))
        return findAll(reply, 0xE3).mapNotNull { node ->
            val values = decodeTlv(node.value).associateBy(Tlv::tag)
            val id = values[0x5A]?.value?.let(::decodeIccid).orEmpty()
            if (id.isBlank()) null else Profile(
                id,
                listOf(0x90, 0x92, 0x91).firstNotNullOfOrNull {
                    values[it]?.value?.toString(Charsets.UTF_8)?.trim()?.takeIf(String::isNotBlank)
                } ?: id,
                values[0x9F70]?.value?.firstOrNull()?.toInt() == 1
            )
        }
    }

    private companion object {
        val channelLock = Any()
    }
}
