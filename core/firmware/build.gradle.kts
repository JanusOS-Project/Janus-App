// SPDX-License-Identifier: GPL-3.0-only
plugins {
    alias(libs.plugins.kotlin.jvm)
}

dependencies {
    api(projects.core.model)
    // The same name has the engine for a computer, and in the app the one for Android
    implementation(libs.quickjs)
    testImplementation(projects.core.watch)
    testImplementation(projects.testing.fakes)
    testImplementation(libs.junit)
    testImplementation(libs.coroutines.test)
}

kotlin.compilerOptions.optIn.add("kotlin.ExperimentalUnsignedTypes")

// The library, as it was copied. Scripts find each other by these paths
tasks.processResources { from(rootProject.layout.projectDirectory.dir("webota/lib")) { into("webota/lib") } }
tasks.processTestResources { from(rootProject.layout.projectDirectory.dir("webota/test")) { into("webota/test") } }
// What the page says of which reason. Only the tests have it
tasks.processTestResources { from(rootProject.layout.projectDirectory.dir("webota/page")) { into("webota/page") } }
