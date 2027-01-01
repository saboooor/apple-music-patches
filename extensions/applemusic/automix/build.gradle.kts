extension {
    name = "extensions/applemusic/automix.mpe"
}

android {
    namespace = "app.voidhack.extension.applemusic.automix"
}

dependencies {
    implementation(project(":automix-core"))
    compileOnly(project(":extensions:applemusic:shared:library"))
    testImplementation(project(":extensions:applemusic:shared:library"))
    compileOnly(project(":extensions:applemusic:automix:stub"))
    testImplementation(project(":extensions:applemusic:automix:stub"))
    testImplementation(libs.junit)
}
