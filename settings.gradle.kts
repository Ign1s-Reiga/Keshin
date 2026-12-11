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

// converter/（Kotlin の変換ツール）はビルドに含めない。変換は C# 版で行う
include("core", "mod")
