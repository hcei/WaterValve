package com.hgu.watervalve.data.local.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.hgu.watervalve.domain.model.WaterRecord
import kotlinx.coroutines.flow.Flow

@Dao
interface WaterRecordDao {
    @Query("SELECT * FROM water_record ORDER BY timestamp DESC")
    fun observeAll(): Flow<List<WaterRecord>>

    @Query("SELECT COUNT(*) FROM water_record WHERE deviceId = :deviceId AND action = 'open' AND result = 'success'")
    fun observeOpenCountByDevice(deviceId: String): Flow<Int>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(record: WaterRecord)

    @Query("DELETE FROM water_record")
    suspend fun deleteAll()
}
