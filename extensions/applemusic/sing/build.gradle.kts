extension {
    name = "extensions/applemusic/sing.mpe"
}

android {
    namespace = "app.voidhack.extension.applemusic.sing"
    defaultConfig {
        minSdk = 24
    }
}

dependencies {
    compileOnly(project(":extensions:applemusic:shared:library"))
    testImplementation(libs.junit)
    // Only constant model metadata is inlined here. Keep both patch selections independent.
    compileOnly(libs.automix.core)
    implementation(libs.automix.mdx)
    implementation(libs.onnxruntime.android)
    testImplementation(project(":extensions:applemusic:shared:library"))
}
