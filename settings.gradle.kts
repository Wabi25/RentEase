pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "RentEase"

include(
    ":app",
    ":core:common",
    ":core:model",
    ":core:domain",
    ":core:data",
    ":core:database",
    ":core:sync",
    ":core:designsystem",
    ":feature:auth",
    ":feature:property",
    ":feature:tenant",
    ":feature:billing",
    ":feature:invoices",
    ":feature:payments",
    ":feature:expenses",
    ":feature:reports",
    ":feature:settings",
    ":feature:home",
)
