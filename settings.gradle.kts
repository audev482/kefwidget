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

rootProject.name = "KefWidget"
include(":app")
includeBuild("../kef-lsxii-client") {
    dependencySubstitution {
        substitute(module("com.kef:kef-lsxii-client")).using(project(":"))
    }
}
