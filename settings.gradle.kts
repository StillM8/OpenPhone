pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement { repositories { google(); mavenCentral() } }
rootProject.name = "OpenPhone"
include(":app")
// Connections to Google, GitHub and others. Stands alone, for use in other apps too.
include(":links")
// A small game to try OpenPhone on. It is not part of the app.
include(":game")
project(":game").projectDir = file(".github/emulator/game")
