// SPDX-License-Identifier: GPL-3.0-only
plugins {
    alias(libs.plugins.kotlin.jvm)
}

dependencies {
    api(projects.core.model)
    testImplementation(projects.core.watch)
    testImplementation(projects.testing.fakes)
    testImplementation(libs.junit)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.turbine)
}
