package com.talkora.core.data

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Upsert
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

/** The device's copy of chats. Screens read this; the sync engine keeps it up to date. */
@Entity(tableName = "conversations", indices = [Index("kind"), Index("otherUserId")])
internal data class ConversationRow(
    @PrimaryKey val id: String,
    val otherUserId: String?,
    val title: String,
    val avatarPath: String?,
    val otherDelivered: Long,
    val otherRead: Long,
    val unread: Int,
    val pinned: Boolean,
    val archived: Boolean,
    val mutedUntil: Long?,
    val lastSeq: Long,
    val lastSenderId: String?,
    val lastType: String?,
    val lastText: String?,
    val lastSentAt: Long?,
    val lastUnsent: Boolean,
    /** The server's newest change when the chat list was read. */
    val changeCounter: Long,

    // Only known on this device.
    /** Every change up to here is stored. 0 means nothing has been loaded. */
    val syncedChange: Long = 0,
    /** History is complete from this message on. */
    val floorSeq: Long = 0,
    val hasOlder: Boolean = true,
    val deliveredSent: Long = 0,
    val readWanted: Long = 0,
    val readSent: Long = 0,
    val accepted: Boolean = true,
    val otherAccepted: Boolean = true,
    val nickname: String? = null,
    val realName: String = "",
    val pinnedMessageId: String? = null,
    val disappearSeconds: Int? = null,
    /** "direct", "group", "channel", "story" or "story_cf". */
    val kind: String = "direct",
    /** A group's members now, me included, comma separated. */
    val members: String? = null,
    val admin: Boolean = false,
    val hasLeft: Boolean = false,
    val pinnedAt: Long? = null,
) {
    val group get() = kind == "group"
    val channel get() = kind == "channel"
    /** My own chat: Saved messages. */
    val saved get() = kind == "saved"
    val story get() = kind == "story" || kind == "story_cf"
    val closeFriendsStory get() = kind == "story_cf"
    fun memberIds(): List<String> = members?.split(',')?.filter { it.isNotEmpty() }.orEmpty()
}

/** Names of people in this phone's groups, for who sent what. */
@Entity(tableName = "people")
internal data class PersonRow(@PrimaryKey val id: String, val name: String, val avatarPath: String?)

@Entity(
    tableName = "messages",
    indices = [
        Index("conversationId", "seq"),
        Index("state"),
        Index("replyToId"),
        Index("type", "unsent", "hidden", "sentAt"),
    ],
)
internal data class MessageRow(
    @PrimaryKey val id: String,
    val conversationId: String,
    /** Null until the server has accepted it. */
    val seq: Long?,
    val changeSeq: Long,
    val senderId: String?,
    val type: String,
    val text: String?,
    val replyToId: String?,
    val replySenderId: String?,
    val replyType: String?,
    val replyText: String?,
    val forwarded: Boolean,
    /** JSON: emoji to user IDs. */
    val reactions: String,
    val sentAt: Long,
    val edited: Boolean,
    val unsent: Boolean,
    val hidden: Boolean,
    val state: Int,
    /** JSON description of a photo, video or document. */
    val media: String? = null,
    /** The waiting file on this device. */
    val localPath: String? = null,
    val starred: Boolean = false,
    val expiresAt: Long? = null,
    /** A link preview: the server's, or the one waiting to go with it. */
    val preview: String? = null,
    /** Came or went end-to-end encrypted. Its readable copy exists only on the phones. */
    val encrypted: Boolean = false,
    /** Times this phone asked for an encrypted message it could not open. */
    val e2eTries: Int = 0,
) {
    companion object {
        const val STORED = 0
        const val SENDING = 1
        const val FAILED = 2

        /** Shown already; the picked file is still being copied in. */
        const val PREPARING = 3

        /** [e2eTries] of an encrypted message that no phone can send here again. */
        const val E2E_LOST = 99
    }
}

/** One message's file description, for the storage page. */
internal data class KeptMediaRow(val conversationId: String, val type: String, val media: String)

@Entity(tableName = "owner")
internal data class OwnerRow(@PrimaryKey val key: Int = 0, val userId: String)

/** A message as a restored backup had it, waiting for the server's copy to arrive (see SyncEngine.keepOpened). */
@Entity(tableName = "restored", indices = [Index("conversationId")])
internal data class RestoredRow(
    @PrimaryKey val id: String,
    val conversationId: String,
    val type: String,
    val text: String?,
    val preview: String?,
    val media: String?,
)

/** What an edited message said before, kept only on this phone. */
@Entity(tableName = "message_edits", indices = [Index("messageId"), Index("conversationId")])
internal data class MessageEditRow(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val messageId: String,
    val conversationId: String,
    val text: String,
    val replacedAt: Long,
)

@Dao
internal interface ChatDao {
    @Query("SELECT * FROM conversations WHERE archived = :archived AND accepted = 1 AND kind NOT IN ('story', 'story_cf')")
    fun conversations(archived: Boolean): Flow<List<ConversationRow>>

    @Query("SELECT * FROM conversations WHERE kind IN ('story', 'story_cf')")
    fun stories(): Flow<List<ConversationRow>>

    /** Everything in stories, oldest first. */
    @Query("SELECT m.* FROM messages m JOIN conversations c ON c.id = m.conversationId WHERE c.kind IN ('story', 'story_cf') AND m.unsent = 0 ORDER BY m.sentAt")
    fun storyMessages(): Flow<List<MessageRow>>

    @Query("SELECT * FROM conversations WHERE id = :id")
    fun observeConversation(id: String): Flow<ConversationRow?>

    @Query("SELECT * FROM conversations WHERE id = :id")
    suspend fun conversation(id: String): ConversationRow?

    @Query("SELECT * FROM conversations WHERE accepted = 0 AND kind NOT IN ('story', 'story_cf')")
    fun requests(): Flow<List<ConversationRow>>

    @Query("SELECT nickname FROM conversations WHERE otherUserId = :user LIMIT 1")
    fun nickname(user: String): Flow<String?>

    @Query("UPDATE conversations SET pinnedMessageId = :message WHERE id = :id")
    suspend fun setPinned(id: String, message: String?)

    @Query("UPDATE conversations SET accepted = 1 WHERE id = :id")
    suspend fun setAccepted(id: String)

    @Query("UPDATE conversations SET nickname = :name, title = CASE WHEN :name IS NULL THEN realName ELSE :name END WHERE id = :id")
    suspend fun setNickname(id: String, name: String?)

    @Query("SELECT * FROM conversations")
    suspend fun allConversations(): List<ConversationRow>

    /** What a backup may hold; [com.talkora.core.data.backup.Backups.backs] decides the rest. */
    @Query("SELECT * FROM messages WHERE encrypted = 1 AND state = 0 AND unsent = 0 AND hidden = 0 AND type != 'encrypted' AND expiresAt IS NULL")
    suspend fun backupCandidates(): List<MessageRow>

    @Query("SELECT * FROM restored")
    suspend fun allRestored(): List<RestoredRow>

    @Query("SELECT * FROM restored WHERE id = :id")
    suspend fun restored(id: String): RestoredRow?

    @Upsert
    suspend fun putRestored(rows: List<RestoredRow>)

    @Query("DELETE FROM restored WHERE id IN (:ids)")
    suspend fun forgetRestored(ids: List<String>)

    /**
     * Restored copies are dropped once this phone has its own, or the message was unsent or deleted here: a deleted
     * message must not come back in the next backup.
     */
    @Query("DELETE FROM restored WHERE id IN (SELECT id FROM messages WHERE type != 'encrypted' OR unsent = 1 OR hidden = 1)")
    suspend fun pruneRestored()

    /**
     * Messages already here that this phone could not open get the restored backup's words. The stores below run it
     * too, so a server copy fetched before a restore and stored after it can't hide a restored message again.
     */
    @Query("""UPDATE messages SET
        type = (SELECT r.type FROM restored r WHERE r.id = messages.id),
        text = (SELECT r.text FROM restored r WHERE r.id = messages.id),
        preview = (SELECT r.preview FROM restored r WHERE r.id = messages.id),
        media = (SELECT r.media FROM restored r WHERE r.id = messages.id),
        localPath = NULL, encrypted = 1
        WHERE type = 'encrypted' AND unsent = 0 AND hidden = 0 AND id IN (SELECT id FROM restored)""")
    suspend fun applyRestored(): Int

    @Upsert
    suspend fun put(conversation: ConversationRow)

    @Query("DELETE FROM conversations WHERE id = :id")
    suspend fun deleteConversation(id: String)

    @Query("DELETE FROM messages WHERE conversationId = :id")
    suspend fun deleteOnlyMessagesOf(id: String)

    @Query("DELETE FROM restored WHERE conversationId = :id")
    suspend fun deleteRestoredOf(id: String)

    /** A chat's messages leave this phone, and with them any restored copies, so the next backup leaves them out too. */
    @Transaction
    suspend fun deleteMessagesOf(id: String) {
        deleteOnlyMessagesOf(id)
        deleteRestoredOf(id)
        deleteEditsOfChat(id)
    }

    @Insert
    suspend fun keepEdit(edit: MessageEditRow)

    @Query("DELETE FROM message_edits WHERE messageId = :id")
    suspend fun deleteEditsOf(id: String)

    @Query("DELETE FROM message_edits WHERE conversationId = :id")
    suspend fun deleteEditsOfChat(id: String)

    /** Earlier wordings, oldest first; none once the message is unsent or deleted here. */
    @Query(
        """SELECT e.* FROM message_edits e JOIN messages m ON m.id = e.messageId
           WHERE e.messageId = :id AND m.unsent = 0 AND m.hidden = 0 ORDER BY e.replacedAt, e.id""",
    )
    suspend fun editsOf(id: String): List<MessageEditRow>

    /** Before [rows] replace what this phone has, the words they change are kept as edit history. */
    @Transaction
    suspend fun rememberEdits(rows: List<MessageRow>) {
        for (row in rows) {
            if (row.unsent || row.hidden) {
                deleteEditsOf(row.id)
                continue
            }
            if (!row.edited) continue
            val known = message(row.id) ?: continue
            val before = known.text ?: continue
            val after = row.text ?: continue
            if (known.type != row.type || known.type == "encrypted" || before == after) continue
            keepEdit(MessageEditRow(messageId = row.id, conversationId = row.conversationId, text = before, replacedAt = System.currentTimeMillis()))
        }
    }

    /** Waiting messages first, then newest first. */
    @Query(
        """SELECT * FROM messages WHERE conversationId = :conversation AND hidden = 0
           ORDER BY seq IS NULL DESC, CASE WHEN seq IS NULL THEN sentAt ELSE seq END DESC LIMIT :limit""",
    )
    fun messages(conversation: String, limit: Int): Flow<List<MessageRow>>

    @Query("SELECT * FROM messages WHERE id = :id")
    suspend fun message(id: String): MessageRow?

    @Query("SELECT * FROM messages WHERE id IN (:ids)")
    fun observeMessages(ids: List<String>): Flow<List<MessageRow>>

    /** What describes the files on this phone: media and link preview JSON. */
    @Query("SELECT media FROM messages WHERE media IS NOT NULL UNION ALL SELECT preview FROM messages WHERE preview IS NOT NULL")
    suspend fun fileDescriptions(): List<String>

    /** Every sent or received message with a file, for the storage page. Ones still sending keep their own copy. */
    @Query("SELECT conversationId, type, media FROM messages WHERE media IS NOT NULL AND state = 0")
    suspend fun keptMedia(): List<KeptMediaRow>

    /** Encrypted messages this phone has not opened yet. */
    @Query("SELECT * FROM messages WHERE type = 'encrypted' AND unsent = 0 AND hidden = 0 ORDER BY sentAt LIMIT :limit")
    suspend fun waitingToOpen(limit: Int): List<MessageRow>

    @Query("UPDATE messages SET type = :type, text = :text, preview = :preview, media = :media, encrypted = 1 WHERE id = :id AND type = 'encrypted'")
    suspend fun opened(id: String, type: String, text: String?, preview: String?, media: String?)

    @Query("UPDATE messages SET text = :text, edited = 1 WHERE id = :id")
    suspend fun setEditedText(id: String, text: String)

    /** An edit opened on this phone; the words it replaces are kept as edit history. */
    @Transaction
    suspend fun editedHere(id: String, text: String) {
        val known = message(id)
        val before = known?.text
        if (known != null && before != null && before != text && known.type != "encrypted") {
            keepEdit(MessageEditRow(messageId = id, conversationId = known.conversationId, text = before, replacedAt = System.currentTimeMillis()))
        }
        setEditedText(id, text)
    }

    /** Words in every chat on this phone, newest first; LIKE with the wildcards in [pattern] escaped by '\'. Stories are left out. */
    @Query(
        """SELECT m.* FROM messages m JOIN conversations c ON c.id = m.conversationId
           WHERE c.kind NOT IN ('story', 'story_cf') AND m.unsent = 0 AND m.hidden = 0 AND m.state = 0
           AND m.type != 'encrypted' AND m.text LIKE :pattern ESCAPE '\' ORDER BY m.sentAt DESC LIMIT 100""",
    )
    suspend fun searchEverywhere(pattern: String): List<MessageRow>

    /** Words in this chat's messages on this phone, newest first; LIKE with the wildcards in [pattern] escaped by '\'. */
    @Query("SELECT * FROM messages WHERE conversationId = :conversation AND unsent = 0 AND hidden = 0 AND type != 'encrypted' AND text LIKE :pattern ESCAPE '\\' ORDER BY sentAt DESC LIMIT 100")
    suspend fun searchHere(conversation: String, pattern: String): List<MessageRow>

    /** Text from other people containing [pattern] (LIKE, wildcards escaped by '\'), newest first. */
    @Query("SELECT * FROM messages WHERE (senderId IS NULL OR senderId != :me) AND unsent = 0 AND hidden = 0 AND type IN ('text', 'image') AND text LIKE :pattern ESCAPE '\\' ORDER BY sentAt DESC LIMIT 200")
    suspend fun textFromOthers(me: String, pattern: String): List<MessageRow>

    @Query("UPDATE messages SET e2eTries = e2eTries + 1 WHERE id = :id")
    suspend fun triedToOpen(id: String)

    /** Nothing will ever open these here: they stop asking and say so. */
    @Query("UPDATE messages SET e2eTries = ${MessageRow.E2E_LOST} WHERE type = 'encrypted' AND id IN (:ids)")
    suspend fun cannotOpen(ids: List<String>)

    /** Replies to a message that was just opened can now quote it. */
    @Query("UPDATE messages SET replyText = :text, replyType = :type WHERE replyToId = :id AND replyText IS NULL")
    suspend fun quoteOpened(id: String, type: String, text: String?)

    /** Reply targets whose quotes have not been filled in yet (used after backup restore). */
    @Query("SELECT DISTINCT replyToId FROM messages WHERE replyText IS NULL AND replyToId IS NOT NULL")
    suspend fun unquotedReplyTargets(): List<String>

    @Query("SELECT * FROM messages WHERE conversationId = :conversation AND seq = :seq")
    suspend fun messageAt(conversation: String, seq: Long): MessageRow?

    /**
     * Everything waiting to go out that has nothing to upload, oldest first. A live location is sent as it is
     * shared, not from here.
     */
    @Query("SELECT * FROM messages WHERE state = 1 AND type IN ('text', 'gif', 'location') AND NOT (type = 'location' AND media LIKE '%live_until%') ORDER BY sentAt, id")
    fun observeOutgoing(): Flow<List<MessageRow>>

    /**
     * Uploads have their own lane, so a long video never holds up text. GIFs, stickers, memes and places have nothing
     * to upload and are sent straight away: picked up here they were marked failed while they were still sending.
     */
    @Query("SELECT * FROM messages WHERE state = 1 AND type NOT IN ('text', 'gif', 'location') ORDER BY sentAt, id LIMIT 1")
    fun observeNextMedia(): Flow<MessageRow?>

    @Query("SELECT media FROM messages WHERE media LIKE :pattern LIMIT 1")
    suspend fun mediaNamed(pattern: String): String?

    @Query("SELECT * FROM messages WHERE conversationId = :conversation AND type IN ('image', 'video') AND state = 0 AND unsent = 0 AND hidden = 0 AND media NOT LIKE '%\"once\":true%' AND media NOT LIKE '%\"sticker\":true%' ORDER BY seq DESC LIMIT 300")
    fun gallery(conversation: String): Flow<List<MessageRow>>

    /** Documents shared in this chat, newest first, for the chat's details page. */
    @Query("SELECT * FROM messages WHERE conversationId = :conversation AND type = 'file' AND state = 0 AND unsent = 0 AND hidden = 0 AND media NOT LIKE '%\"once\":true%' ORDER BY seq DESC LIMIT 300")
    fun sharedFiles(conversation: String): Flow<List<MessageRow>>

    /** Text messages with a web address in them, newest first. Text is readable here because the phone keeps it decrypted. */
    @Query("SELECT * FROM messages WHERE conversationId = :conversation AND type = 'text' AND state = 0 AND unsent = 0 AND hidden = 0 AND (text LIKE '%http://%' OR text LIKE '%https://%' OR text LIKE '%www.%') ORDER BY seq DESC LIMIT 300")
    fun sharedLinks(conversation: String): Flow<List<MessageRow>>

    @Query("SELECT * FROM messages WHERE state != 0 ORDER BY sentAt")
    fun waiting(): Flow<List<MessageRow>>

    @Query("SELECT MAX(seq) FROM messages WHERE conversationId = :conversation AND senderId != :me")
    suspend fun newestFromOthers(conversation: String, me: String): Long?

    @Upsert
    suspend fun put(message: MessageRow)

    @Upsert
    suspend fun putAll(messages: List<MessageRow>)

    /** Changes a waiting message only if it is still in [from]. */
    @Query("UPDATE messages SET state = :to WHERE id = :id AND state = :from")
    suspend fun moveState(id: String, from: Int, to: Int): Int

    /** The app was closed while copying: there is nothing to send. */
    @Query("DELETE FROM messages WHERE state = 3")
    suspend fun dropPreparing()

    @Query("DELETE FROM messages WHERE id = :id AND state != 0")
    suspend fun deleteWaiting(id: String): Int

    @Query("UPDATE conversations SET readWanted = MAX(readWanted, :seq) WHERE id = :id")
    suspend fun wantRead(id: String, seq: Long)

    @Query("UPDATE conversations SET readSent = MAX(readSent, :seq), unread = CASE WHEN :seq >= lastSeq THEN 0 ELSE unread END WHERE id = :id")
    suspend fun readSent(id: String, seq: Long)

    @Query("UPDATE conversations SET deliveredSent = MAX(deliveredSent, :seq) WHERE id = :id")
    suspend fun deliveredSent(id: String, seq: Long)

    @Query("UPDATE conversations SET pinned = :pinned, pinnedAt = :pinnedAt, archived = :archived, mutedUntil = :mutedUntil WHERE id = :id")
    suspend fun setOwnState(id: String, pinned: Boolean, pinnedAt: Long?, archived: Boolean, mutedUntil: Long?)

    @Query("SELECT userId FROM owner")
    suspend fun owner(): String?

    @Upsert
    suspend fun putOwner(owner: OwnerRow)

    @Query("SELECT * FROM people")
    fun people(): Flow<List<PersonRow>>

    @Query("SELECT * FROM people")
    suspend fun allPeople(): List<PersonRow>

    @Upsert
    suspend fun putPeople(rows: List<PersonRow>)

    /** Stores the chat list, keeping what only this device knows. */
    @Transaction
    suspend fun replaceInbox(rows: List<ConversationRow>) {
        val old = allConversations().associateBy { it.id }
        for (row in rows) {
            val known = old[row.id]
            put(
                if (known == null) row
                else {
                    val keptNickname = row.nickname ?: known.nickname
                    val keptTitle = if (!row.group && row.nickname == null && known.nickname != null) known.nickname else row.title
                    row.copy(
                        syncedChange = known.syncedChange, floorSeq = known.floorSeq, hasOlder = known.hasOlder,
                        deliveredSent = known.deliveredSent, readWanted = known.readWanted, readSent = known.readSent,
                        pinnedAt = if (row.pinned) (row.pinnedAt ?: known.pinnedAt) else null,
                        nickname = keptNickname,
                        title = keptTitle,
                    )
                },
            )
        }
        for (id in old.keys - rows.map { it.id }.toSet()) {
            deleteMessagesOf(id)
            deleteConversation(id)
        }
    }

    /** Stores the first page, or replaces history after a reset. */
    @Transaction
    suspend fun storeFirstPage(id: String, messages: List<MessageRow>, changeCounter: Long, more: Boolean) {
        rememberEdits(messages)
        putAll(messages)
        applyRestored()
        conversation(id)?.let {
            put(it.copy(syncedChange = changeCounter, floorSeq = messages.minOfOrNull { m -> m.seq ?: 0 } ?: 0, hasOlder = more))
        }
    }

    @Transaction
    suspend fun storeOlder(id: String, messages: List<MessageRow>, more: Boolean) {
        rememberEdits(messages)
        putAll(messages)
        applyRestored()
        conversation(id)?.let {
            put(it.copy(floorSeq = messages.minOfOrNull { m -> m.seq ?: 0 } ?: it.floorSeq, hasOlder = more))
        }
    }

    /** Changes to history older than what is loaded are left out; they are current when that page is loaded. */
    @Transaction
    suspend fun storeChanges(id: String, messages: List<MessageRow>, upTo: Long) {
        val row = conversation(id) ?: return
        val kept = messages.filter { (it.seq ?: 0) >= row.floorSeq }
        rememberEdits(kept)
        putAll(kept)
        applyRestored()
        if (upTo > row.syncedChange) put(row.copy(syncedChange = upTo))
    }

    /** A single answer from the server. Never overwrites something newer. */
    @Transaction
    suspend fun storeAnswer(row: MessageRow) {
        val known = message(row.id)
        if (known == null || known.state != MessageRow.STORED || known.changeSeq <= row.changeSeq) {
            rememberEdits(listOf(row))
            put(row)
            applyRestored()
        }
    }
}

@Database(
    entities = [
        ConversationRow::class, MessageRow::class, OwnerRow::class, RestoredRow::class, PersonRow::class,
        com.talkora.core.data.e2e.E2eLocalRow::class, com.talkora.core.data.e2e.E2eRecordRow::class,
        com.talkora.core.data.e2e.E2eSessionRow::class, com.talkora.core.data.e2e.E2eIdentityRow::class,
        com.talkora.core.data.e2e.E2eFileKeyRow::class, com.talkora.core.data.e2e.E2eOutgoingRow::class,
        MessageEditRow::class,
    ],
    version = 13,
    exportSchema = true,
)
internal abstract class LocalDatabase : RoomDatabase() {
    abstract fun chats(): ChatDao
    abstract fun e2e(): com.talkora.core.data.e2e.E2eDao

    companion object {
        /** Keeps what edited messages said before, on this phone only. */
        val toVersion13 = object : Migration(12, 13) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `message_edits` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`messageId` TEXT NOT NULL, `conversationId` TEXT NOT NULL, `text` TEXT NOT NULL, `replacedAt` INTEGER NOT NULL)",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_message_edits_messageId` ON `message_edits` (`messageId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_message_edits_conversationId` ON `message_edits` (`conversationId`)")
            }
        }

        /** Adds server-synced pinnedAt timestamp so pinned chat order stays locked across messages and devices. */
        val toVersion12 = object : Migration(11, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE conversations ADD COLUMN pinnedAt INTEGER")
                db.execSQL("UPDATE conversations SET pinnedAt = COALESCE(lastSentAt, 1) WHERE pinned = 1 AND pinnedAt IS NULL")
            }
        }

        /** Adds hot-path indices for reply quote backfill, waiting decrypts, stories, nicknames, restored, and outgoing. */
        val toVersion11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_conversations_kind` ON `conversations` (`kind`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_conversations_otherUserId` ON `conversations` (`otherUserId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_messages_replyToId` ON `messages` (`replyToId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_messages_type_unsent_hidden_sentAt` ON `messages` (`type`, `unsent`, `hidden`, `sentAt`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_restored_conversationId` ON `restored` (`conversationId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_e2e_outgoing_conversationId` ON `e2e_outgoing` (`conversationId`)")
            }
        }

        /** Adds group chats and the names of people in them. */
        val toVersion10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE conversations ADD COLUMN kind TEXT NOT NULL DEFAULT 'direct'")
                db.execSQL("ALTER TABLE conversations ADD COLUMN members TEXT")
                db.execSQL("ALTER TABLE conversations ADD COLUMN admin INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE conversations ADD COLUMN hasLeft INTEGER NOT NULL DEFAULT 0")
                db.execSQL("CREATE TABLE IF NOT EXISTS `people` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `avatarPath` TEXT, PRIMARY KEY(`id`))")
            }
        }

        /** Adds restored backups. */
        val toVersion9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `restored` (`id` TEXT NOT NULL, `conversationId` TEXT NOT NULL, `type` TEXT NOT NULL, `text` TEXT, `preview` TEXT, `media` TEXT, PRIMARY KEY(`id`))")
            }
        }

        val toVersion8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `e2e_file_keys` (`path` TEXT NOT NULL, `key` BLOB NOT NULL, `digest` BLOB NOT NULL, PRIMARY KEY(`path`))")
                db.execSQL("CREATE TABLE IF NOT EXISTS `e2e_outgoing` (`id` TEXT NOT NULL, `conversationId` TEXT NOT NULL, `content` TEXT NOT NULL, PRIMARY KEY(`id`))")
            }
        }

        /** Adds end-to-end encryption: this phone's keys and sessions, and which messages were encrypted. */
        val toVersion7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE messages ADD COLUMN encrypted INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE messages ADD COLUMN e2eTries INTEGER NOT NULL DEFAULT 0")
                db.execSQL("CREATE TABLE IF NOT EXISTS `e2e_local` (`key` INTEGER NOT NULL, `userId` TEXT NOT NULL, `deviceId` INTEGER NOT NULL, `registrationId` INTEGER NOT NULL, `identity` BLOB NOT NULL, `signedRotatedAt` INTEGER NOT NULL, PRIMARY KEY(`key`))")
                db.execSQL("CREATE TABLE IF NOT EXISTS `e2e_records` (`kind` TEXT NOT NULL, `id` INTEGER NOT NULL, `record` BLOB NOT NULL, PRIMARY KEY(`kind`, `id`))")
                db.execSQL("CREATE TABLE IF NOT EXISTS `e2e_sessions` (`name` TEXT NOT NULL, `device` INTEGER NOT NULL, `record` BLOB NOT NULL, PRIMARY KEY(`name`, `device`))")
                db.execSQL("CREATE TABLE IF NOT EXISTS `e2e_identities` (`name` TEXT NOT NULL, `device` INTEGER NOT NULL, `key` BLOB NOT NULL, `changed` INTEGER NOT NULL, PRIMARY KEY(`name`, `device`))")
            }
        }

        /** Adds link previews. */
        val toVersion6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE messages ADD COLUMN preview TEXT")
            }
        }

        /** Adds disappearing messages. */
        val toVersion5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE conversations ADD COLUMN disappearSeconds INTEGER")
                db.execSQL("ALTER TABLE messages ADD COLUMN expiresAt INTEGER")
            }
        }

        /** Adds pinned and starred messages. */
        val toVersion4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE conversations ADD COLUMN pinnedMessageId TEXT")
                db.execSQL("ALTER TABLE messages ADD COLUMN starred INTEGER NOT NULL DEFAULT 0")
            }
        }

        /** Adds requests and private names. */
        val toVersion3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE conversations ADD COLUMN accepted INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE conversations ADD COLUMN otherAccepted INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE conversations ADD COLUMN nickname TEXT")
                db.execSQL("ALTER TABLE conversations ADD COLUMN realName TEXT NOT NULL DEFAULT ''")
            }
        }

        /** Adds media. Messages still waiting to be sent are kept. */
        val toVersion2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE messages ADD COLUMN media TEXT")
                db.execSQL("ALTER TABLE messages ADD COLUMN localPath TEXT")
            }
        }
    }
}
