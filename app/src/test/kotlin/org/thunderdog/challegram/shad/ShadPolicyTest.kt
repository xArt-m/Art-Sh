package org.thunderdog.challegram.shad

import org.drinkless.tdlib.TdApi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests for the honest Shad→Telegram X mapping policy.
 *
 * Every scenario comes from the real-connection audit: a member who MAY send,
 * a read-only group, a channel, a group whose rights the server omitted, and a
 * private chat that must not inherit group-only permissions.
 */
class ShadPolicyTest {

    // ---------------- permissions mapping ----------------

    @Test
    fun sendRightMember_getsFullSendRights() {
        val p = ShadPolicy.permissionsFrom(listOf("SendMessages", "ViewMessages"))
        assertTrue(p.canSendBasicMessages)
        assertTrue(p.canSendPhotos)
        assertTrue(p.canSendVideos)
        assertFalse("ChangeInfo was not granted", p.canChangeInfo)
        assertFalse("AddMember was not granted", p.canInviteUsers)
        assertFalse("PinMessages was not granted", p.canPinMessages)
    }

    @Test
    fun readOnlyGroup_noSendRights() {
        val p = ShadPolicy.permissionsFrom(listOf("ViewMessages"))
        assertFalse(p.canSendBasicMessages)
        assertFalse(p.canSendPhotos)
        assertFalse(p.canSendOtherMessages)
    }

    @Test
    fun emptyAccessList_failsClosed() {
        val p = ShadPolicy.permissionsFrom(emptyList())
        assertFalse(p.canSendBasicMessages)
        assertFalse(p.canChangeInfo)
        assertFalse(p.canPinMessages)
    }

    @Test
    fun adminSpecificRights_mapToTheirOwnFields() {
        val p = ShadPolicy.permissionsFrom(
            listOf("SendMessages", "ChangeInfo", "AddMember", "PinMessages")
        )
        assertTrue(p.canSendBasicMessages)
        assertTrue(p.canChangeInfo)
        assertTrue(p.canInviteUsers)
        assertTrue(p.canPinMessages)
    }

    // ---------------- admin rights mapping ----------------

    @Test
    fun adminRights_onlyWhatTheServerListed() {
        val r = ShadPolicy.adminRightsFrom(setOf("PinMessages", "BanMember"))
        assertTrue(r.canPinMessages)
        assertTrue(r.canRestrictMembers)
        assertFalse(r.canChangeInfo)
        assertFalse(r.canInviteUsers)
        assertFalse(r.canPromoteMembers)
        assertFalse(r.canEditMessages)
        assertFalse(r.canDeleteMessages)
    }

    @Test
    fun adminRights_emptyServerList_isAllFalse() {
        val r = ShadPolicy.adminRightsFrom(emptySet())
        assertFalse(r.canManageChat)
        assertFalse(r.canChangeInfo)
        assertFalse(r.canPinMessages)
        assertFalse(r.canPromoteMembers)
    }

    // ---------------- member status ----------------

    @Test
    fun normalMemberWithSendRight_isMember() {
        val st = ShadPolicy.supergroupStatus(
            joinType = "Member",
            access = listOf("SendMessages"),
            adminRights = emptySet(),
            defaultAccess = emptyList(),
            defaultAccessKnown = false
        )
        assertTrue(st is TdApi.ChatMemberStatusMember)
    }

    @Test
    fun readOnlyMember_isRestrictedNotAdmin() {
        val st = ShadPolicy.supergroupStatus(
            joinType = "Member",
            access = listOf("ViewMessages"),
            adminRights = emptySet(),
            defaultAccess = emptyList(),
            defaultAccessKnown = false
        )
        assertTrue(st is TdApi.ChatMemberStatusRestricted)
        assertFalse((st as TdApi.ChatMemberStatusRestricted).permissions.canSendBasicMessages)
    }

    @Test
    fun creator_isCreator() {
        val st = ShadPolicy.supergroupStatus("Creator", emptyList(), emptySet(), emptyList(), false)
        assertTrue(st is TdApi.ChatMemberStatusCreator)
    }

    @Test
    fun adminWithRealRights_isAdministratorWithThoseRights() {
        val st = ShadPolicy.supergroupStatus(
            joinType = "Admin",
            access = emptyList(),
            adminRights = setOf("ChangeInfo", "PinMessages"),
            defaultAccess = emptyList(),
            defaultAccessKnown = false
        )
        assertTrue(st is TdApi.ChatMemberStatusAdministrator)
        val rights = (st as TdApi.ChatMemberStatusAdministrator).rights
        assertTrue(rights.canChangeInfo)
        assertTrue(rights.canPinMessages)
        assertFalse(rights.canPromoteMembers)
    }

    @Test
    fun groupDefaultRights_allowNormalMemberToSend() {
        // The chat-list access[] omitted SendMessages, but the group's real
        // default member rights (getGroupDefaultAccess) include it.
        val st = ShadPolicy.supergroupStatus(
            joinType = "Member",
            access = emptyList(),
            adminRights = emptySet(),
            defaultAccess = listOf("SendMessages"),
            defaultAccessKnown = true
        )
        assertTrue(st is TdApi.ChatMemberStatusMember)
    }

    @Test
    fun groupDefaultRightsWithoutSend_staysRestricted() {
        val st = ShadPolicy.supergroupStatus(
            joinType = "Member",
            access = emptyList(),
            adminRights = emptySet(),
            defaultAccess = listOf("ViewMessages"),
            defaultAccessKnown = true
        )
        assertTrue(st is TdApi.ChatMemberStatusRestricted)
    }

    // ---------------- resolvedPermissions: private vs group ----------------

    @Test
    fun privateChat_canSend_withoutAnyGroupAccessList() {
        val p = ShadPolicy.resolvePermissions(
            isUserChat = true,
            access = emptyList(),
            accessKnown = false,
            defaultAccess = emptyList(),
            defaultAccessKnown = false
        )
        assertNotNull(p)
        assertTrue(p!!.canSendBasicMessages)
    }

    @Test
    fun groupWithExplicitAccess_usesIt_notPrivateSemantics() {
        val p = ShadPolicy.resolvePermissions(
            isUserChat = false,
            access = listOf("ViewMessages"),
            accessKnown = true,
            defaultAccess = listOf("SendMessages"),
            defaultAccessKnown = true
        )
        assertNotNull(p)
        assertFalse("explicit read-only access must win", p!!.canSendBasicMessages)
    }

    @Test
    fun groupWithoutAccess_fallsBackToRealDefaultRights() {
        val p = ShadPolicy.resolvePermissions(
            isUserChat = false,
            access = emptyList(),
            accessKnown = false,
            defaultAccess = listOf("SendMessages"),
            defaultAccessKnown = true
        )
        assertNotNull(p)
        assertTrue(p!!.canSendBasicMessages)
    }

    @Test
    fun groupWithNothingKnown_isNull_notAssumedAllowed() {
        val p = ShadPolicy.resolvePermissions(
            isUserChat = false,
            access = emptyList(),
            accessKnown = false,
            defaultAccess = emptyList(),
            defaultAccessKnown = false
        )
        assertNull(p)
    }

    // ---------------- supergroup id round trip ----------------

    @Test
    fun supergroupChatId_roundTripsThroughTelegramX() {
        val ids = ShadIds(0)
        val guid = "g0TESTGROUP"
        val chatId = ids.chatIdFor(guid, isUser = false, isGroup = true, isChannel = false)
        assertTrue("a group chat id must be negative (supergroup range)", chatId < 0)
        val supergroupId = tgx.td.toSupergroupId(chatId)
        assertTrue("supergroup id must be positive", supergroupId > 0)
        val back = ids.guidForChat(tgx.td.fromSupergroupId(supergroupId))
        assertEquals(guid, back)
    }

    @Test
    fun idsStayInsideTelegramXValidRanges_forManyAccounts() {
        for (acct in intArrayOf(0, 1, 2, 15, 100, 65535)) {
            val ids = ShadIds(acct)
            val userChat = ids.chatIdFor("u0USER$acct", true, false, false)
            val groupChat = ids.chatIdFor("g0GROUP$acct", false, true, false)
            assertTrue("private id must be a positive user id", userChat in 1..tgx.td.MAX_USER_ID)
            assertTrue("group chat id must be negative", groupChat < 0)
            val sg = tgx.td.toSupergroupId(groupChat)
            assertTrue("supergroup id must be positive", sg > 0)
            assertTrue("group chat id must be in Telegram X's supergroup range",
                groupChat >= tgx.td.ZERO_CHANNEL_ID - tgx.td.MAX_CHANNEL_ID)
            assertEquals("g0GROUP$acct", ids.guidForChat(tgx.td.fromSupergroupId(sg)))
        }
    }

    @Test
    fun privateChat_usesStablePositiveUserId() {
        val ids = ShadIds(0)
        val guid = "u0TESTUSER"
        val chatId = ids.chatIdFor(guid, isUser = true, isGroup = false, isChannel = false)
        assertTrue("a private chat id must be positive (user range)", chatId > 0)
        assertEquals(guid, ids.guidForUser(chatId))
        assertEquals(chatId, ids.chatIdFor(guid, true, false, false))
    }

    @Test
    fun perAccountSlots_doNotLeakLookupsAcrossAccounts() {
        val a = ShadIds(0)
        val b = ShadIds(1)
        val guidA = "g0ACCOUNTA"
        val guidB = "g0ACCOUNTB"
        val idA = a.chatIdFor(guidA, false, true, false)
        val idB = b.chatIdFor(guidB, false, true, false)
        // Each slot allocates inside its own numeric block, so two accounts
        // never produce the same chat id for different chats (a shared id would
        // make Telegram X mix up chats/avatars across accounts).
        assertTrue("chat ids must be distinct across accounts", idA != idB)
        assertTrue(
            "user ids must be distinct across accounts",
            a.userIdFor("u0A") != b.userIdFor("u0B")
        )
        // Each slot only resolves its OWN guids.
        assertEquals(guidA, a.guidForChat(idA))
        assertEquals(guidB, b.guidForChat(idB))
        assertEquals(null, b.guidForChat(idA))
        assertEquals(null, a.guidForChat(idB))
    }

    // ---------------- online-time mapping ----------------

    @Test
    fun approximatePeriods_mapToRealBounds() {
        val now = 1_000_000_000L
        assertEquals((now - 3600).toInt(), ShadPolicy.approximateWasOnline("Recently", now))
        assertEquals((now - 7 * 86400).toInt(), ShadPolicy.approximateWasOnline("WeekAgo", now))
        assertEquals((now - 30 * 86400).toInt(), ShadPolicy.approximateWasOnline("MonthAgo", now))
        assertEquals((now - 365 * 86400).toInt(), ShadPolicy.approximateWasOnline("LongAgo", now))
        assertEquals(0, ShadPolicy.approximateWasOnline("Unknown", now))
    }

    // ---------------- display identity (stage-3 section 4) ----------------

    @Test
    fun displayName_usesServerFirstAndLastName() {
        assertEquals("Ali Rezaei", ShadPolicy.displayName("Ali", "Rezaei", "ali_r"))
    }

    @Test
    fun displayName_neverFabricatesWhenServerSendsNothing() {
        assertEquals("", ShadPolicy.displayName("", "", ""))
        assertEquals("", ShadPolicy.displayName("   ", "  ", ""))
    }

    @Test
    fun displayName_fallsBackToUsernameOnlyWhenNoName() {
        assertEquals("@ali_r", ShadPolicy.displayName("", "", "ali_r"))
        assertEquals("@ali_r", ShadPolicy.displayName("", "", "@ali_r"))
    }

    // ---------------- last seen / online (stage-3 section 2) ----------------

    @Test
    fun status_exactWithinWindow_isOnline() {
        val now = 1_700_000_000L
        val exact = now - 30
        val st = ShadPolicy.userStatus(now, "Exact", exact, 0, "")
        assertTrue(st is TdApi.UserStatusOnline)
        assertEquals((exact + ShadPolicy.ONLINE_WINDOW).toInt(), (st as TdApi.UserStatusOnline).expires)
        assertTrue(ShadPolicy.isOnline(st))
    }

    @Test
    fun status_exactOlderThanWindow_isOfflineWithRealTimestamp() {
        val now = 1_700_000_000L
        val then = now - 3600
        val st = ShadPolicy.userStatus(now, "Exact", then, 0, "")
        assertTrue(st is TdApi.UserStatusOffline)
        assertEquals(then.toInt(), (st as TdApi.UserStatusOffline).wasOnline)
        assertFalse("an offline user is never reported online", ShadPolicy.isOnline(st))
    }

    @Test
    fun status_nothingFromServer_isEmptyNeverOnline() {
        val st = ShadPolicy.userStatus(1_700_000_000L, "", 0, 0, "")
        assertTrue(st is TdApi.UserStatusEmpty)
        assertFalse(ShadPolicy.isOnline(st))
    }

    @Test
    fun status_approximate_mapsToCoarseBucketOnly() {
        val now = 1_700_000_000L
        assertTrue(ShadPolicy.userStatus(now, "Approximate", 0, 0, "Recently") is TdApi.UserStatusRecently)
        assertTrue(ShadPolicy.userStatus(now, "Approximate", 0, 0, "WeekAgo") is TdApi.UserStatusLastWeek)
        assertTrue(ShadPolicy.userStatus(now, "Approximate", 0, 0, "MonthAgo") is TdApi.UserStatusLastMonth)
        assertTrue(ShadPolicy.userStatus(now, "Approximate", 0, 0, "Unknown") is TdApi.UserStatusEmpty)
    }

    // ---------------- history paging (stage-3 section 3) ----------------

    @Test
    fun history_newestPage_hasNoCursor() {
        val r = ShadPolicy.historyRequest(0L, null, 0, 50)!!
        assertEquals("", r.maxId)
        assertEquals(50, r.limit)
        assertFalse(r.onlyNewerThanAnchor)
    }

    @Test
    fun history_scrollUp_usesRealMaxIdOfAnchor() {
        val r = ShadPolicy.historyRequest(123L, "server-abc", 0, 50)!!
        assertEquals("server-abc", r.maxId)
        assertEquals(50, r.limit)
    }

    @Test
    fun history_cursorWithoutServerId_isNullNotWrongWindow() {
        assertNull(ShadPolicy.historyRequest(123L, null, 0, 50))
        assertNull(ShadPolicy.historyRequest(123L, "  ", 0, 50))
    }

    @Test
    fun history_negativeOffset_includesAnchor() {
        val r = ShadPolicy.historyRequest(123L, "srv", -20, 50)!!
        assertEquals("srv", r.maxId)
        assertTrue(r.includeAnchor)
        assertTrue(r.limit <= 100)
    }

    @Test
    fun history_positiveOffset_filtersNewerLocally() {
        val r = ShadPolicy.historyRequest(123L, "srv", 10, 20)!!
        assertEquals("", r.maxId)
        assertTrue(r.onlyNewerThanAnchor)
        assertEquals(30, r.limit)
    }

    // ---------------- digit normalization (stage-3 section 5) ----------------

    @Test
    fun digits_persianToAscii() {
        assertEquals("09123456789", ShadPolicy.normalizeDigits("۰۹۱۲۳۴۵۶۷۸۹"))
        assertEquals("12345", ShadPolicy.normalizeDigits("١٢٣٤٥"))
    }

    @Test
    fun display_leavesUrlsAndMentionsUntouched() {
        val url = "https://example.com/۱۲۳"
        assertEquals(url, ShadPolicy.normalizeDisplay(url))
        assertEquals("@کاربر۱۲۳", ShadPolicy.normalizeDisplay("@کاربر۱۲۳"))
    }

    @Test
    fun display_normalizesPhoneInProseOnly() {
        assertEquals("تماس 09123456789", ShadPolicy.normalizeDisplay("تماس ۰۹۱۲۳۴۵۶۷۸۹"))
    }

    @Test
    fun copy_matchesDisplay() {
        assertEquals(
            ShadPolicy.normalizeDisplay("کد ۱۲۳۴"),
            ShadPolicy.normalizeForCopy("کد ۱۲۳۴")
        )
    }

    @Test
    fun findSpans_findsPhoneAndCodeSeparately() {
        val spans = ShadPolicy.findLocalDigitSpans("شماره ۰۹۱۲۳۴۵۶۷۸۹ و کد ۱۲۳۴")
        assertEquals(2, spans.size)
        assertEquals("09123456789", spans[0].copy)
        assertEquals("1234", spans[1].copy)
        // offsets address the ORIGINAL string
        assertEquals("۰۹۱۲۳۴۵۶۷۸۹", "شماره ۰۹۱۲۳۴۵۶۷۸۹ و کد ۱۲۳۴".substring(spans[0].start, spans[0].end))
    }

    @Test
    fun findSpans_noneWhenNoLocalDigits() {
        assertTrue(ShadPolicy.findLocalDigitSpans("hello 1234").isEmpty())
    }

    // ---------------- socket host discovery (default_sockets) ----------------

    @Test
    fun getDcsResponse_socketHostsAreParsed() {
        // Shape taken from the live getDCs response (docs, §2): the engine must
        // connect to the hosts the SERVER returns, not only to constants.
        val body = """
            {"status":"OK","status_det":"OK","data":{
              "default_api_urls":["https://shadmessenger125.iranlms.ir"],
              "default_sockets":["wss://shsocket5.iranlms.ir:80",
                                 "wss://shsocket1.iranlms.ir:80",
                                 "wss://shsocket13.iranlms.ir:80"],
              "storages":{"501":"https://shstorage501.iranlms.ir/GetFile.ashx"}
            }}
        """.trimIndent()
        val urls = com.xart.sh.manager.shad.ShadTransport.socketUrlsFromEnvelope(body)
        assertEquals(
            listOf(
                "wss://shsocket5.iranlms.ir:80",
                "wss://shsocket1.iranlms.ir:80",
                "wss://shsocket13.iranlms.ir:80"
            ),
            urls
        )
    }

    @Test
    fun socketList_nonWebSocketEntriesAreIgnored() {
        val body = """
            {"data":{"default_sockets":["https://not-a-socket.example",
                                        "  wss://shsocket7.iranlms.ir:80  ",
                                        "ws://shsocket9.iranlms.ir:80",
                                        123, null]}}
        """.trimIndent()
        assertEquals(
            listOf("wss://shsocket7.iranlms.ir:80", "ws://shsocket9.iranlms.ir:80"),
            com.xart.sh.manager.shad.ShadTransport.socketUrlsFromEnvelope(body)
        )
    }

    @Test
    fun missingOrBrokenSocketList_isEmptyNotInvented() {
        assertEquals(emptyList<String>(),
            com.xart.sh.manager.shad.ShadTransport.socketUrlsFromEnvelope("""{"status":"OK","data":{}}"""))
        assertEquals(emptyList<String>(),
            com.xart.sh.manager.shad.ShadTransport.socketUrlsFromEnvelope("not json at all"))
        assertEquals(emptyList<String>(),
            com.xart.sh.manager.shad.ShadTransport.socketUrlsFromEnvelope("""{"data":{"default_sockets":[]}}"""))
    }
}
