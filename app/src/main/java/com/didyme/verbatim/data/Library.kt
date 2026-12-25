package com.didyme.verbatim.data

import android.content.Context
import androidx.room.*
import kotlinx.coroutines.flow.Flow

enum class RecordingState { RECORDING, ENCODING, TRANSCRIBING, DONE, INTERRUPTED, FAILED }
enum class Pass { LIVE, FINAL }

/** Un enregistrement (micro) ou un fichier importé. [audioFile] est relatif à filesDir/audio. */
@Entity(tableName = "recording")
data class Recording(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val createdAt: Long,
    val durationMs: Long = 0,
    val language: String,
    val audioFile: String,
    val imported: Boolean = false,
    val state: RecordingState,
    val liveModel: String? = null,
    val finalModel: String? = null,
    /** Avancement de la passe finale (ms d'audio traitées), pour reprendre après interruption. */
    val finalProgressMs: Long = 0,
    val error: String? = null,
    /** Langue de traduction choisie (pendant l'enregistrement ou à la lecture), ou null. */
    val translateTo: String? = null,
    /**
     * Langue détectée (v0.9) : [language] est alors la langue la plus parlée, et chaque segment
     * porte la sienne ([SegmentRow.lang]).
     */
    @ColumnInfo(defaultValue = "0") val autoLanguage: Boolean = false,
    /**
     * Conversation gardée (v0.14) : langue de l'interlocuteur ; [language] est la mienne. Il n'y a alors
     * pas de son ([audioFile] vide) et chaque phrase porte son côté ([SegmentRow.side]). Sinon null.
     */
    val conversationWith: String? = null,
)

/** Un segment de texte horodaté. La passe finale remplace la passe live une fois terminée. */
@Entity(
    tableName = "segment",
    foreignKeys = [ForeignKey(entity = Recording::class, parentColumns = ["id"], childColumns = ["recordingId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("recordingId", "pass", "startMs")],
)
data class SegmentRow(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val recordingId: Long,
    val pass: Pass,
    val startMs: Long,
    val endMs: Long,
    val text: String,
    /** Langue détectée du segment (enregistrement en langue détectée), sinon null = [Recording.language]. */
    val lang: String? = null,
    /** Conversation : 0 = moi, 1 = l'interlocuteur ; null pour un enregistrement. */
    val side: Int? = null,
)

/**
 * Traduction d'un segment dans une langue. Effacée avec son segment (passe finale relancée,
 * enregistrement supprimé) ; [engine] = Translator.code : "bergamot", "gemma" (TranslateGemma) ou "gemma-g6" (Gemma sur le Tensor G6).
 */
@Entity(
    tableName = "translation",
    foreignKeys = [ForeignKey(entity = SegmentRow::class, parentColumns = ["id"], childColumns = ["segmentId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index(value = ["segmentId", "lang"], unique = true)],
)
data class TranslationRow(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val segmentId: Long,
    val lang: String,
    val engine: String,
    val text: String,
)

/**
 * Résumé d'un enregistrement (un seul, le dernier fait), par Gemma 4 E2B via LiteRT-LM.
 * [kind] = SummaryKind.name ; [engine] = "g6", "gpu" ou "cpu" ; [sourceHash] = empreinte du texte résumé,
 * pour signaler qu'une correction ou une retranscription l'a rendu obsolète.
 */
@Entity(
    tableName = "summary",
    foreignKeys = [ForeignKey(entity = Recording::class, parentColumns = ["id"], childColumns = ["recordingId"], onDelete = ForeignKey.CASCADE)],
)
data class SummaryRow(
    @PrimaryKey val recordingId: Long,
    val kind: String,
    val lang: String,
    val engine: String,
    val text: String,
    val seconds: Double,
    val sourceHash: Long,
    val createdAt: Long,
)

/** Index plein texte (FTS4, tokeniseur unicode61 : insensible à la casse et aux accents). */
@Fts4(contentEntity = SegmentRow::class, tokenizer = FtsOptions.TOKENIZER_UNICODE61, tokenizerArgs = ["remove_diacritics=2"])
@Entity(tableName = "segment_fts")
data class SegmentFts(val text: String)

/** Repère posé pendant l'enregistrement ou la lecture. */
@Entity(
    tableName = "bookmark",
    foreignKeys = [ForeignKey(entity = Recording::class, parentColumns = ["id"], childColumns = ["recordingId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("recordingId")],
)
data class Bookmark(@PrimaryKey(autoGenerate = true) val id: Long = 0, val recordingId: Long, val atMs: Long)

/** Ligne de la bibliothèque : l'enregistrement, le début de son texte (finale si elle existe) et, pour une conversation, son nombre de phrases. */
data class RecordingItem(@Embedded val recording: Recording, val snippet: String?, val phrases: Int = 0)

data class SearchHit(val recordingId: Long, val title: String, val startMs: Long, val text: String, val createdAt: Long = 0)

/** Une phrase d'une conversation gardée : ce qui a été dit ([text], en [lang]) et sa traduction pour l'autre. */
data class Phrase(val id: Long, val recordingId: Long, val side: Int, val lang: String, val text: String, val translation: String?, val startMs: Long) {
    /** La phrase telle que je la lis : mes mots, ou la traduction de ceux de l'autre. */
    val mine: String get() = if (side == 0) text else translation ?: text
    /** La même, dans l'autre langue ; null s'il n'y a rien de plus à montrer. */
    val theirs: String? get() = if (side == 0) translation else text.takeIf { translation != null }
}

/** Une phrase à garder, avec sa traduction. */
data class KeptPhrase(val row: SegmentRow, val translation: TranslationRow?)

class Converters {
    @TypeConverter fun state(v: RecordingState) = v.name
    @TypeConverter fun state(v: String) = RecordingState.valueOf(v)
    @TypeConverter fun pass(v: Pass) = v.name
    @TypeConverter fun pass(v: String) = Pass.valueOf(v)
}

@Dao
interface LibraryDao {
    @Insert suspend fun insert(r: Recording): Long
    @Update suspend fun update(r: Recording)
    @Query("SELECT * FROM recording WHERE id = :id") suspend fun get(id: Long): Recording?
    @Query("SELECT * FROM recording WHERE id = :id") fun observe(id: Long): Flow<Recording?>
    @Query("SELECT * FROM recording ORDER BY createdAt DESC") fun all(): Flow<List<Recording>>
    @Query("SELECT * FROM recording WHERE state IN ('RECORDING', 'ENCODING', 'TRANSCRIBING')") suspend fun unfinished(): List<Recording>
    @Query("DELETE FROM recording WHERE id = :id") suspend fun delete(id: Long)
    @Query("UPDATE recording SET title = :title WHERE id = :id") suspend fun rename(id: Long, title: String)

    @Query(
        """SELECT r.*, (SELECT CASE WHEN s.side = 1 THEN COALESCE((SELECT t.text FROM translation t WHERE t.segmentId = s.id LIMIT 1), s.text) ELSE s.text END
                          FROM segment s WHERE s.recordingId = r.id
                          ORDER BY CASE WHEN s.pass = 'FINAL' THEN 0 ELSE 1 END, s.startMs LIMIT 1) AS snippet,
                  CASE WHEN r.conversationWith IS NULL THEN 0 ELSE (SELECT COUNT(*) FROM segment s WHERE s.recordingId = r.id) END AS phrases
           FROM recording r ORDER BY r.createdAt DESC""",
    )
    fun items(): Flow<List<RecordingItem>>

    @Query("UPDATE segment SET text = :text WHERE id = :id") suspend fun editSegment(id: Long, text: String)
    @Query("UPDATE recording SET translateTo = :lang WHERE id = :id") suspend fun setTranslateTo(id: Long, lang: String?)
    @Query("UPDATE recording SET language = :lang WHERE id = :id") suspend fun setLanguage(id: Long, lang: String)
    @Query("UPDATE segment SET lang = :lang WHERE id = :id") suspend fun setSegmentLang(id: Long, lang: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsert(t: TranslationRow): Long
    @Query("SELECT t.* FROM translation t JOIN segment s ON s.id = t.segmentId WHERE s.recordingId = :id AND t.lang = :lang")
    fun translations(id: Long, lang: String): Flow<List<TranslationRow>>
    @Query("SELECT t.* FROM translation t JOIN segment s ON s.id = t.segmentId WHERE s.recordingId = :id AND t.lang = :lang")
    suspend fun translationsNow(id: Long, lang: String): List<TranslationRow>
    @Query("DELETE FROM translation WHERE segmentId = :segmentId") suspend fun clearTranslation(segmentId: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsert(s: SummaryRow)
    @Query("SELECT * FROM summary WHERE recordingId = :id") fun summary(id: Long): Flow<SummaryRow?>
    @Query("SELECT * FROM segment WHERE recordingId = :id AND pass = :pass ORDER BY startMs") suspend fun segmentsNow(id: Long, pass: Pass): List<SegmentRow>
    /** Segments d'une passe sans traduction dans [lang] (ou traduits par un autre moteur que [engine], si donné). */
    @Query(
        """SELECT * FROM segment WHERE recordingId = :id AND pass = :pass
             AND id NOT IN (SELECT segmentId FROM translation WHERE lang = :lang AND (:engine IS NULL OR engine = :engine))
           ORDER BY startMs""",
    )
    suspend fun untranslated(id: Long, pass: Pass, lang: String, engine: String? = null): List<SegmentRow>

    @Insert suspend fun insert(b: Bookmark): Long
    @Query("DELETE FROM bookmark WHERE id = :id") suspend fun deleteBookmark(id: Long)
    @Query("SELECT * FROM bookmark WHERE recordingId = :id ORDER BY atMs") fun bookmarks(id: Long): Flow<List<Bookmark>>

    @Insert suspend fun insert(s: SegmentRow): Long
    @Query("SELECT * FROM segment WHERE recordingId = :id AND pass = :pass ORDER BY startMs") fun segments(id: Long, pass: Pass): Flow<List<SegmentRow>>
    @Query("DELETE FROM segment WHERE recordingId = :id AND pass = :pass") suspend fun clear(id: Long, pass: Pass)
    @Query("DELETE FROM segment WHERE recordingId = :id AND pass = :pass AND startMs >= :fromMs") suspend fun clearFrom(id: Long, pass: Pass, fromMs: Long)

    @Query(
        """SELECT s.recordingId AS recordingId, r.title AS title, s.startMs AS startMs, s.text AS text, r.createdAt AS createdAt
           FROM segment s JOIN segment_fts f ON s.id = f.rowid JOIN recording r ON r.id = s.recordingId
           WHERE segment_fts MATCH :query AND r.conversationWith IS NULL
             AND s.pass = CASE WHEN EXISTS (SELECT 1 FROM segment x WHERE x.recordingId = s.recordingId AND x.pass = 'FINAL') THEN 'FINAL' ELSE 'LIVE' END
           ORDER BY r.createdAt DESC, s.startMs LIMIT 200""",
    )
    suspend fun search(query: String): List<SearchHit>

    /** Comme [search], pour un texte sans espaces (chinois) : [part] n'importe où dans la phrase. */
    @Query(
        """SELECT s.recordingId AS recordingId, r.title AS title, s.startMs AS startMs, s.text AS text, r.createdAt AS createdAt
           FROM segment s JOIN recording r ON r.id = s.recordingId
           WHERE instr(s.text, :part) > 0 AND r.conversationWith IS NULL
             AND s.pass = CASE WHEN EXISTS (SELECT 1 FROM segment x WHERE x.recordingId = s.recordingId AND x.pass = 'FINAL') THEN 'FINAL' ELSE 'LIVE' END
           ORDER BY r.createdAt DESC, s.startMs""",
    )
    suspend fun containing(part: String): List<SearchHit>

    @Query("SELECT $PHRASE WHERE s.recordingId = :id ORDER BY s.startMs, s.id") fun phrases(id: Long): Flow<List<Phrase>>
    @Query("SELECT $PHRASE WHERE s.recordingId = :id ORDER BY s.startMs, s.id") suspend fun phrasesNow(id: Long): List<Phrase>
    @Query("SELECT $PHRASE JOIN recording r ON r.id = s.recordingId WHERE r.conversationWith IS NOT NULL ORDER BY s.startMs, s.id") suspend fun allPhrases(): List<Phrase>
    @Query("SELECT * FROM recording WHERE conversationWith IS NOT NULL") suspend fun conversations(): List<Recording>

    /** Garde une conversation : tout ou rien. */
    @Transaction
    suspend fun keep(r: Recording, phrases: List<KeptPhrase>): Long {
        val id = insert(r)
        for (p in phrases) {
            val seg = insert(p.row.copy(recordingId = id))
            p.translation?.let { upsert(it.copy(segmentId = seg)) }
        }
        return id
    }
}

/** Colonnes et jointure de [Phrase] : une conversation n'a qu'une traduction par phrase. */
private const val PHRASE = "s.id AS id, s.recordingId AS recordingId, s.side AS side, s.lang AS lang, s.text AS text, t.text AS translation, s.startMs AS startMs " +
    "FROM segment s LEFT JOIN translation t ON t.segmentId = s.id"

@Database(entities = [Recording::class, SegmentRow::class, SegmentFts::class, Bookmark::class, TranslationRow::class, SummaryRow::class], version = 6, exportSchema = false)
@TypeConverters(Converters::class)
abstract class LibraryDb : RoomDatabase() {
    abstract fun dao(): LibraryDao

    companion object {
        /** v0.3 : repères. Jamais de migration destructive : ce sont les enregistrements de l'utilisateur. */
        val MIGRATION_1_2 = object : androidx.room.migration.Migration(1, 2) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `bookmark` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `recordingId` INTEGER NOT NULL, `atMs` INTEGER NOT NULL, FOREIGN KEY(`recordingId`) REFERENCES `recording`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_bookmark_recordingId` ON `bookmark` (`recordingId`)")
            }
        }

        /** v0.5 : traductions. */
        val MIGRATION_2_3 = object : androidx.room.migration.Migration(2, 3) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `recording` ADD COLUMN `translateTo` TEXT")
                db.execSQL("CREATE TABLE IF NOT EXISTS `translation` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `segmentId` INTEGER NOT NULL, `lang` TEXT NOT NULL, `engine` TEXT NOT NULL, `text` TEXT NOT NULL, FOREIGN KEY(`segmentId`) REFERENCES `segment`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_translation_segmentId_lang` ON `translation` (`segmentId`, `lang`)")
            }
        }

        /** v0.7 : résumés. */
        val MIGRATION_3_4 = object : androidx.room.migration.Migration(3, 4) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `summary` (`recordingId` INTEGER NOT NULL, `kind` TEXT NOT NULL, `lang` TEXT NOT NULL, `engine` TEXT NOT NULL, `text` TEXT NOT NULL, `seconds` REAL NOT NULL, `sourceHash` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`recordingId`), FOREIGN KEY(`recordingId`) REFERENCES `recording`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)")
            }
        }

        /** v0.9 : langue détectée, par segment. */
        val MIGRATION_4_5 = object : androidx.room.migration.Migration(4, 5) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `recording` ADD COLUMN `autoLanguage` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `segment` ADD COLUMN `lang` TEXT")
            }
        }

        /** v0.14 : conversations gardées. */
        val MIGRATION_5_6 = object : androidx.room.migration.Migration(5, 6) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `recording` ADD COLUMN `conversationWith` TEXT")
                db.execSQL("ALTER TABLE `segment` ADD COLUMN `side` INTEGER")
            }
        }

        @Volatile private var instance: LibraryDb? = null
        fun get(context: Context): LibraryDb = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, LibraryDb::class.java, "library.db")
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6)
                .build().also { instance = it }
        }
    }
}
