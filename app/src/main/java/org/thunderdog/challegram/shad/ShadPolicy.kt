@file:Suppress("unused", "MemberVisibilityCanBePrivate")

package org.thunderdog.challegram.shad

import org.drinkless.tdlib.TdApi

/**
 * Pure mapping policy from Shad server data to Telegram X / TDLib objects.
 *
 * Everything here is a deterministic function of REAL server fields (the Shad
 * `access[]` list, `getGroupAdminAccessList`, `online_time`, `join_type`).
 * Nothing invents a permission or a status: when a field is absent the result
 * denies/omits it, never assumes "allowed".
 *
 * Kept free of Android and of `ShadSlot` state so it is unit-testable on the
 * JVM (see `ShadPolicyTest`).
 */
object ShadPolicy {

    /** A Shad `Exact` online timestamp younger than this is "online now". */
    const val ONLINE_WINDOW_SECONDS = 120L

    /**
     * Maps a Shad `access[]` right list to `ChatPermissions`.
     * An EMPTY list means the server granted nothing → all rights false.
     */
    fun permissionsFrom(access: List<String>): TdApi.ChatPermissions {
        val set = access.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        val canSend = set.contains("SendMessages")
        return TdApi.ChatPermissions(
            canSend,                 // canSendBasicMessages
            canSend,                 // canSendAudios
            canSend,                 // canSendDocuments
            canSend,                 // canSendPhotos
            canSend,                 // canSendVideos
            canSend,                 // canSendVideoNotes
            canSend,                 // canSendVoiceNotes
            canSend,                 // canSendPolls
            canSend,                 // canSendOtherMessages
            canSend,                 // canAddLinkPreviews
            canSend,                 // canReactToMessages
            false,                   // canEditTag (Shad has no tag rights)
            set.contains("ChangeInfo"),
            set.contains("AddMember"),
            set.contains("PinMessages"),
            false                    // canCreateTopics (Shad has no forums)
        )
    }

    /**
     * Maps Shad's real `getGroupAdminAccessList` rights to
     * `ChatAdministratorRights`. Rights the server did not list stay false.
     */
    fun adminRightsFrom(admin: Set<String>): TdApi.ChatAdministratorRights {
        val s = admin.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        return TdApi.ChatAdministratorRights(
            /* canManageChat           */ s.contains("ChangeInfo") || s.contains("SetMemberAccess"),
            /* canChangeInfo           */ s.contains("ChangeInfo"),
            /* canPostMessages         */ false,
            /* canEditMessages         */ s.contains("EditAllMessages"),
            /* canDeleteMessages       */ s.contains("DeleteGlobalAllMessages"),
            /* canInviteUsers          */ s.contains("AddMember"),
            /* canRestrictMembers      */ s.contains("BanMember") || s.contains("SetMemberAccess"),
            /* canPinMessages          */ s.contains("PinMessages"),
            /* canManageTopics         */ false,
            /* canPromoteMembers       */ s.contains("SetAdmin"),
            /* canManageVideoChats     */ false,
            /* canPostStories          */ false,
            /* canEditStories          */ false,
            /* canDeleteStories        */ false,
            /* canManageDirectMessages */ false,
            /* canManageTags           */ false,
            /* canSendWelcomeMessages  */ false,
            /* isAnonymous             */ false
        )
    }

    /**
     * Real `ChatMemberStatus` for the signed-in account in a group/channel:
     *  - creator in the server's admin list           → `Creator`;
     *  - admin (real admin rights list non-empty)    → `Administrator`;
     *  - `SendMessages` in the explicit access list,
     *    or in the group's real default rights       → `Member`;
     *  - otherwise                                    → `Restricted` with the
     *    real permission object (never "admin").
     */
    fun supergroupStatus(
        joinType: String,
        access: List<String>,
        adminRights: Set<String>,
        defaultAccess: List<String>,
        defaultAccessKnown: Boolean
    ): TdApi.ChatMemberStatus {
        if (joinType.equals("Creator", true)) return TdApi.ChatMemberStatusCreator(false, true)
        if (joinType.equals("Admin", true) || adminRights.isNotEmpty()) {
            return TdApi.ChatMemberStatusAdministrator(false, adminRightsFrom(adminRights))
        }
        if (access.contains("SendMessages")) return TdApi.ChatMemberStatusMember(0)
        if (defaultAccessKnown && defaultAccess.contains("SendMessages")) return TdApi.ChatMemberStatusMember(0)
        return TdApi.ChatMemberStatusRestricted(true, 0, permissionsFrom(access))
    }

    /**
     * Resolves the chat's REAL `ChatPermissions`, or null when the server did
     * not state this account's rights for the chat:
     *  - explicit per-account `access[]` (when [accessKnown]) → mapped;
     *  - otherwise, for a non-user chat, the group's real default rights
     *    (when [defaultAccessKnown]) → mapped;
     *  - otherwise null (unknown; caller must not treat as "allowed").
     */
    fun resolvePermissions(
        isUserChat: Boolean,
        access: List<String>,
        accessKnown: Boolean,
        defaultAccess: List<String>,
        defaultAccessKnown: Boolean
    ): TdApi.ChatPermissions? {
        if (isUserChat) {
            // A Shad user chat carries no per-chat rights list; direct messages
            // are allowed unless the server said otherwise (private semantics).
            return permissionsFrom(listOf("SendMessages", "AddMember"))
        }
        if (accessKnown) return permissionsFrom(access)
        if (defaultAccessKnown) return permissionsFrom(defaultAccess)
        return null
    }

    /** Shad `approximate_period` → a real epoch bound for `wasOnline`. */
    fun approximateWasOnline(period: String, nowSec: Long): Int = when (period.lowercase()) {
        "recently" -> (nowSec - 60L * 60L).toInt()
        "weekago" -> (nowSec - 7L * 24L * 3600L).toInt()
        "monthago" -> (nowSec - 30L * 24L * 3600L).toInt()
        "longago" -> (nowSec - 365L * 24L * 3600L).toInt()
        else -> 0
    }

    // ------------------------------------------------------------------
    // Display identity (section 4): Shad's OWN name, never the phonebook
    // ------------------------------------------------------------------

    /**
     * The REAL display name of a Shad user, built ONLY from the fields the
     * Shad server itself returned (`first_name`, `last_name`, `username`).
     *
     * A contact / phonebook name is NEVER passed in and never substituted:
     * when the server has no name at all the result is an empty string and the
     * caller decides what (if anything) to display — nothing is fabricated.
     */
    fun displayName(firstName: String, lastName: String, username: String = ""): String {
        val full = (firstName.trim() + " " + lastName.trim()).trim()
        if (full.isNotEmpty()) return full
        val u = username.trim().trimStart('@')
        return if (u.isNotEmpty()) "@$u" else ""
    }

    // ------------------------------------------------------------------
    // Last seen / online (section 2) — from the server's own fields only
    // ------------------------------------------------------------------

    /** A Shad `Exact` online timestamp younger than this is "online now". */
    const val ONLINE_WINDOW = 120  // seconds

    /**
     * Maps the server's own `online_time` / `last_online` fields to a
     * `TdApi.UserStatus`. Honest by construction:
     *  - `Exact` + timestamp within [ONLINE_WINDOW] → `Online(expires)`;
     *  - `Exact` older than the window         → `Offline(exactTimestamp)`;
     *  - `Approximate`                          → `Recently/LastWeek/LastMonth`;
     *  - nothing at all (hidden / unknown)      → `Empty` (never invented).
     * `nowSec` is injected so the mapping is deterministic and testable.
     */
    fun userStatus(
        nowSec: Long,
        onlineTimeType: String,
        exactTimeSec: Long,
        lastOnlineSec: Long,
        approximatePeriod: String
    ): TdApi.UserStatus {
        val type = onlineTimeType.trim().lowercase()
        val exact = when {
            exactTimeSec > 0 -> exactTimeSec
            lastOnlineSec > 0 -> lastOnlineSec
            else -> 0L
        }
        if (type == "exact" && exact > 0) {
            val age = nowSec - exact
            if (age in 0..ONLINE_WINDOW) {
                return TdApi.UserStatusOnline((exact + ONLINE_WINDOW).toInt())
            }
            return TdApi.UserStatusOffline(exact.toInt())
        }
        // Approximate: the server told us only a coarse bucket. Map it to the
        // bucket TGX renders natively; never to a precise timestamp.
        if (type == "approximate" || approximatePeriod.isNotBlank()) {
            return when (approximatePeriod.trim().lowercase()) {
                "recently" -> TdApi.UserStatusRecently(true)
                "weekago" -> TdApi.UserStatusLastWeek(true)
                "monthago" -> TdApi.UserStatusLastMonth(true)
                else -> TdApi.UserStatusEmpty()
            }
        }
        // A bare `last_online` without a type is still a real offline timestamp.
        if (exact > 0) return TdApi.UserStatusOffline(exact.toInt())
        return TdApi.UserStatusEmpty()
    }

    /**
     * "Is this person online right now" derived from the same honest status:
     * ONLY an `Online` status counts. Never inferred from message activity or
     * from elapsed time since the last fetch.
     */
    fun isOnline(status: TdApi.UserStatus?): Boolean =
        status is TdApi.UserStatusOnline

    // ------------------------------------------------------------------
    // Message history paging (section 3) — pure, testable cursor logic
    // ------------------------------------------------------------------

    /**
     * The Shad `getMessages` request for one TDLib `GetChatHistory`.
     *
     * Shad's `getMessages(object_guid, sort=FromMax, limit, max_id)` returns
     * messages OLDER than `max_id`, newest-first. TDLib's contract:
     *  - `fromMessageId == 0`               → newest page (no cursor);
     *  - `fromMessageId != 0, offset == 0`  → messages strictly OLDER than the
     *                                         anchor (scroll-up paging);
     *  - `fromMessageId != 0, offset < 0`   → the anchor plus -offset newer
     *                                         ones (TGX "jump to" window);
     *  - `fromMessageId != 0, offset > 0`   → messages strictly NEWER.
     *
     * `fromServerId` is the anchor's real Shad server id (or null when the id
     * is a local/unresolved one). When a cursor is required and no server id
     * exists the result is null — the caller must answer an empty page rather
     * than fetching the wrong window.
     */
    data class HistoryRequest(
        val maxId: String,
        val limit: Int,
        /** The anchor message itself must be returned (offset < 0 case). */
        val includeAnchor: Boolean = false,
        /** Results must be filtered to ids strictly newer than the anchor. */
        val onlyNewerThanAnchor: Boolean = false
    )

    fun historyRequest(
        fromMessageId: Long,
        fromServerId: String?,
        offset: Int,
        limit: Int
    ): HistoryRequest? {
        val lim = limit.coerceIn(1, 100)
        if (fromMessageId == 0L) {
            val want = if (offset < 0) (-offset + lim).coerceAtMost(100) else lim
            return HistoryRequest(maxId = "", limit = want)
        }
        val serverId = fromServerId?.takeIf { it.isNotBlank() } ?: return null
        return when {
            offset == 0 -> HistoryRequest(maxId = serverId, limit = lim)
            offset < 0 -> HistoryRequest(
                // Older page that is only large enough to contain the anchor
                // and the newer messages TGX asked for; the caller keeps the
                // anchor + the newest -offset before it.
                maxId = serverId,
                limit = (lim + 1).coerceAtMost(100),
                includeAnchor = true
            )
            else -> HistoryRequest(
                // Shad has no "newer than id" cursor: take the newest page big
                // enough and filter to ids > anchor locally.
                maxId = "",
                limit = (offset + lim).coerceAtMost(100),
                onlyNewerThanAnchor = true
            )
        }
    }

    // ------------------------------------------------------------------
    // Digit normalization (section 5) — display/copy only
    // ------------------------------------------------------------------

    private val PERSIAN_DIGITS = '\u06F0'..'\u06F9'   // ۰..۹
    private val ARABIC_DIGITS = '\u0660'..'\u0669'    // ٠..٩

    /** True when [c] is a Persian (U+06F0..) or Arabic-Indic (U+0660..) digit. */
    fun isLocalDigit(c: Char): Boolean = c in PERSIAN_DIGITS || c in ARABIC_DIGITS

    /** ASCII 0-9 for a Persian/Arabic digit, or the char itself. */
    fun asciiDigit(c: Char): Char = when (c) {
        in PERSIAN_DIGITS -> ('0' + (c.code - '\u06F0'.code))
        in ARABIC_DIGITS -> ('0' + (c.code - '\u0660'.code))
        else -> c
    }

    /**
     * Converts every Persian / Arabic-Indic digit to its ASCII equivalent.
     * Everything else is left byte-for-byte intact so the text structure is
     * preserved. [normalizeDisplay] adds the URL/identifier protection.
     */
    fun normalizeDigits(text: String): String {
        if (text.isEmpty()) return text
        var changed = false
        val out = StringBuilder(text.length)
        for (c in text) {
            val a = asciiDigit(c)
            if (a != c) changed = true
            out.append(a)
        }
        return if (changed) out.toString() else text
    }

    /**
     * Display/copy normalization: converts Persian/Arabic digits to ASCII in
     * prose, phone numbers and codes, but leaves URL tokens (http(s)://, www.,
     * domains), e-mail addresses, @mentions, #hashtags and file paths exactly as
     * written — those are technical, not numeric prose.
     *
     * Pure function of its input: the stored string is never mutated.
     */
    fun normalizeDisplay(text: String): String {
        if (text.isEmpty() || text.none { isLocalDigit(it) }) return text
        val out = StringBuilder(text.length + 8)
        var i = 0
        while (i < text.length) {
            // A token is a maximal run of non-whitespace characters.
            var end = i
            while (end < text.length && !text[end].isWhitespace()) end++
            val token = text.substring(i, end)
            out.append(if (isProtectedToken(token)) token else normalizeDigits(token))
            // Preserve the exact whitespace that follows.
            var w = end
            while (w < text.length && text[w].isWhitespace()) w++
            if (w > end) out.append(text, end, w)
            i = w
        }
        return out.toString()
    }

    /**
     * True when a whitespace-delimited token must be left untouched by the
     * display normalizer (URL, e-mail, mention, hashtag, path).
     */
    fun isProtectedToken(token: String): Boolean {
        val t = token.trim('.', ',', ';', ':', ')', '(', '"', '\'', '«', '»', '،', '!', '?', '…')
        if (t.isEmpty()) return false
        val lower = t.lowercase()
        if (lower.startsWith("http://") || lower.startsWith("https://") || lower.startsWith("www.")) return true
        if (lower.contains("://")) return true
        if (lower.startsWith("mailto:") || lower.startsWith("tel:")) return true
        // e-mail-like: something before @ and a dotted domain after it
        val at = t.indexOf('@')
        if (at > 0) {
            val after = t.substring(at + 1)
            if (after.contains('.')) return true
        }
        if (t.startsWith("@") || t.startsWith("#")) return true
        if (t.contains('/') || t.contains('\\')) return true
        // Bare domain-like token: letters present and a dotted TLD of 2+ letters
        val parts = t.split('.')
        if (parts.size >= 2) {
            val tld = parts.last()
            if (tld.length in 2..24 && tld.all { it.isLetter() } && parts.dropLast(1).all { it.isNotEmpty() }) {
                return true
            }
        }
        return false
    }

    /**
     * Copy normalization: the ASCII-digits text the clipboard receives. Same
     * rules as [normalizeDisplay] so copied content matches what was displayed
     * (visual order of Persian numbers is already correct in the original).
     */
    fun normalizeForCopy(text: String): String = normalizeDisplay(text)

    /**
     * A copyable numeric run: a phone number or verification code that contains
     * at least one Persian/Arabic digit. Offsets are in the ORIGINAL text.
     */
    data class DigitSpan(val start: Int, val end: Int, val display: String, val copy: String)

    private fun isDigitLike(c: Char): Boolean = isLocalDigit(c) || c in '0'..'9'
    private fun isSeparator(c: Char): Boolean = c == ' ' || c == '-' || c == '.' || c == '_'
    private fun isOpenSep(c: Char): Boolean = c == '(' || c == '+' || isSeparator(c)
    private fun isCloseSep(c: Char): Boolean = c == ')' || c == '+' || isSeparator(c)

    /**
     * Finds every run that contains a local digit (a phone number, a code, or
     * two numbers separated by a dash) in [text]. Used by the long-press Copy
     * menu to offer one copy action per number/run instead of the whole text.
     */
    fun findLocalDigitSpans(text: String): List<DigitSpan> {
        if (text.isEmpty() || text.none { isLocalDigit(it) }) return emptyList()
        val out = ArrayList<DigitSpan>()
        var i = 0
        while (i < text.length) {
            if (!isLocalDigit(text[i])) { i++; continue }
            var start = i
            while (start > 0) {
                val prev = text[start - 1]
                if (isDigitLike(prev)) { start--; continue }
                if (isOpenSep(prev) && start >= 2 && isDigitLike(text[start - 2])) { start--; continue }
                break
            }
            var end = i + 1
            while (end < text.length) {
                val next = text[end]
                if (isDigitLike(next)) { end++; continue }
                if (isCloseSep(next) && end + 1 < text.length && isDigitLike(text[end + 1])) { end++; continue }
                break
            }
            val raw = text.substring(start, end)
            if (raw.any { isLocalDigit(it) }) {
                out.add(DigitSpan(start, end, raw, normalizeDigits(raw)))
            }
            i = end
        }
        return out
    }

}
