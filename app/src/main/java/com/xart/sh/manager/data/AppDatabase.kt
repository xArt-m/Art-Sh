package com.xart.sh.manager.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import kotlinx.coroutines.flow.Flow
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

class Converters {
    @TypeConverter fun fromStatus(s: MessageStatus): String = s.name
    @TypeConverter fun toStatus(s: String): MessageStatus =
        runCatching { MessageStatus.valueOf(s) }.getOrDefault(MessageStatus.SENT)

    @TypeConverter fun fromAccountStatus(s: AccountStatus): String = s.name
    @TypeConverter fun toAccountStatus(s: String): AccountStatus =
        runCatching { AccountStatus.valueOf(s) }.getOrDefault(AccountStatus.DISCONNECTED)

    @TypeConverter fun fromType(t: MessageType): String = t.name
    @TypeConverter fun toType(s: String): MessageType =
        runCatching { MessageType.valueOf(s) }.getOrDefault(MessageType.UNKNOWN)
}

val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE quick_messages ADD COLUMN category TEXT NOT NULL DEFAULT ''")
    }
}

val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // Own-message READ/DELIVERED had been derived from an unverified
        // guessed payload field. Shad provides no verified per-message
        // read/delivered signal in getMessages (darkob/aioshad audit),
        // so those unverified states are demoted to SENT (single tick).
        // Incoming READ rows are kept: they were written only after our
        // own seenChats call was confirmed by the server.
        db.execSQL("UPDATE messages SET status = 'SENT' WHERE isMine = 1 AND status IN ('READ', 'DELIVERED')")
        db.execSQL("UPDATE chats SET lastMessageStatus = 'SENT' WHERE lastMessageStatus = 'READ'")
    }
}

@Database(
    entities = [ShadAccount::class, Chat::class, Message::class, QuickMessage::class, PhoneReply::class, TwoStepCredential::class],
    version = 3,
    exportSchema = false
)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun accountDao(): AccountDao
    abstract fun chatDao(): ChatDao
    abstract fun messageDao(): MessageDao
    abstract fun templateDao(): TemplateDao

    companion object {
        @Volatile private var INSTANCE: AppDatabase? = null

        fun get(context: Context): AppDatabase =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "xart-sh.db"
                ).addMigrations(MIGRATION_1_2, MIGRATION_2_3).build().also { INSTANCE = it }
            }
    }
}

@Dao
interface AccountDao {
    @Query("SELECT * FROM accounts ORDER BY createdAt ASC")
    fun observeAll(): Flow<List<ShadAccount>>

    @Query("SELECT * FROM accounts ORDER BY createdAt ASC")
    suspend fun all(): List<ShadAccount>

    @Query("SELECT * FROM accounts WHERE id = :id")
    suspend fun byId(id: String): ShadAccount?

    @Query("SELECT * FROM accounts WHERE phone = :phone LIMIT 1")
    suspend fun byPhone(phone: String): ShadAccount?

    @Query("SELECT * FROM accounts WHERE isActive = 1 LIMIT 1")
    suspend fun active(): ShadAccount?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(account: ShadAccount)

    @Query("UPDATE accounts SET isActive = 0")
    suspend fun clearActive()

    @Delete
    suspend fun delete(account: ShadAccount)

    @Query("DELETE FROM accounts WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface ChatDao {
    @Query("SELECT * FROM chats WHERE archive = :archive ORDER BY lastMessageAt DESC")
    fun observeByArchive(archive: Int): Flow<List<Chat>>

    @Query("SELECT * FROM chats WHERE archive = :archive ORDER BY lastMessageAt DESC")
    suspend fun byArchive(archive: Int): List<Chat>

    @Query("SELECT * FROM chats WHERE id = :id")
    suspend fun byId(id: String): Chat?

    @Query("SELECT * FROM chats WHERE id = :id")
    fun observeById(id: String): Flow<Chat?>

    @Query("SELECT * FROM chats WHERE accountId = :accountId")
    suspend fun byAccount(accountId: String): List<Chat>

    @Query(
        "SELECT * FROM chats WHERE archive = 0 AND (" +
            "title LIKE '%' || :q || '%' OR lastMessage LIKE '%' || :q || '%' OR " +
            "contactPhone LIKE '%' || :q || '%' OR contactUsername LIKE '%' || :q || '%') " +
            "ORDER BY lastMessageAt DESC"
    )
    fun search(q: String): Flow<List<Chat>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(chat: Chat)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(chats: List<Chat>)

    @Query("UPDATE chats SET archive = :archive WHERE id = :id")
    suspend fun setArchive(id: String, archive: Int)

    @Query("UPDATE chats SET unreadCount = 0 WHERE id = :id")
    suspend fun markRead(id: String)

    @Query("UPDATE chats SET unreadCount = unreadCount + 1 WHERE id = :id")
    suspend fun bumpUnread(id: String)

    @Query("DELETE FROM chats WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM chats WHERE accountId = :accountId")
    suspend fun deleteByAccount(accountId: String)

    @Query("SELECT COALESCE(SUM(unreadCount),0) FROM chats WHERE archive = 0")
    fun totalUnread(): Flow<Int>
}

@Dao
interface MessageDao {
    @Query("SELECT * FROM messages WHERE chatId = :chatId ORDER BY timestamp ASC, rowid ASC")
    fun observeByChat(chatId: String): Flow<List<Message>>

    @Query("SELECT * FROM messages WHERE chatId = :chatId ORDER BY timestamp DESC LIMIT :limit")
    suspend fun recent(chatId: String, limit: Int): List<Message>

    @Query("SELECT * FROM messages WHERE id = :id")
    suspend fun byId(id: String): Message?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(message: Message)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(message: Message): Long

    @Query("UPDATE messages SET status = :status WHERE id = :id")
    suspend fun setStatus(id: String, status: MessageStatus)

    @Query("UPDATE messages SET text = :text, isEdited = 1 WHERE id = :id")
    suspend fun setText(id: String, text: String)

    @Query("UPDATE messages SET isDeleted = 1, text = '' WHERE id = :id")
    suspend fun markDeleted(id: String)

    @Query("UPDATE messages SET status = 'READ' WHERE chatId = :chatId AND isMine = 0")
    suspend fun markChatIncomingRead(chatId: String)

    @Query("DELETE FROM messages WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM messages WHERE chatId = :chatId")
    suspend fun deleteByChat(chatId: String)

    @Query("DELETE FROM messages WHERE accountId = :accountId")
    suspend fun deleteByAccount(accountId: String)
}

@Dao
interface TemplateDao {
    @Query("SELECT * FROM quick_messages ORDER BY sortOrder ASC")
    fun observeQuickMessages(): Flow<List<QuickMessage>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertQuick(message: QuickMessage)

    @Delete
    suspend fun deleteQuick(message: QuickMessage)

    @Query("SELECT * FROM phone_replies ORDER BY sortOrder ASC")
    fun observePhoneReplies(): Flow<List<PhoneReply>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPhoneReply(reply: PhoneReply)

    @Delete
    suspend fun deletePhoneReply(reply: PhoneReply)

    @Query("SELECT * FROM two_step_credentials ORDER BY createdAt DESC")
    fun observeTwoStep(): Flow<List<TwoStepCredential>>

    @Query("SELECT * FROM two_step_credentials ORDER BY createdAt DESC")
    suspend fun twoStepList(): List<TwoStepCredential>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTwoStep(cred: TwoStepCredential)

    @Delete
    suspend fun deleteTwoStep(cred: TwoStepCredential)
}
