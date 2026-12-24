# El motor se carga por reflexión desde la app.
-keep class uy.eco.musica.motor.MotorImpl { public <init>(); public *; }
# El extractor y sus dependencias usan reflexión: se conservan completos.
-keep class org.schabi.newpipe.extractor.** { *; }
-keep class org.mozilla.javascript.** { *; }
-keep class org.mozilla.classfile.** { *; }
-keep class com.grack.nanojson.** { *; }
-keep class org.jsoup.** { *; }
-dontobfuscate
-dontwarn **
# instalador 17:53:39
