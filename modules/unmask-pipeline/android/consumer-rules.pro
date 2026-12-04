# LiteRT 2.4.1 -> com.google.android.play:ai-delivery (alpha) -> androidx.work -> Room.
# R8 (AGP 9, release) strips Room's generated WorkDatabase_Impl, and the app crashes at startup in
# androidx.startup.InitializationProvider: "Failed to create an instance of class
# androidx.work.impl.WorkDatabase.canonicalName". Keep Room database implementations.
-keep class * extends androidx.room.RoomDatabase { <init>(); }
-keep class **_Impl extends androidx.room.RoomDatabase { *; }

# Ktor (LAN server): io.ktor.util.debug.IntellijIdeaDebugDetector references java.lang.management,
# which Android lacks; it is only reached when probing for an IDE debugger (catches the failure).
-dontwarn java.lang.management.**
