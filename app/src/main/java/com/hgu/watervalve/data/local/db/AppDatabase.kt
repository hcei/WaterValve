package com.hgu.watervalve.data.local.db

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.hgu.watervalve.domain.model.Device
import com.hgu.watervalve.domain.model.WaterRecord

@Database(
    entities = [Device::class, WaterRecord::class],
    version = 5,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun deviceDao(): DeviceDao
    abstract fun waterRecordDao(): WaterRecordDao

    companion object {
        val MIGRATION_4_5: Migration = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_device_isFavorite_displayOrder` ON `device` (`isFavorite`, `displayOrder`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_water_record_timestamp` ON `water_record` (`timestamp`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_water_record_deviceId_action_timestamp` ON `water_record` (`deviceId`, `action`, `timestamp`)"
                )
            }
        }
    }
}
