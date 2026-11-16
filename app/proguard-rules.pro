# MapLibre & GeoJSON Gson reflection safety
-keep class org.maplibre.** { *; }
-dontwarn org.maplibre.**
-keepattributes Signature, *Annotation*

# Room entities
-keep class com.mototrace.app.data.db.** { *; }
