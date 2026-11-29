plugins {
    alias(libs.plugins.android.application) apply false
    // AGP 9 bringt Kotlin selbst mit; hier nur die Version festlegen, passend zum Compose-Compiler
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.compose) apply false
}
