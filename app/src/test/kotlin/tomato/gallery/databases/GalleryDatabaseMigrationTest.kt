package tomato.gallery.databases

import androidx.sqlite.db.SupportSQLiteDatabase
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.lang.reflect.Proxy
import java.sql.Connection
import java.sql.DriverManager

/** Runs the real migration SQL against an in-memory SQLite, starting from the version 4 tables. */
class GalleryDatabaseMigrationTest {
    private lateinit var connection: Connection

    // migrations only use execSQL(String); anything else should fail the test
    private val database by lazy {
        Proxy.newProxyInstance(
            javaClass.classLoader, arrayOf(SupportSQLiteDatabase::class.java)
        ) { _, method, args ->
            check(method.name == "execSQL" && args.size == 1) { "Unexpected call: ${method.name}" }
            execute(args[0] as String)
            null
        } as SupportSQLiteDatabase
    }

    @Before
    fun createVersion4() {
        connection = DriverManager.getConnection("jdbc:sqlite::memory:")
        execute(
            "CREATE TABLE `directories` (`id` INTEGER PRIMARY KEY AUTOINCREMENT, `path` TEXT NOT NULL, `thumbnail` TEXT NOT NULL, " +
                "`filename` TEXT NOT NULL, `media_count` INTEGER NOT NULL, `last_modified` INTEGER NOT NULL, `date_taken` INTEGER NOT NULL, " +
                "`size` INTEGER NOT NULL, `location` INTEGER NOT NULL, `media_types` INTEGER NOT NULL)"
        )
        execute(
            "CREATE TABLE `media` (`id` INTEGER PRIMARY KEY AUTOINCREMENT, `filename` TEXT NOT NULL, `full_path` TEXT NOT NULL, " +
                "`parent_path` TEXT NOT NULL, `last_modified` INTEGER NOT NULL, `date_taken` INTEGER NOT NULL, `size` INTEGER NOT NULL, " +
                "`type` INTEGER NOT NULL, `is_favorite` INTEGER NOT NULL, `deleted_ts` INTEGER NOT NULL)"
        )
    }

    @After
    fun close() = connection.close()

    @Test
    fun migrationsFormAnUnbrokenChainToTheCurrentVersion() {
        val steps = GalleryDatabase.MIGRATIONS.map { it.startVersion to it.endVersion }
        assertEquals((4 until GALLERY_DB_VERSION).map { it to it + 1 }, steps)
    }

    @Test
    fun migratedTablesHaveTheColumnsTheEntitiesExpect() {
        migrate(4, GALLERY_DB_VERSION)
        assertEquals(
            setOf("id", "path", "thumbnail", "filename", "media_count", "last_modified", "date_taken", "size", "location", "media_types", "sort_value"),
            columns("directories")
        )
        assertEquals(
            setOf(
                "id", "filename", "full_path", "parent_path", "last_modified", "date_taken", "size", "type", "video_duration", "is_favorite",
                "deleted_ts", "media_store_id"
            ),
            columns("media")
        )
        assertEquals(setOf("id", "widget_id", "folder_path"), columns("widgets"))
        assertEquals(setOf("id", "full_path", "filename", "parent_path", "date_taken", "last_fixed", "last_modified"), columns("date_takens"))
        assertEquals(setOf("id", "full_path", "filename", "parent_path"), columns("favorites"))
        assertEquals(setOf("id", "full_path", "tag"), columns("media_tags"))
    }

    @Test
    fun mediaAndFavoritesSurvive() {
        execute(
            "INSERT INTO media (filename, full_path, parent_path, last_modified, date_taken, size, type, is_favorite, deleted_ts) " +
                "VALUES ('a.jpg', '/sd/a.jpg', '/sd', 1, 2, 3, 1, 1, 0)"
        )
        migrate(4, 7)
        execute("INSERT INTO favorites (full_path, filename, parent_path) VALUES ('/sd/a.jpg', 'a.jpg', '/sd')")
        migrate(7, GALLERY_DB_VERSION)

        assertEquals(1, count("media WHERE full_path = '/sd/a.jpg' AND is_favorite = 1 AND media_store_id = 0"))
        assertEquals(1, count("favorites WHERE full_path = '/sd/a.jpg'"))
    }

    private fun migrate(from: Int, to: Int) {
        GalleryDatabase.MIGRATIONS.filter { it.startVersion >= from && it.endVersion <= to }.forEach { it.migrate(database) }
    }

    private fun execute(sql: String) {
        connection.createStatement().use { it.executeUpdate(sql) }
    }

    private fun columns(table: String): Set<String> {
        connection.createStatement().use { statement ->
            val rows = statement.executeQuery("PRAGMA table_info(`$table`)")
            val names = HashSet<String>()
            while (rows.next()) {
                names.add(rows.getString("name"))
            }
            return names
        }
    }

    private fun count(fromClause: String): Int {
        connection.createStatement().use { statement ->
            val rows = statement.executeQuery("SELECT COUNT(*) FROM $fromClause")
            rows.next()
            return rows.getInt(1)
        }
    }
}
