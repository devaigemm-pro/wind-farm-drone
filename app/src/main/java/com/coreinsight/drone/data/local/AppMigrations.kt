package com.coreinsight.drone.data.local

import androidx.room.migration.Migration

/**
 * Explicit Room migrations. Add one per schema bump starting at v13, e.g.:
 *
 *     val MIGRATION_13_14 = object : Migration(13, 14) {
 *         override fun migrate(db: SupportSQLiteDatabase) { db.execSQL("ALTER TABLE ...") }
 *     }
 *
 * and append it to [ALL]. The sync queue tables hold photos not yet uploaded, so
 * migrations must preserve them. Schemas are exported to app/schemas.
 */
object AppMigrations {
    val ALL: Array<Migration> = arrayOf()
}
