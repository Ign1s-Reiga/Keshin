// Minecraft に依存しない共通部分: .keshin 形式、スキニング、Humanoid、分割転送、身長換算、円形メニューの状態
plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    // ステッカーの AVIF を読む（純 Java。Mod の jar には jarJar で入れる）
    implementation(libs.glavo.avif)
    testImplementation(libs.kotlin.test)
}

tasks.test {
    useJUnitPlatform()
    // C# の変換ツールが書いた見本（samples/）を読むテストがあるので、見本が変われば走り直す
    inputs.dir(rootProject.file("samples"))
    // 手元の avifenc で確かめるテスト（-Dkeshin.avifenc=<場所>）に渡す
    providers.systemPropertiesPrefixedBy("keshin.").get().forEach { (key, value) -> systemProperty(key, value) }
}
