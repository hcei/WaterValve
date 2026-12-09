package com.hgu.watervalve.data.local.datastore

/**
 * 云端设备同步状态与封禁状态的持久化抽象，解耦 Android Context 以支撑纯 JVM 单测。
 */
interface DeviceSyncStateStore {
    suspend fun isDevicesDirty(): Boolean
    suspend fun setDevicesDirty(dirty: Boolean)
    suspend fun setBanned(banned: Boolean, reason: String = "")
}
