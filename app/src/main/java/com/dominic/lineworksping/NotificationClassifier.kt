package com.dominic.lineworksping

import android.app.Notification
import android.service.notification.StatusBarNotification

/** Why a notification was considered important (or not). */
enum class PingReason { NONE, DIRECT_MESSAGE, MENTION, VIP, MAIL, MAIL_MAYBE }

const val GMAIL_PACKAGE = "com.google.android.gm"

/** Decides whether an incoming notification is important enough to ping. */
class NotificationClassifier(private val settings: SettingsStore) {

    fun classify(sbn: StatusBarNotification): PingReason {
        val extras = sbn.notification?.extras ?: return PingReason.NONE
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString() ?: bigText
        // A mail notification doesn't say who it is addressed to; mail/ping-mail.gs has checked that.
        if (sbn.packageName == GMAIL_PACKAGE) {
            val mail = parseMailPing("$text\n$bigText") ?: return PingReason.NONE
            return if (mail.loud) PingReason.MAIL else PingReason.MAIL_MAYBE
        }

        // Only MessagingStyle apps set this flag; LINE WORKS doesn't, so it stays null there.
        val isGroup = if (extras.containsKey(Notification.EXTRA_IS_GROUP_CONVERSATION)) {
            extras.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION)
        } else {
            null
        }

        if (settings.dmImportant && isDirectMessage(title, text, isGroup)) {
            return PingReason.DIRECT_MESSAGE
        }

        if (mentions(splitSender(text).first, settings.vips, requireAt = false)) return PingReason.VIP

        // MessagingStyle text has no "<sender> :" prefix to strip.
        val message = if (isGroup != null) text else splitSender(text).second + "\n" + splitSender(bigText).second
        if (settings.mentionEnabled && mentions(message, settings.keywords, settings.requireAtSymbol)) {
            return PingReason.MENTION
        }
        return PingReason.NONE
    }
}

internal data class MailPing(val sender: String, val subject: String, val loud: Boolean)

/** Reads the subject written by mail/ping-mail.gs: "[Ping!] 14:32 Kim Lee: Re: contract". */
internal fun parseMailPing(text: String): MailPing? =
    Regex("\\[Ping([!?])] \\d\\d:\\d\\d (.+?): (.*)").find(text)?.destructured
        ?.let { (level, sender, subject) -> MailPing(sender, subject, loud = level == "!") }

/** Splits LINE WORKS' "<sender> : <message>"; the sender is "" when there is no such prefix. */
internal fun splitSender(text: String): Pair<String, String> {
    val idx = text.indexOfFirst { it == ':' || it == '：' }
    return if (idx > 0) text.substring(0, idx).trim() to text.substring(idx + 1).trim() else "" to text
}

/**
 * LINE WORKS titles are "[Message] <conversation>". In a 1:1 chat the conversation is named
 * after the sender, in a group it isn't. System/bot notices have no sender, so never match.
 */
internal fun isDirectMessage(title: String, text: String, isGroup: Boolean?): Boolean {
    if (isGroup != null) return !isGroup
    val sender = splitSender(text).first
    val conversation = title.replace(Regex("^\\s*\\[[^\\]]*\\]\\s*"), "").trim()
    return sender.isNotBlank() && conversation.equals(sender, ignoreCase = true)
}

/**
 * Whole-word match, so "Dom" doesn't match "freedom" or "domain". Only Latin letters and digits
 * end the word: Korean and Japanese attach endings directly to a name ("Dom님", "Domさん").
 */
internal fun mentions(message: String, keywords: List<String>, requireAt: Boolean): Boolean =
    keywords.any { kw ->
        val word = (if (requireAt) "@" else "") + Regex.escape(kw)
        Regex("(?<![\\p{L}\\p{N}])$word(?![A-Za-z\\u00C0-\\u024F\\p{N}])", RegexOption.IGNORE_CASE)
            .containsMatchIn(message)
    }
