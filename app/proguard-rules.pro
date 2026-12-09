# 保留泛型签名、内部类与注解（Gson / Retrofit / Room / Navigation3 / Hilt 必需）
-keepattributes Signature,InnerClasses,EnclosingMethod,*Annotation*

# Retrofit API 与数据模型（当前未全面使用 @SerializedName，必须完整保留字段名）
-keep class com.hgu.watervalve.data.remote.api.** { *; }
-keep class com.hgu.watervalve.domain.model.** { *; }
-keep class com.hgu.watervalve.data.remote.cas.** { *; }
-keep class com.hgu.watervalve.data.local.datastore.CachedRsaKey { *; }
-keep class com.hgu.watervalve.data.local.datastore.CasCookieBundle { *; }

# Room 实体与 DAO
-keep class com.hgu.watervalve.data.local.db.** { *; }

# Navigation3 @Serializable 路由与 Companion serializer
-keep class com.hgu.watervalve.ui.navigation.** { *; }
-keepclassmembers class * implements kotlinx.serialization.KSerializer { *; }

# 桌面小组件 / 流体云通知 / WorkManager Worker / 暂留 WebView 桥接
-keep class com.hgu.watervalve.widget.** { *; }
-keep class com.hgu.watervalve.notification.** { *; }
-keep class com.hgu.watervalve.worker.** { *; }
-keep class com.hgu.watervalve.ui.webview.** { *; }

# OkHttp / Retrofit 运行时可选平台依赖提示抑制（避免 R8 误报缺失）
-dontwarn okhttp3.**
-dontwarn retrofit2.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-dontwarn javax.annotation.**
