# 保留 Room 相关类
-keep class * extends androidx.room.RoomDatabase
-dontwarn androidx.room.paging.**

# 保留 Kotlin 元数据
-keepattributes *Annotation*
-keepclassmembers class * {
    @androidx.room.* <methods>;
}
