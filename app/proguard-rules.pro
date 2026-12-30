# DJI SDK
-keep class dji.** { *; }
-dontwarn dji.**
-keep class com.dji.** { *; }
-dontwarn com.dji.**

# Retrofit (R8 full mode)
# Keep generic signatures and annotations (needed for Retrofit's reflection).
-keepattributes Signature, InnerClasses, EnclosingMethod, RuntimeVisibleAnnotations, RuntimeVisibleParameterAnnotations, AnnotationDefault
-keepclassmembers,allowshrinking,allowobfuscation interface * {
    @retrofit2.http.* <methods>;
}
-dontwarn org.codehaus.mojo.animal_sniffer.IgnoreJRERequirement
-dontwarn javax.annotation.**
-dontwarn kotlin.Unit
-dontwarn retrofit2.KotlinExtensions
-dontwarn retrofit2.KotlinExtensions$*

# R8 full mode strips generic type info from return types of Retrofit suspend
# functions -> "Class cannot be cast to ParameterizedType". These rules fix it.
# Keep Retrofit Call/Response/Continuation generic signatures intact.
-keep,allowobfuscation,allowshrinking interface retrofit2.Call
-keep,allowobfuscation,allowshrinking class retrofit2.Response
-keep,allowobfuscation,allowshrinking class kotlin.coroutines.Continuation

# Keep all app Retrofit API interfaces (and their method signatures/generics).
-keep,allowobfuscation interface com.coreinsight.drone.data.remote.*Api { *; }

# Gson
-keepattributes Signature
-keepattributes *Annotation*
-dontwarn sun.misc.**

# R8 full mode: keep the FULL model + DTO classes (not just <fields>) so generic
# de/serialization works. `{ <fields>; }` is NOT enough under R8 full mode.
-keep class com.coreinsight.drone.domain.model.** { *; }
-keep class com.coreinsight.drone.data.remote.dto.** { *; }
-keepclassmembers class com.coreinsight.drone.data.remote.dto.** { *; }
-keepclassmembers class com.coreinsight.drone.domain.model.** { *; }

# Gson TypeToken + generic signatures
-keep class com.google.gson.reflect.TypeToken { *; }
-keep class * extends com.google.gson.reflect.TypeToken

# Room
-keep class * extends androidx.room.RoomDatabase
-dontwarn androidx.room.paging.**

# Coroutines
-keepnames class kotlinx.coroutines.internal.MainDispatcherFactory {}
-keepnames class kotlinx.coroutines.CoroutineExceptionHandler {}
