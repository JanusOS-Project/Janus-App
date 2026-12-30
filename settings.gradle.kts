// SPDX-License-Identifier: GPL-3.0-only
pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories {
        google()
        mavenCentral()
    }
}
rootProject.name = "janus"
enableFeaturePreview("TYPESAFE_PROJECT_ACCESSORS")

// Bottom up. docs/architecture.md says what each one owns and which may see which.
include(":core:model", ":core:protocol", ":core:watch", ":core:firmware", ":core:updates")
include(":platform:bluetooth", ":platform:media", ":platform:storage", ":platform:updates")
include(":ui:glass", ":ui:screens")
include(":testing:fakes")
include(":app")
