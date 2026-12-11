pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
        maven("https://maven.neoforged.net/releases")
    }
}

plugins {
    // 必要な JDK（21 / 25）を自動で取ってくる。
    // settings の plugins ではバージョンカタログを使えないので、ここだけ版を直接書く
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

rootProject.name = "keshin"

// converter/ は C# の変換ツール。Gradle ではビルドせず、dotnet で作る
include("core", "mod")
