# Plugin APKs are compiled separately. R8 cannot see their calls into the host.
-keep interface com.lyracode.plugin.api.** { *; }
-keep class com.combo.core.** { *; }
-keep interface com.combo.core.** { *; }
-keep,allowoptimization public class androidx.compose.** { public *; protected *; }
-keep,allowoptimization public class org.koin.** { public *; protected *; }
-keep,allowoptimization public class !kotlin.reflect.jvm.internal.**,kotlin.** { public *; protected *; }
-keepattributes RuntimeVisibleAnnotations,AnnotationDefault,Signature,InnerClasses,EnclosingMethod
