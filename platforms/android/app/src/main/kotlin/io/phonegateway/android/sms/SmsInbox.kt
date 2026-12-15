package io.phonegateway.android.sms

import android.content.Context
import android.provider.Telephony.Sms
import android.telephony.SubscriptionInfo
import io.phonegateway.android.core.LIST_BYTES
import io.phonegateway.android.core.commandError
import org.json.JSONArray
import org.json.JSONObject

internal class SmsInbox(private val context: Context) {
    fun list(count: Int, before: String?, active: List<SubscriptionInfo>): JSONObject {
        // The cursor belongs to this provider. Newer arrivals cannot shift an older page.
        val args = before?.let {
            val parts = it.split('.')
            if (parts.size != 2 || parts.any { (it.toLongOrNull() ?: -1L) < 0 })
                return commandError("INVALID_ARGUMENTS", "短信分页位置无效")
            arrayOf(parts[0], parts[0], parts[1])
        }
        val selection = if (args == null) null
            else "(${Sms.DATE} < ? OR (${Sms.DATE} = ? AND ${Sms._ID} < ?))"
        val messages = JSONArray()
        val result = JSONObject().put("messages", messages)
        // Allow for two nonnegative Longs, separator and the JSON field name.
        var bytes = result.toString().toByteArray().size + 64
        var lastDate = 0L
        var lastId = 0L
        val columns = arrayOf(Sms.ADDRESS, Sms.DATE, Sms.BODY, Sms.SUBSCRIPTION_ID, Sms._ID)
        val cursor = context.contentResolver.query(Sms.Inbox.CONTENT_URI, columns,
            selection, args,
            "${Sms.DATE} DESC, ${Sms._ID} DESC")
            ?: return commandError("INBOX_UNAVAILABLE", "无法访问系统收件箱")
        cursor.use {
            while (messages.length() < count && it.moveToNext()) {
                val id = if (it.isNull(3)) null else it.getInt(3).takeIf { n -> n >= 0 }
                val slot = active.singleOrNull { s -> s.subscriptionId == id }?.simSlotIndex
                val entry = JSONObject().put("address", it.getString(0).orEmpty())
                    .put("received_at", it.getLong(1)).put("body", it.getString(2).orEmpty())
                    .put("subscription_id", id ?: JSONObject.NULL)
                    .put("slot", slot?.takeIf { n -> n >= 0 } ?: JSONObject.NULL)
                bytes += entry.toString().toByteArray().size + if (messages.length() == 0) 0 else 1
                if (bytes > LIST_BYTES) {
                    if (messages.length() == 0)
                        return commandError("RESULT_TOO_LARGE", "单条短信过长，无法完整返回")
                    result.put("next_cursor", "$lastDate.$lastId")
                    break
                }
                messages.put(entry)
                lastDate = it.getLong(1)
                lastId = it.getLong(4)
            }
        }
        return result
    }
}
