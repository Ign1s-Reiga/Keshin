// プラグインの版は gradle/libs.versions.toml で決め、ここで一度だけ読み込む
plugins {
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.moddev) apply false
}

val modGroupId = providers.gradleProperty("mod_group_id").get()
val modVersion = providers.gradleProperty("mod_version").get()

subprojects {
    group = modGroupId
    version = modVersion
    repositories {
        mavenCentral()
    }
}
