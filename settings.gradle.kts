pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement { repositories { google(); mavenCentral() } }
rootProject.name = "OpenPhone"
include(":app")
// A small game to try OpenPhone on. It is not part of the app.
include(":game")
project(":game").projectDir = file(".github/emulator/game")
