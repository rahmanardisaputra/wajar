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
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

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

    private const val MAX_CHATS = 100
    private const val MAX_MSGS_PER_CHAT = 100
    private const val HISTORY_FILENAME = "wa_history.json"

    private val threads = ConcurrentHashMap<String, ChatThread>()
    private val timeFmt = SimpleDateFormat("HH:mm", Locale.getDefault())
    private val ioExecutor = Executors.newSingleThreadExecutor()

    @Volatile
    private var historyFile: File? = null
    @Volatile
    private var initialized = false
    @Volatile
    private var saveScheduled = false

    @Volatile
    private var onNewMessageListener: ((key: String, name: String, preview: String) -> Unit)? = null

    private val _chatCount = MutableStateFlow(0)
    val chatCount = _chatCount.asStateFlow()

    private val _listenerConnected = MutableStateFlow(false)
    val listenerConnected = _listenerConnected.asStateFlow()

    fun setOnNewMessageListener(listener: ((key: String, name: String, preview: String) -> Unit)?) {
        onNewMessageListener = listener
    }

    fun setListenerConnected(connected: Boolean) {
        _listenerConnected.value = connected
    }

    fun init(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            historyFile = File(context.applicationContext.filesDir, HISTORY_FILENAME)
            loadFromDiskLocked()
            initialized = true
        }
    }

    private fun loadFromDiskLocked() {
        val file = historyFile ?: return
        if (!file.exists()) return
        try {
            val root = JSONObject(file.readText(Charsets.UTF_8))
            val arr = root.optJSONArray("threads") ?: return
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val key = obj.optString("key", "").trim()
                if (key.isEmpty()) continue
                val msgs = mutableListOf<ChatMsg>()
                val mArr = obj.optJSONArray("messages")
                if (mArr != null) {
                    for (j in 0 until mArr.length()) {
                        val m = mArr.optJSONObject(j) ?: continue
                        msgs.add(
                            ChatMsg(
                                fromMe = m.optBoolean("fromMe", false),
                                sender = m.optString("sender", ""),
                                text = m.optString("text", ""),
                                timeStr = m.optString("timeStr", ""),
                                ts = m.optLong("ts", 0L)
                            )
                        )
                    }
                }
                var loadedName = obj.optString("name", key).trim()
                if (isSelfName(loadedName, null)) {
                    val otherSender = msgs.lastOrNull { !it.fromMe && !isSelfName(it.sender, null) }?.sender
                    if (!otherSender.isNullOrEmpty()) {
                        loadedName = otherSender
                    } else if (msgs.none { !it.fromMe }) {
                        continue
                    }
                }
                threads[key] = ChatThread(
                    key = key,
                    name = loadedName,
                    isGroup = obj.optBoolean("isGroup", false),
                    lastMsg = obj.optString("lastMsg", ""),
                    lastTs = obj.optLong("lastTs", 0L),
                    unread = obj.optInt("unread", 0),
                    messages = msgs,
                    replyAction = null,
                    remoteInputs = null
                )
            }
            _chatCount.value = threads.size
            BridgeService.addLog("Riwayat lokal dimuat: ${threads.size} chat")
        } catch (e: Exception) {
            BridgeService.addLog("Gagal baca riwayat: ${e.message}")
        }
    }

    private fun scheduleSave() {
        if (historyFile == null || saveScheduled) return
        saveScheduled = true
        ioExecutor.execute {
            try {
                Thread.sleep(600)
            } catch (_: InterruptedException) {
            }
            saveScheduled = false
            saveSnapshotNow()
        }
    }

    private fun saveSnapshotNow() {
        val file = historyFile ?: return
        val jsonStr = synchronized(this) {
            val arr = JSONArray()
            for (t in threads.values.sortedByDescending { it.lastTs }.take(MAX_CHATS)) {
                val obj = JSONObject()
                obj.put("key", t.key)
                obj.put("name", t.name)
                obj.put("isGroup", t.isGroup)
                obj.put("lastMsg", t.lastMsg)
                obj.put("lastTs", t.lastTs)
                obj.put("unread", t.unread)
                val mArr = JSONArray()
                for (m in t.messages.takeLast(MAX_MSGS_PER_CHAT)) {
                    val mo = JSONObject()
                    mo.put("fromMe", m.fromMe)
                    mo.put("sender", m.sender)
                    mo.put("text", m.text)
                    mo.put("timeStr", m.timeStr)
                    mo.put("ts", m.ts)
                    mArr.put(mo)
                }
                obj.put("messages", mArr)
                arr.put(obj)
            }
            JSONObject().put("threads", arr).toString()
        }
        try {
            val tmp = File(file.parentFile, "$HISTORY_FILENAME.tmp")
            tmp.writeText(jsonStr, Charsets.UTF_8)
            tmp.renameTo(file)
        } catch (e: Exception) {
            BridgeService.addLog("Gagal simpan riwayat: ${e.message}")
        }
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

    private fun isSelfName(name: String?, selfUserName: String?): Boolean {
        val n = name?.trim().orEmpty()
        if (n.isEmpty()) return true
        if (n.equals("You", ignoreCase = true) ||
            n.equals("Anda", ignoreCase = true) ||
            n.equals("Saya", ignoreCase = true) ||
            n.equals("Me", ignoreCase = true)
        ) return true
        val self = selfUserName?.trim().orEmpty()
        if (self.isNotEmpty() && n.equals(self, ignoreCase = true)) return true
        return false
    }

    private fun formatLastPreview(msg: ChatMsg, isGroup: Boolean): String {
        return when {
            msg.fromMe -> sanitize("Anda: ${msg.text}", 55)
            isGroup && msg.sender.isNotEmpty() -> sanitize("${msg.sender}: ${msg.text}", 55)
            else -> sanitize(msg.text, 55)
        }
    }

    fun onNotificationPosted(sbn: StatusBarNotification, notifyPush: Boolean = true) {
        val pkg = sbn.packageName
        if (pkg != "com.whatsapp" && pkg != "com.whatsapp.w4b") return

        val notif = sbn.notification ?: return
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
        if (foundAction == null && messagingStyle == null) return

        val extras = notif.extras
        val rawTitle = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val rawText = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        if (rawTitle.isEmpty() && messagingStyle == null) return

        val selfUserName = messagingStyle?.user?.name?.toString()?.trim()
        val selfUserKey = messagingStyle?.user?.key

        val isGroup = messagingStyle?.isGroupConversation == true || rawTitle.contains(":")

        val otherSenderFromMsgs = messagingStyle?.messages?.lastOrNull { m ->
            val p = m.person
            if (p == null) false
            else if (selfUserKey != null && p.key == selfUserKey) false
            else !isSelfName(p.name?.toString(), selfUserName)
        }?.person?.name?.toString()?.trim()

        val rawTitleCandidate = if (rawTitle.contains(":")) rawTitle.substringBefore(":").trim() else rawTitle
        val extraConvTitle = extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString()?.trim()

        val convTitle = messagingStyle?.conversationTitle?.toString()?.trim()
            ?.takeIf { !isSelfName(it, selfUserName) }
            ?: extraConvTitle?.takeIf { !isSelfName(it, selfUserName) }
            ?: otherSenderFromMsgs?.takeIf { !isSelfName(it, selfUserName) }
            ?: rawTitleCandidate.takeIf { !isSelfName(it, selfUserName) }
            ?: ""

        val tagPart = sbn.tag?.trim()?.takeIf { it.isNotEmpty() }
        val keySeed = tagPart ?: convTitle.takeIf { it.isNotEmpty() } ?: return
        val stableKey = sanitize("${pkg}_$keySeed", 80).replace(" ", "_")

        val existingName = synchronized(this) { threads[stableKey]?.name }
        val resolvedTitle = when {
            convTitle.isNotEmpty() -> sanitize(convTitle, 36)
            !existingName.isNullOrEmpty() && !isSelfName(existingName, selfUserName) -> existingName
            else -> return
        }

        val nowMs = System.currentTimeMillis()
        val incomingMsgs = mutableListOf<ChatMsg>()

        if (messagingStyle != null && messagingStyle.messages.isNotEmpty()) {
            for (m in messagingStyle.messages) {
                val txt = sanitize(m.text?.toString(), 300)
                if (txt.isEmpty()) continue
                val person = m.person
                val rawSender = person?.name?.toString()?.trim().orEmpty()
                val fromMe = (person == null) ||
                    (selfUserKey != null && person.key == selfUserKey) ||
                    isSelfName(rawSender, selfUserName)
                val senderName = if (fromMe) "Saya" else sanitize(rawSender.ifEmpty { resolvedTitle }, 36)
                val ts = if (m.timestamp > 0) m.timestamp else nowMs
                incomingMsgs.add(
                    ChatMsg(
                        fromMe = fromMe,
                        sender = senderName,
                        text = txt,
                        timeStr = fmtTime(ts),
                        ts = ts
                    )
                )
            }
        } else if (rawText.isNotEmpty()) {
            val fromMe = isSelfName(rawTitle, selfUserName)
            val sender = when {
                fromMe -> "Saya"
                rawTitle.contains(":") -> sanitize(rawTitle.substringAfter(":").trim(), 36)
                else -> resolvedTitle
            }
            incomingMsgs.add(
                ChatMsg(
                    fromMe = fromMe,
                    sender = sender,
                    text = sanitize(rawText, 300),
                    timeStr = fmtTime(sbn.postTime),
                    ts = if (sbn.postTime > 0) sbn.postTime else nowMs
                )
            )
        }

        if (incomingMsgs.isEmpty()) return

        var addedAny = false
        var addedIncoming = 0
        var latestPreview = ""
        var finalThreadName = resolvedTitle

        synchronized(this) {
            val thread = threads.getOrPut(stableKey) {
                ChatThread(
                    key = stableKey,
                    name = resolvedTitle,
                    isGroup = isGroup,
                    lastMsg = "",
                    lastTs = 0L,
                    unread = 0,
                    messages = mutableListOf(),
                    replyAction = foundAction,
                    remoteInputs = foundInputs
                )
            }

            if (convTitle.isNotEmpty() && !isSelfName(convTitle, selfUserName)) {
                thread.name = sanitize(convTitle, 36)
            }
            if (messagingStyle != null) {
                thread.isGroup = messagingStyle.isGroupConversation
            } else if (isGroup) {
                thread.isGroup = true
            }
            finalThreadName = thread.name

            if (foundAction != null && foundInputs != null) {
                thread.replyAction = foundAction
                thread.remoteInputs = foundInputs
            }

            for (im in incomingMsgs) {
                val exists = thread.messages.any { old ->
                    if (im.fromMe) {
                        old.fromMe && old.text == im.text && kotlin.math.abs(old.ts - im.ts) < 15000L
                    } else {
                        !old.fromMe && old.sender == im.sender && old.text == im.text &&
                            (old.ts == im.ts || kotlin.math.abs(old.ts - im.ts) < 1000L)
                    }
                }
                if (!exists) {
                    thread.messages.add(im)
                    addedAny = true
                    if (!im.fromMe) {
                        addedIncoming++
                        latestPreview = sanitize(im.text, 40)
                    }
                }
            }

            if (thread.messages.size > MAX_MSGS_PER_CHAT) {
                val drop = thread.messages.size - MAX_MSGS_PER_CHAT
                repeat(drop) { thread.messages.removeAt(0) }
            }

            val newest = thread.messages.lastOrNull()
            if (newest != null) {
                thread.lastMsg = formatLastPreview(newest, thread.isGroup)
                thread.lastTs = newest.ts
            }
            if (addedIncoming > 0) {
                thread.unread += addedIncoming
            }

            if (threads.size > MAX_CHATS) {
                val oldestKey = threads.values.minByOrNull { it.lastTs }?.key
                if (oldestKey != null) threads.remove(oldestKey)
            }
            _chatCount.value = threads.size
        }

        if (addedAny) {
            scheduleSave()
        }
        if (addedIncoming > 0) {
            BridgeService.addLog("WA masuk: $finalThreadName")
            if (notifyPush) {
                onNewMessageListener?.invoke(stableKey, finalThreadName, latestPreview)
            }
        }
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
        var clearedUnread = false
        val result = synchronized(this) {
            val thread = threads[key] ?: return "OK|0|0|0"
            if (offset == 0 && thread.unread > 0) {
                thread.unread = 0
                clearedUnread = true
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
            lines.joinToString("\n")
        }
        if (clearedUnread) scheduleSave()
        return result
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
                thread.lastMsg = sanitize("Anda: $cleanText", 55)
                thread.lastTs = now
                thread.unread = 0
            }
            scheduleSave()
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
        ioExecutor.execute {
            try { historyFile?.delete() } catch (_: Exception) {}
        }
        BridgeService.addLog("Semua riwayat lokal dihapus")
    }
}
