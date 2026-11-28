# osmdroid referencia clases opcionales que no están en el APK
-dontwarn org.osmdroid.**
-keep class org.osmdroid.** { *; }

# ANT+ plugin lib: se comunica por IPC/Parcelable con ANT+ Plugins Service; no se toca
-keep class com.dsi.ant.** { *; }
-dontwarn com.dsi.ant.**
# Clases FIT opcionales (solo para descargas ANT-FS, que no usamos)
-dontwarn com.garmin.fit.**

# Mapsforge: temas de render y lectura de .map
-keep class org.mapsforge.** { *; }
-dontwarn org.mapsforge.**
-dontwarn org.kxml2.**
-dontwarn org.xmlpull.**

# El control remoto HID (Android 9+) debe quedar en su propia clase para no romper Android 8.x
-keep class mx.velomini.music.HidSession { *; }
-keep class mx.velomini.music.HidSession$* { *; }
-keep class mx.velomini.music.BleHidSession { *; }
-keep class mx.velomini.music.BleHidSession$* { *; }
-keep class mx.velomini.music.AmsClient { *; }
