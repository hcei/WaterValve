package com.hgu.watervalve.widget

import com.hgu.watervalve.data.local.db.DeviceDao
import com.hgu.watervalve.data.repository.ValveControlRepository
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/**
 * Widget 组件的 Hilt 入口。
 *
 * GlanceAppWidget / ActionCallback 由框架反射构造，无法走构造注入，
 * 通过 EntryPointAccessors 手动获取依赖。
 */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface ValveWidgetEntryPoint {
    fun valveControlRepository(): ValveControlRepository
    fun deviceDao(): DeviceDao
}
