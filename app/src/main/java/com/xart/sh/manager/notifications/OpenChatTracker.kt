package com.xart.sh.manager.notifications

/**
 * The conversation currently open in the foreground UI (if any).
 * Sync uses it to suppress redundant notifications for the chat the
 * user is already looking at; every other new message still notifies.
 */
object OpenChatTracker {
    @Volatile
    var openChatId: String? = null
}
