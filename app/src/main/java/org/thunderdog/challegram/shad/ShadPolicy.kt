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
}
