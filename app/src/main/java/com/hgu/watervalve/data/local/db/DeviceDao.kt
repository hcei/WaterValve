package com.hgu.watervalve.data.local.db

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import com.hgu.watervalve.domain.model.Device
import kotlinx.coroutines.flow.Flow

@Dao
interface DeviceDao {
    @Query("SELECT * FROM device ORDER BY isFavorite DESC, displayOrder ASC")
    fun observeAll(): Flow<List<Device>>

    @Query("SELECT * FROM device WHERE isFavorite = 1 ORDER BY displayOrder ASC")
    fun observeFavorites(): Flow<List<Device>>

    @Query("SELECT * FROM device WHERE id = :id")
    suspend fun getById(id: String): Device?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(device: Device)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(devices: List<Device>)

    @Update
    suspend fun update(device: Device)

    @Delete
    suspend fun delete(device: Device)

    @Query("SELECT MAX(displayOrder) FROM device")
    suspend fun getMaxDisplayOrder(): Int?

    /**
     * 批量重排用：更新单个收藏设备的 displayOrder。
     *
     * SQL 限定 `isFavorite = 1`，未收藏设备的 displayOrder 不受影响；
     * id 不存在或已取消收藏时本语句为空操作。由
     * [com.hgu.watervalve.data.repository.DeviceRepository.updateFavoriteOrder] 循环调用。
     */
    @Query("UPDATE device SET displayOrder = :displayOrder WHERE id = :id AND isFavorite = 1")
    suspend fun updateFavoriteDisplayOrder(id: String, displayOrder: Int)

    @Transaction
    suspend fun updateFavoriteOrderBatch(orderedIds: List<String>) {
        orderedIds.forEachIndexed { index, id ->
            updateFavoriteDisplayOrder(id, index)
        }
    }

    @Query("SELECT * FROM device ORDER BY displayOrder ASC")
    suspend fun getAllSync(): List<Device>

    @Query("DELETE FROM device")
    suspend fun deleteAll()

    @Transaction
    suspend fun replaceAll(devices: List<Device>) {
        if (getAllSync() == devices) return
        deleteAll()
        if (devices.isNotEmpty()) {
            upsertAll(devices)
        }
    }
}
