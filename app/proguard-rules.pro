# ACID FLASH APK
-keep class cz.acidflash.app.** { *; }
# Shizuku: skutečné balíčky jsou rikka.shizuku / moe.shizuku
# (dev.rikka.shizuku je jen Maven groupId). Provider běží při startu
# aplikace a Shell volá Shizuku.newProcess reflexí, takže se třídy
# ani metody nesmí přejmenovat ani odstranit.
-keep class rikka.shizuku.** { *; }
-keep class moe.shizuku.** { *; }
-dontwarn rikka.shizuku.**
-dontwarn moe.shizuku.**
# Compose: @Composable metody se nesmí optimalizací rozbít.
-keepclassmembers class androidx.** {
    @androidx.compose.runtime.Composable <methods>;
}
