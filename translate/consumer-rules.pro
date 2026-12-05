-keep class com.google.mlkit.** { *; }
-keep class com.google.android.gms.tasks.** { *; }
-dontwarn com.google.mlkit.**
-dontwarn com.google.android.datatransport.**
-dontwarn javax.annotation.**

# JNI: libvoxnexus_mt_jni.so looks up ai.voxnexus.mt.demo.engine.* by exact name
-keepclasseswithmembernames,includedescriptorclasses class ai.voxnexus.mt.demo.engine.NativeBridge {
    native <methods>;
}
-keep class ai.voxnexus.mt.demo.engine.NativeResult {
    <init>(java.lang.String, int, int, boolean, boolean, double, double, double, double);
}
-keep class ai.voxnexus.mt.demo.engine.VoxNexusMtException {
    <init>(int, java.lang.String);
}
-keep interface ai.voxnexus.mt.demo.engine.PartialListener {
    boolean onPartial(java.lang.String);
}
