plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    api(project(":core:model"))
    api(project(":core:music"))
    testImplementation(libs.kotlin.test)
}

tasks.test {
    useJUnitPlatform()
}
