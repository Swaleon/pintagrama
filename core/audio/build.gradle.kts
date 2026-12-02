plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    api(project(":core:model"))
    implementation(project(":core:music"))
    testImplementation(libs.kotlin.test)
}

tasks.test {
    useJUnitPlatform()
}

// Runs the shipped audio pipeline on files for tools/transcription-bench (see BenchCli for the arguments).
tasks.register<JavaExec>("bench") {
    group = "verification"
    description = "Runs the audio pipeline for the transcription bench."
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("com.pintagrama.core.audio.bench.BenchCli")
}
