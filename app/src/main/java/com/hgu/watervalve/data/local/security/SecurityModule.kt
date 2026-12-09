package com.hgu.watervalve.data.local.security

import com.hgu.watervalve.data.local.datastore.AuthSessionStore
import com.hgu.watervalve.data.local.datastore.DeviceSyncStateStore
import com.hgu.watervalve.data.local.datastore.SessionManager
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/** Phase 1 安全加密存储、防锁号键值存储与认证会话仓库的 Hilt 绑定模块。 */
@Module
@InstallIn(SingletonComponent::class)
abstract class SecurityModule {

    @Binds
    @Singleton
    abstract fun bindSecretCipher(impl: KeystoreCrypto): SecretCipher

    @Binds
    @Singleton
    abstract fun bindKeyValueStore(impl: SharedPreferencesKeyValueStore): KeyValueStore

    @Binds
    @Singleton
    abstract fun bindAuthSessionStore(impl: SessionManager): AuthSessionStore

    @Binds
    @Singleton
    abstract fun bindDeviceSyncStateStore(impl: SessionManager): DeviceSyncStateStore
}
