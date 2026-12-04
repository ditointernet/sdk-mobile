package br.com.dito.ditosdk.offline

import android.content.Context
import android.os.Build
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.O])
class DitoSqlHelperMigrationTest {

    private companion object {
        const val DB_NAME = "dito-offline-migration-test"
    }

    private lateinit var context: Context

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        context.deleteDatabase(DB_NAME)
    }

    @After
    fun tearDown() {
        context.deleteDatabase(DB_NAME)
    }

    @Test
    fun `migration 3 to 4 adds the click data column keeping pending clicks`() {
        openV3Database().use { db ->
            // Um clique já enfileirado, esperando reenvio.
            db.execSQL(
                "INSERT INTO notification (activityId, notificationId, identifier, retry) " +
                    "VALUES ('act1', 'notif1', 'user1', 2)"
            )

            OFFLINE_MIGRATION_3_4.migrate(db)

            // A fila é o que esta migração existe para preservar: destruí-la apagaria exatamente os
            // cliques que ainda não chegaram ao backend.
            db.query("SELECT activityId, retry, dataJson FROM notification WHERE notificationId = 'notif1'")
                .use { cursor ->
                    assertThat(cursor.moveToFirst()).isTrue()
                    assertThat(cursor.getString(0)).isEqualTo("act1")
                    assertThat(cursor.getInt(1)).isEqualTo(2)
                    assertThat(cursor.isNull(2)).isTrue()
                }
        }
    }

    @Test
    fun `migration 4 to 5 adds anonymous keeping pending events`() {
        openV4Database().use { db ->
            db.execSQL(
                "INSERT INTO event (activityId, action, timestamp, retry) VALUES ('act1', 'compra', 't', 2)"
            )
        }

        // Abrir pelo Room valida o schema migrado contra a entidade (tipo, NOT NULL e default).
        val room = Room.databaseBuilder(context, DitoSqlHelper::class.java, DB_NAME)
            .addMigrations(OFFLINE_MIGRATION_4_5, OFFLINE_MIGRATION_5_6, OFFLINE_MIGRATION_6_7, OFFLINE_MIGRATION_7_8)
            .allowMainThreadQueries()
            .build()
        try {
            val event = room.eventDao().getAll().single()
            assertThat(event.activityId).isEqualTo("act1")
            assertThat(event.retry).isEqualTo(2)
            assertThat(event.anonymous).isFalse()
        } finally {
            room.close()
        }
    }

    @Test
    fun `migration 5 to 6 adds log id and notification name keeping pending clicks`() {
        openV4Database().use { db ->
            db.execSQL(
                "INSERT INTO notification (activityId, notificationId, identifier, retry) " +
                    "VALUES ('act1', 'notif1', 'user1', 2)"
            )
            OFFLINE_MIGRATION_4_5.migrate(db)
            db.version = 5
        }

        val room = Room.databaseBuilder(context, DitoSqlHelper::class.java, DB_NAME)
            .addMigrations(OFFLINE_MIGRATION_5_6, OFFLINE_MIGRATION_6_7, OFFLINE_MIGRATION_7_8)
            .allowMainThreadQueries()
            .build()
        try {
            val click = room.notificationDao().getAll().single()
            assertThat(click.activityId).isEqualTo("act1")
            assertThat(click.retry).isEqualTo(2)
            assertThat(click.logId).isNull()
            assertThat(click.notificationName).isNull()
        } finally {
            room.close()
        }
    }

    @Test
    fun `migration 6 to 7 adds the owner keeping pending events`() {
        openV4Database().use { db ->
            OFFLINE_MIGRATION_4_5.migrate(db)
            OFFLINE_MIGRATION_5_6.migrate(db)
            db.execSQL(
                "INSERT INTO event (activityId, action, timestamp, retry, anonymous) VALUES ('act1', 'compra', 't', 2, 1)"
            )
            db.version = 6
        }

        val room = Room.databaseBuilder(context, DitoSqlHelper::class.java, DB_NAME)
            .addMigrations(OFFLINE_MIGRATION_6_7, OFFLINE_MIGRATION_7_8)
            .allowMainThreadQueries()
            .build()
        try {
            val event = room.eventDao().getAll().single()
            assertThat(event.activityId).isEqualTo("act1")
            assertThat(event.retry).isEqualTo(2)
            assertThat(event.anonymous).isTrue()
            assertThat(event.userId).isNull()
        } finally {
            room.close()
        }
    }

    @Test
    fun `migration 6 to 7 adds the click time keeping pending clicks`() {
        openV4Database().use { db ->
            OFFLINE_MIGRATION_4_5.migrate(db)
            OFFLINE_MIGRATION_5_6.migrate(db)
            db.execSQL(
                "INSERT INTO notification (activityId, notificationId, identifier, retry, logId) " +
                    "VALUES ('act1', 'notif1', 'user1', 2, 'log1')"
            )
            db.version = 6
        }

        val room = Room.databaseBuilder(context, DitoSqlHelper::class.java, DB_NAME)
            .addMigrations(OFFLINE_MIGRATION_6_7, OFFLINE_MIGRATION_7_8)
            .allowMainThreadQueries()
            .build()
        try {
            val click = room.notificationDao().getAll().single()
            assertThat(click.activityId).isEqualTo("act1")
            assertThat(click.retry).isEqualTo(2)
            assertThat(click.logId).isEqualTo("log1")
            assertThat(click.timestamp).isNull()
        } finally {
            room.close()
        }
    }

    @Test
    fun `migration 4 to 8 keeps pending events and clicks without key`() {
        openV4Database().use { db ->
            db.execSQL(
                "INSERT INTO event (activityId, action, timestamp, retry) VALUES ('act-e', 'venda', 't', 3)"
            )
            db.execSQL(
                "INSERT INTO notification (activityId, notificationId, identifier, retry, dataJson) " +
                    "VALUES ('act-n', 'notif1', 'user1', 2, '{\"action_id\":\"a\"}')"
            )
        }

        val room = Room.databaseBuilder(context, DitoSqlHelper::class.java, DB_NAME)
            .addMigrations(OFFLINE_MIGRATION_4_5, OFFLINE_MIGRATION_5_6, OFFLINE_MIGRATION_6_7, OFFLINE_MIGRATION_7_8)
            .allowMainThreadQueries()
            .build()
        try {
            val event = room.eventDao().getAll().single()
            assertThat(event.action).isEqualTo("venda")
            assertThat(event.retry).isEqualTo(3)
            assertThat(listOf(event.apiKey, event.secretFingerprint)).containsExactly(null, null)

            val notification = room.notificationDao().getAll().single()
            assertThat(notification.notificationId).isEqualTo("notif1")
            assertThat(notification.dataJson).isEqualTo("{\"action_id\":\"a\"}")
            assertThat(listOf(notification.apiKey, notification.secretFingerprint)).containsExactly(null, null)
        } finally {
            room.close()
        }
    }

    @Test
    fun `migration 7 to 8 adds the key and the queue time keeping owner, identify and click time`() {
        openV4Database().use { db ->
            OFFLINE_MIGRATION_4_5.migrate(db)
            OFFLINE_MIGRATION_5_6.migrate(db)
            OFFLINE_MIGRATION_6_7.migrate(db)
            db.execSQL(
                "INSERT INTO event (activityId, action, timestamp, retry, anonymous, userId) " +
                    "VALUES ('act-e', 'compra', 't', 1, 0, 'user1')"
            )
            db.execSQL(
                "INSERT INTO notification (activityId, notificationId, identifier, retry, timestamp) " +
                    "VALUES ('act-n', 'notif1', 'user1', 0, 'clicked')"
            )
            db.execSQL("INSERT INTO identify (_id, send) VALUES ('user1', 0)")
            db.version = 7
        }

        val room = Room.databaseBuilder(context, DitoSqlHelper::class.java, DB_NAME)
            .addMigrations(OFFLINE_MIGRATION_7_8)
            .allowMainThreadQueries()
            .build()
        try {
            val event = room.eventDao().getAll().single()
            assertThat(event.userId).isEqualTo("user1")
            assertThat(event.apiKey).isNull()
            assertThat(event.queuedAt).isNull()
            val notification = room.notificationDao().getAll().single()
            assertThat(notification.timestamp).isEqualTo("clicked")
            assertThat(notification.secretFingerprint).isNull()
            val identify = room.identifyDao().getAll().single()
            assertThat(identify._id).isEqualTo("user1")
            assertThat(identify.send).isFalse()
            assertThat(identify.apiKey).isNull()
        } finally {
            room.close()
        }
    }

    private fun openV4Database(): SupportSQLiteDatabase {
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(DB_NAME)
                .callback(object : SupportSQLiteOpenHelper.Callback(4) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(
                            "CREATE TABLE IF NOT EXISTS `identify` (`_id` TEXT NOT NULL, `name` TEXT, " +
                                "`email` TEXT, `gender` TEXT, `birthday` TEXT, `location` TEXT, " +
                                "`customDataJson` TEXT, `send` INTEGER NOT NULL, PRIMARY KEY(`_id`))"
                        )
                        db.execSQL(
                            "CREATE TABLE IF NOT EXISTS `event` (`_id` INTEGER PRIMARY KEY AUTOINCREMENT, " +
                                "`activityId` TEXT NOT NULL, `action` TEXT NOT NULL, `revenue` REAL, " +
                                "`dataJson` TEXT, `timestamp` TEXT NOT NULL, `retry` INTEGER NOT NULL)"
                        )
                        db.execSQL(
                            "CREATE TABLE IF NOT EXISTS `notification` (`_id` INTEGER PRIMARY KEY AUTOINCREMENT, " +
                                "`activityId` TEXT NOT NULL, `notificationId` TEXT NOT NULL, " +
                                "`identifier` TEXT NOT NULL, `retry` INTEGER NOT NULL, `dataJson` TEXT)"
                        )
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )
        return helper.writableDatabase
    }

    private fun openV3Database(): SupportSQLiteDatabase {
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(DB_NAME)
                .callback(object : SupportSQLiteOpenHelper.Callback(3) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        // Schema da v3 exatamente como o Room o cria, para que o ALTER TABLE da
                        // migração seja exercitado contra a tabela real, não contra uma aproximação.
                        db.execSQL(
                            """
                            CREATE TABLE IF NOT EXISTS `notification` (
                                `_id` INTEGER PRIMARY KEY AUTOINCREMENT,
                                `activityId` TEXT NOT NULL,
                                `notificationId` TEXT NOT NULL,
                                `identifier` TEXT NOT NULL,
                                `retry` INTEGER NOT NULL
                            )
                            """.trimIndent()
                        )
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )
        return helper.writableDatabase
    }
}
