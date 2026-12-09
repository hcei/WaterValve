package com.hgu.watervalve.di

import android.content.Context
import androidx.room.Room
import com.hgu.watervalve.BuildConfig
import com.hgu.watervalve.data.local.db.AppDatabase
import com.hgu.watervalve.data.local.db.DeviceDao
import com.hgu.watervalve.data.local.db.WaterRecordDao
import com.hgu.watervalve.data.remote.api.DeviceSyncApiService
import com.hgu.watervalve.data.remote.api.UpdateApiService
import com.hgu.watervalve.data.remote.api.UwcApiService
import com.hgu.watervalve.data.remote.cookie.SessionCookieJar
import com.hgu.watervalve.util.Constants
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.util.concurrent.TimeUnit
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object AppModule {

    @Provides
    @Singleton
    fun provideSharedConnectionPool(): ConnectionPool = ConnectionPool()

    @Provides
    @Singleton
    fun provideSharedDispatcher(): Dispatcher = Dispatcher()

    @Provides
    @Singleton
    @UwcClient
    fun provideOkHttpClient(
        cookieJar: SessionCookieJar,
        connectionPool: ConnectionPool,
        dispatcher: Dispatcher,
    ): OkHttpClient {
        return OkHttpClient.Builder()
            .connectionPool(connectionPool)
            .dispatcher(dispatcher)
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .callTimeout(25, TimeUnit.SECONDS)
            .cookieJar(cookieJar)
            .addInterceptor(HttpLoggingInterceptor().apply {
                // release 包禁止输出 BODY 日志（含 Token/SESSION），仅 DEBUG 开启
                level = if (BuildConfig.DEBUG) {
                    HttpLoggingInterceptor.Level.BODY
                } else {
                    HttpLoggingInterceptor.Level.NONE
                }
            })
            .build()
    }

    /**
     * 校园 CAS 原生认证专用客户端：全新 Builder 构建（严禁从 `@UwcClient` 派生以免继承 `Level.BODY` 与持久化 Jar）。
     * 禁用自动重定向以在拿到 `?ticket=ST-` 后立即截断，且仅 DEBUG 打印脱敏后的 `HEADERS`。
     */
    @Provides
    @Singleton
    @CasClient
    fun provideCasOkHttpClient(
        connectionPool: ConnectionPool,
        dispatcher: Dispatcher,
    ): OkHttpClient {
        return OkHttpClient.Builder()
            .connectionPool(connectionPool)
            .dispatcher(dispatcher)
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(10, TimeUnit.SECONDS)
            .addInterceptor(HttpLoggingInterceptor().apply {
                redactHeader("Cookie")
                redactHeader("Set-Cookie")
                level = if (BuildConfig.DEBUG) {
                    HttpLoggingInterceptor.Level.HEADERS
                } else {
                    HttpLoggingInterceptor.Level.NONE
                }
            })
            .build()
    }

    @Provides
    @Singleton
    @UwcClient
    fun provideRetrofit(@UwcClient okHttpClient: OkHttpClient): Retrofit {
        return Retrofit.Builder()
            .baseUrl(Constants.BASE_URL)
            .client(okHttpClient)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
    }

    @Provides
    @Singleton
    fun provideUwcApiService(@UwcClient retrofit: Retrofit): UwcApiService {
        return retrofit.create(UwcApiService::class.java)
    }

    @Provides
    @Singleton
    fun provideAppDatabase(@ApplicationContext context: Context): AppDatabase {
        return Room.databaseBuilder(
            context,
            AppDatabase::class.java,
            "watervalve.db"
        )
            .addMigrations(AppDatabase.MIGRATION_4_5)
            .fallbackToDestructiveMigrationFrom(1, 2, 3)
            .build()
    }

    @Provides
    @Singleton
    fun provideDeviceDao(db: AppDatabase): DeviceDao = db.deviceDao()

    @Provides
    @Singleton
    fun provideWaterRecordDao(db: AppDatabase): WaterRecordDao = db.waterRecordDao()

    // ── 设备同步云服务 ──

    @Provides
    @Singleton
    @SyncClient
    fun provideSyncOkHttpClient(
        connectionPool: ConnectionPool,
        dispatcher: Dispatcher,
    ): OkHttpClient {
        return OkHttpClient.Builder()
            .connectionPool(connectionPool)
            .dispatcher(dispatcher)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .writeTimeout(10, TimeUnit.SECONDS)
            // 设备同步接口鉴权：统一附加 X-App-Token（服务器灰度期未配置时会忽略该头）
            .addInterceptor { chain ->
                chain.proceed(
                    chain.request().newBuilder()
                        .header("X-App-Token", Constants.SYNC_AUTH_TOKEN)
                        .build()
                )
            }
            .addInterceptor(HttpLoggingInterceptor().apply {
                level = if (BuildConfig.DEBUG) {
                    HttpLoggingInterceptor.Level.BASIC
                } else {
                    HttpLoggingInterceptor.Level.NONE
                }
            })
            .build()
    }

    @Provides
    @Singleton
    @SyncClient
    fun provideSyncRetrofit(@SyncClient syncOkHttpClient: OkHttpClient): Retrofit {
        return Retrofit.Builder()
            .baseUrl(Constants.SYNC_SERVER_URL)
            .client(syncOkHttpClient)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
    }

    @Provides
    @Singleton
    fun provideDeviceSyncApiService(@SyncClient syncRetrofit: Retrofit): DeviceSyncApiService {
        return syncRetrofit.create(DeviceSyncApiService::class.java)
    }

    // ── GitHub API（应用更新检查）──

    @Provides
    @Singleton
    @GitHubClient
    fun provideGitHubOkHttpClient(
        connectionPool: ConnectionPool,
        dispatcher: Dispatcher,
    ): OkHttpClient {
        return OkHttpClient.Builder()
            .connectionPool(connectionPool)
            .dispatcher(dispatcher)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .addInterceptor(HttpLoggingInterceptor().apply {
                level = if (BuildConfig.DEBUG) {
                    HttpLoggingInterceptor.Level.BASIC
                } else {
                    HttpLoggingInterceptor.Level.NONE
                }
            })
            .build()
    }

    @Provides
    @Singleton
    @GitHubClient
    fun provideGitHubRetrofit(@GitHubClient gitHubOkHttpClient: OkHttpClient): Retrofit {
        return Retrofit.Builder()
            .baseUrl("https://api.github.com/")
            .client(gitHubOkHttpClient)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
    }

    @Provides
    @Singleton
    fun provideUpdateApiService(@GitHubClient gitHubRetrofit: Retrofit): UpdateApiService {
        return gitHubRetrofit.create(UpdateApiService::class.java)
    }
}
