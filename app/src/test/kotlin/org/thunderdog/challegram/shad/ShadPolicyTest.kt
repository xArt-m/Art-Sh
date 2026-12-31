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
}
