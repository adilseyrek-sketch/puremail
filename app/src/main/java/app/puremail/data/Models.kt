package app.puremail.data

import android.content.Context
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "accounts")
data class Account(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val email: String,
    val displayName: String,
    val username: String,
    val imapHost: String,
    val imapPort: Int,
    val imapSecurity: String, // "SSL" oder "STARTTLS"
    val smtpHost: String,
    val smtpPort: Int,
    val smtpSecurity: String, // "SSL" oder "STARTTLS"
    val appendSent: Boolean,
    val color: Int,
    @ColumnInfo(defaultValue = "PASSWORD")
    val authType: String = "PASSWORD", // "PASSWORD" oder "OAUTH_MS"
    @ColumnInfo(defaultValue = "0")
    val push: Boolean = false // sofortige Benachrichtigung per IMAP IDLE
)

@Entity(tableName = "folders", primaryKeys = ["accountId", "path"])
data class FolderEntity(
    val accountId: Long,
    val path: String,
    val name: String,
    val role: String, // INBOX, SENT, DRAFTS, TRASH, SPAM, ARCHIVE, OTHER
    val sortOrder: Int
)

@Entity(
    tableName = "messages",
    indices = [
        Index(value = ["accountId", "folder", "uid"], unique = true),
        Index(value = ["date"])
    ]
)
data class MessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val accountId: Long,
    val folder: String,
    val uid: Long,
    val subject: String,
    val fromName: String,
    val fromAddr: String,
    val toText: String,
    val date: Long,
    val seen: Boolean,
    val flagged: Boolean,
    val hasAttachments: Boolean,
    val bodyText: String? = null,
    val bodyHtml: String? = null,
    val attachmentsJson: String? = null,
    val messageIdHeader: String? = null,
    val referencesHeader: String? = null
)

@Entity(tableName = "addresses")
data class AddressEntity(
    @PrimaryKey val address: String,
    val name: String?,
    val useCount: Int,
    val lastUsed: Long
)

@Entity(tableName = "vips")
data class Vip(@PrimaryKey val address: String)

data class AddressRow(val address: String, val name: String?)

data class UnreadRow(val accountId: Long, val folder: String, val n: Int)

@Dao
interface AccountDao {
    @Query("SELECT * FROM accounts ORDER BY id")
    fun all(): Flow<List<Account>>

    @Query("SELECT * FROM accounts ORDER BY id")
    suspend fun allNow(): List<Account>

    @Query("SELECT * FROM accounts WHERE id = :id")
    suspend fun get(id: Long): Account?

    @Insert
    suspend fun insert(account: Account): Long

    @Update
    suspend fun update(account: Account)

    @Query("UPDATE accounts SET push = :push WHERE id = :id")
    suspend fun setPush(id: Long, push: Boolean)

    @Query("DELETE FROM accounts WHERE id = :id")
    suspend fun delete(id: Long)
}

@Dao
interface FolderDao {
    @Query("SELECT * FROM folders ORDER BY accountId, sortOrder, name")
    fun all(): Flow<List<FolderEntity>>

    @Query("SELECT * FROM folders WHERE accountId = :accountId")
    suspend fun forAccountNow(accountId: Long): List<FolderEntity>

    @Query("DELETE FROM folders WHERE accountId = :accountId")
    suspend fun deleteForAccount(accountId: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(list: List<FolderEntity>)
}

/**
 * Spalten für Listen: alles außer den Mailtexten und der Anhangliste. Die Texte werden nur beim
 * Öffnen einer Mail gelesen. Mit SELECT * lud jede Listenaktualisierung (jede neue Mail, jedes
 * Vorabladen) alle gespeicherten Texte des Ordners bzw. aller Posteingänge in den Speicher.
 */
const val LIST_COLUMNS = "id, accountId, folder, uid, subject, fromName, fromAddr, toText, date, seen, flagged, " +
    "hasAttachments, NULL AS bodyText, NULL AS bodyHtml, NULL AS attachmentsJson, messageIdHeader, referencesHeader"

@Dao
interface MessageDao {
    @Query("SELECT " + LIST_COLUMNS + " FROM messages WHERE accountId = :accountId AND folder = :folder ORDER BY date DESC")
    fun forFolder(accountId: Long, folder: String): Flow<List<MessageEntity>>

    @Query("SELECT " + LIST_COLUMNS + " FROM messages WHERE folder = 'INBOX' ORDER BY date DESC")
    fun allInboxes(): Flow<List<MessageEntity>>

    @Query("SELECT accountId AS accountId, folder AS folder, COUNT(*) AS n FROM messages WHERE seen = 0 GROUP BY accountId, folder")
    fun unreadRows(): Flow<List<UnreadRow>>

    @Query("SELECT * FROM messages WHERE id = :id")
    suspend fun get(id: Long): MessageEntity?

    @Query("SELECT id FROM messages WHERE accountId = :accountId AND folder = :folder AND bodyText IS NULL ORDER BY date DESC LIMIT :limit")
    suspend fun withoutBody(accountId: Long, folder: String, limit: Int): List<Long>

    @Query("SELECT uid FROM messages WHERE accountId = :accountId AND folder = :folder")
    suspend fun uids(accountId: Long, folder: String): List<Long>

    /**
     * Volltextsuche auf dem Gerät: Betreff, Absender, Empfänger und Mailtext (sofern schon geladen).
     * accountId null: alle Konten (gemeinsamer Posteingang).
     */
    @Query(
        "SELECT id FROM messages WHERE (:accountId IS NULL OR accountId = :accountId) AND folder = :folder AND (" +
            "subject LIKE :p ESCAPE '\\' OR fromName LIKE :p ESCAPE '\\' OR fromAddr LIKE :p ESCAPE '\\' OR " +
            "toText LIKE :p ESCAPE '\\' OR bodyText LIKE :p ESCAPE '\\' OR " +
            "((bodyText IS NULL OR bodyText = '') AND bodyHtml LIKE :p ESCAPE '\\'))"
    )
    suspend fun searchIds(accountId: Long?, folder: String, p: String): List<Long>

    @Query("SELECT id FROM messages WHERE accountId = :accountId AND folder = :folder AND uid = :uid LIMIT 1")
    suspend fun idFor(accountId: Long, folder: String, uid: Long): Long?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(list: List<MessageEntity>)

    @Query("UPDATE messages SET seen = :seen WHERE id = :id")
    suspend fun setSeen(id: Long, seen: Boolean)

    @Query("UPDATE messages SET flagged = :flagged WHERE id = :id")
    suspend fun setFlagged(id: Long, flagged: Boolean)

    @Query("UPDATE messages SET seen = :seen, flagged = :flagged WHERE accountId = :accountId AND folder = :folder AND uid = :uid")
    suspend fun updateFlags(accountId: Long, folder: String, uid: Long, seen: Boolean, flagged: Boolean)

    @Query("UPDATE messages SET bodyText = :text, bodyHtml = :html, attachmentsJson = :att, hasAttachments = :has, messageIdHeader = :mid, referencesHeader = :refs WHERE id = :id")
    suspend fun setBody(id: Long, text: String, html: String?, att: String, has: Boolean, mid: String?, refs: String?)

    @Query("DELETE FROM messages WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM messages WHERE accountId = :accountId AND folder = :folder AND uid IN (:uids)")
    suspend fun deleteUids(accountId: Long, folder: String, uids: List<Long>)

    @Query("DELETE FROM messages WHERE accountId = :accountId")
    suspend fun deleteForAccount(accountId: Long)
}

@Dao
interface AddressDao {
    @Query("SELECT * FROM addresses WHERE address LIKE '%' || :q || '%' OR name LIKE '%' || :q || '%' ORDER BY useCount DESC, lastUsed DESC LIMIT 20")
    suspend fun search(q: String): List<AddressEntity>

    @Query("SELECT DISTINCT fromAddr AS address, fromName AS name FROM messages WHERE fromAddr LIKE '%' || :q || '%' OR fromName LIKE '%' || :q || '%' LIMIT 20")
    suspend fun searchSenders(q: String): List<AddressRow>

    @Query("SELECT * FROM addresses WHERE address = :address")
    suspend fun get(address: String): AddressEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: AddressEntity)
}

@Dao
interface VipDao {
    @Query("SELECT * FROM vips ORDER BY address")
    fun all(): Flow<List<Vip>>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun add(vip: Vip)

    @Query("SELECT COUNT(*) FROM vips WHERE address = :address")
    suspend fun count(address: String): Int

    @Query("DELETE FROM vips WHERE address = :address")
    suspend fun remove(address: String)
}

@Database(
    entities = [Account::class, FolderEntity::class, MessageEntity::class, AddressEntity::class, Vip::class],
    version = 4,
    exportSchema = false
)
abstract class AppDb : RoomDatabase() {
    abstract fun accounts(): AccountDao
    abstract fun folders(): FolderDao
    abstract fun messages(): MessageDao
    abstract fun addresses(): AddressDao
    abstract fun vips(): VipDao

    companion object {
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE accounts ADD COLUMN authType TEXT NOT NULL DEFAULT 'PASSWORD'")
            }
        }

        // 0.3: Anhang-Erkennung geändert -> zwischengespeicherte Nachrichten neu laden
        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("DELETE FROM messages")
            }
        }

        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE accounts ADD COLUMN push INTEGER NOT NULL DEFAULT 0")
            }
        }

        fun build(ctx: Context): AppDb =
            Room.databaseBuilder(ctx.applicationContext, AppDb::class.java, "puremail.db")
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
                .build()
    }
}
