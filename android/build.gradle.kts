// AGP 9.2 is the newest version Android Studio Quail 1 supports; it needs Gradle 9.4.1.
// AGP 9 compiles Kotlin itself (built-in Kotlin), so no Kotlin plugin is applied.
plugins {
    id("com.android.application") version "9.2.1" apply false
}
