package com.woka.wabt

import android.app.Notification
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

object WaNotificationStore {

    data class ChatMsg(
        val fromMe: Boolean,
        val sender: String,
        val text: String,
        val timeStr: String,
        val ts: Long
    )

    data class ChatThread(
        val key: String,
        var name: String,
        var isGroup: Boolean,
        var lastMsg: String,
        var lastTs: Long,
        var unread: Int,
        val messages: MutableList<ChatMsg>,
        var replyAction: Notification.Action?,
        var remoteInputs: Array<RemoteInput>?
    )

    private const val MAX_CHATS = 60
    private const val MAX_MSGS_PER_CHAT = 40

    private val threads = ConcurrentHashMap<String, ChatThread>()
    private val timeFmt = SimpleDateFormat("HH:mm", Locale.getDefault())

    private val _chatCount = MutableStateFlow(0)
    val chatCount = _chatCount.asStateFlow()

    private val _listenerConnected = MutableStateFlow(false)
    val listenerConnected = _listenerConnected.asStateFlow()

    fun setListenerConnected(connected: Boolean) {
        _listenerConnected.value = connected
    }

    fun sanitize(str: String?, maxLen: Int = 300): String {
        if (str.isNullOrEmpty()) return ""
        val clean = str.replace("|", "/").replace(Regex("[\r\n]+"), " ").trim()
        return if (clean.length > maxLen) clean.substring(0, maxLen - 3) + "..." else clean
    }

    private fun fmtTime(tsMs: Long): String {
        synchronized(timeFmt) {
            return timeFmt.format(Date(if (tsMs > 0) tsMs else System.currentTimeMillis()))
        }
    }

    fun onNotificationPosted(sbn: StatusBarNotification) {
        val pkg = sbn.packageName
        if (pkg != "com.whatsapp" && pkg != "com.whatsapp.w4b") return

        val notif = sbn.notification ?: return
        // Abaikan notifikasi ringkasan / group summary atau status sistem tanpa aksi balas
        if ((notif.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return

        var foundAction: Notification.Action? = null
        var foundInputs: Array<RemoteInput>? = null
        notif.actions?.forEach { act ->
            val inputs = act.remoteInputs
            if (inputs != null && inputs.isNotEmpty() && foundAction == null) {
                foundAction = act
                foundInputs = inputs
            }
        }

        val messagingStyle = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notif)
        // Hanya proses notifikasi chat asli (punya tombol Reply atau MessagingStyle)
        if (foundAction == null && messagingStyle == null) return

        val extras = notif.extras
        val rawTitle = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val rawText = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        if (rawTitle.isEmpty() && messagingStyle == null) return

        val isGroup = messagingStyle?.isGroupConversation == true || rawTitle.contains(":")
        val convTitle = messagingStyle?.conversationTitle?.toString()?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: if (rawTitle.contains(":")) rawTitle.substringBefore(":").trim() else rawTitle

        if (convTitle.isEmpty()) return

        // Kunci stabil per percakapan (berdasarkan package + tag/id atau judul percakapan)
        val stableKey = sanitize("${pkg}_${sbn.tag ?: convTitle}", 80)
            .replace(" ", "_")

        val nowMs = System.currentTimeMillis()
        val incomingMsgs = mutableListOf<ChatMsg>()

        if (messagingStyle != null && messagingStyle.messages.isNotEmpty()) {
            for (m in messagingStyle.messages) {
                val txt = sanitize(m.text?.toString(), 300)
                if (txt.isEmpty()) continue
                val senderName = sanitize(m.person?.name?.toString() ?: convTitle, 36)
                val ts = if (m.timestamp > 0) m.timestamp else nowMs
                val fromMe = senderName.equals("You", ignoreCase = true) ||
                    senderName.equals("Anda", ignoreCase = true) ||
                    senderName.equals("Saya", ignoreCase = true)
                incomingMsgs.add(
                    ChatMsg(
                        fromMe = fromMe,
                        sender = if (fromMe) "Saya" else senderName,
                        text = txt,
                        timeStr = fmtTime(ts),
                        ts = ts
                    )
                )
            }
        } else if (rawText.isNotEmpty()) {
            val sender = if (rawTitle.contains(":")) {
                sanitize(rawTitle.substringAfter(":").trim(), 36)
            } else {
                sanitize(convTitle, 36)
            }
            incomingMsgs.add(
                ChatMsg(
                    fromMe = false,
                    sender = sender,
                    text = sanitize(rawText, 300),
                    timeStr = fmtTime(sbn.postTime),
                    ts = if (sbn.postTime > 0) sbn.postTime else nowMs
                )
            )
        }

        if (incomingMsgs.isEmpty()) return

        synchronized(this) {
            val thread = threads.getOrPut(stableKey) {
                ChatThread(
                    key = stableKey,
                    name = sanitize(convTitle, 36),
                    isGroup = isGroup,
                    lastMsg = "",
                    lastTs = 0L,
                    unread = 0,
                    messages = mutableListOf(),
                    replyAction = foundAction,
                    remoteInputs = foundInputs
                )
            }

            thread.name = sanitize(convTitle, 36)
            thread.isGroup = isGroup
            if (foundAction != null && foundInputs != null) {
                thread.replyAction = foundAction
                thread.remoteInputs = foundInputs
            }

            var addedNew = 0
            for (im in incomingMsgs) {
                val exists = thread.messages.any { old ->
                    old.sender == im.sender && old.text == im.text && kotlin.math.abs(old.ts - im.ts) < 5000L
                }
                if (!exists) {
                    thread.messages.add(im)
                    if (!im.fromMe) addedNew++
                }
            }

            if (thread.messages.size > MAX_MSGS_PER_CHAT) {
                val drop = thread.messages.size - MAX_MSGS_PER_CHAT
                repeat(drop) { thread.messages.removeAt(0) }
            }

            val newest = thread.messages.lastOrNull()
            if (newest != null) {
                thread.lastMsg = sanitize(newest.text, 55)
                thread.lastTs = newest.ts
            }
            if (addedNew > 0) {
                thread.unread += addedNew
            }

            if (threads.size > MAX_CHATS) {
                val oldestKey = threads.values.minByOrNull { it.lastTs }?.key
                if (oldestKey != null) threads.remove(oldestKey)
            }
            _chatCount.value = threads.size
        }

        BridgeService.addLog("WA masuk: ${sanitize(convTitle, 24)}")
    }

    fun getChatsPage(tab: String, page: Int, limit: Int): String {
        synchronized(this) {
            val all = threads.values.toList()
            var privUnread = 0
            var grpUnread = 0
            for (t in all) {
                if (t.isGroup) grpUnread += t.unread else privUnread += t.unread
            }

            val filtered = when (tab.lowercase()) {
                "group" -> all.filter { it.isGroup }
                "chat" -> all.filter { !it.isGroup }
                else -> all
            }.sortedByDescending { it.lastTs }

            val safeLimit = limit.coerceIn(1, 20)
            val totalPages = maxOf(1, (filtered.size + safeLimit - 1) / safeLimit)
            val safePage = page.coerceIn(1, totalPages)
            val start = (safePage - 1) * safeLimit
            val slice = filtered.drop(start).take(safeLimit)

            val lines = mutableListOf("OK|${slice.size}|$safePage|$totalPages|$privUnread|$grpUnread")
            for (t in slice) {
                val canReply = if (t.replyAction != null && t.remoteInputs != null) "1" else "0"
                lines.add("${t.key}|${sanitize(t.name, 30)}|${fmtTime(t.lastTs)}|${sanitize(t.lastMsg, 40)}|${t.unread}|$canReply")
            }
            return lines.joinToString("\n")
        }
    }

    fun getMessagesPage(key: String, limit: Int, offset: Int): String {
        synchronized(this) {
            val thread = threads[key] ?: return "OK|0|0|0"
            if (offset == 0) {
                thread.unread = 0
            }
            val safeLimit = limit.coerceIn(1, 20)
            val safeOffset = maxOf(0, offset)
            val all = thread.messages
            val end = maxOf(0, all.size - safeOffset)
            val start = maxOf(0, end - safeLimit)
            val slice = all.subList(start, end)
            val hasMore = if (start > 0) "1" else "0"
            val canReply = if (thread.replyAction != null && thread.remoteInputs != null) "1" else "0"

            val lines = mutableListOf("OK|${slice.size}|$hasMore|$canReply")
            for (m in slice) {
                val meFlag = if (m.fromMe) "1" else "0"
                lines.add("$meFlag|${sanitize(m.sender, 30)}|${m.timeStr}|${sanitize(m.text, 300)}")
            }
            return lines.joinToString("\n")
        }
    }

    fun sendReply(context: Context, key: String, text: String): String {
        val cleanText = text.trim()
        if (cleanText.isEmpty()) return "ERR|Pesan kosong"

        val thread: ChatThread
        val action: Notification.Action
        val inputs: Array<RemoteInput>
        synchronized(this) {
            thread = threads[key] ?: return "ERR|Chat tidak ditemukan"
            action = thread.replyAction ?: return "ERR|Notif chat ditutup di Android. Tunggu pesan baru."
            inputs = thread.remoteInputs ?: return "ERR|Chat ini tidak mendukung balas cepat."
        }

        return try {
            val intent = Intent()
            val bundle = Bundle()
            for (ri in inputs) {
                bundle.putCharSequence(ri.resultKey, cleanText)
            }
            RemoteInput.addResultsToIntent(inputs, intent, bundle)
            action.actionIntent.send(context, 0, intent)

            synchronized(this) {
                val now = System.currentTimeMillis()
                thread.messages.add(
                    ChatMsg(
                        fromMe = true,
                        sender = "Saya",
                        text = sanitize(cleanText, 300),
                        timeStr = fmtTime(now),
                        ts = now
                    )
                )
                if (thread.messages.size > MAX_MSGS_PER_CHAT) {
                    thread.messages.removeAt(0)
                }
                thread.lastMsg = sanitize(cleanText, 55)
                thread.lastTs = now
                thread.unread = 0
            }
            BridgeService.addLog("Balas ke ${thread.name}: OK")
            "OK|Terkirim"
        } catch (e: Exception) {
            synchronized(this) {
                thread.replyAction = null
                thread.remoteInputs = null
            }
            BridgeService.addLog("Gagal balas (${thread.name}): ${e.message}")
            "ERR|Notif WA sudah kedaluwarsa di Android"
        }
    }

    fun clearAll() {
        synchronized(this) {
            threads.clear()
            _chatCount.value = 0
        }
    }
}
