// Signatures of host APIs used only at compile time and in local tests.
plugins {
    id("com.android.library")
}

android {
    namespace = "app.voidhack.extension.applemusic.automix.stub"
    compileSdk = 36

    defaultConfig {
        minSdk = 23
    }
}
