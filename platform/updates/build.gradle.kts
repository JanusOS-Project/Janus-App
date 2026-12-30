// SPDX-License-Identifier: GPL-3.0-only
plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "io.github.troymitchell.janus.updates.network"
    testOptions.unitTests.isIncludeAndroidResources = true
}

dependencies {
    api(projects.core.model)
    testImplementation(projects.core.updates)
    testImplementation(projects.testing.fakes)
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.junit)
    testImplementation(libs.coroutines.test)
}
