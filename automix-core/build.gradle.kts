plugins {
    `java-library`
}

group = "ca.saboor"
java {
    sourceCompatibility = JavaVersion.VERSION_1_8
    targetCompatibility = JavaVersion.VERSION_1_8
}
tasks.withType<JavaCompile>().configureEach { options.release.set(8) }

tasks.jar {
    from("LICENSE") {
        into("META-INF")
        rename { "LICENSE-automix-core.txt" }
    }
}

repositories { mavenCentral() }

dependencies {
    testImplementation("junit:junit:4.13.2")
}
