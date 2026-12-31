// Minecraft に依存しない共通部分: .keshin 形式、スキニング、Humanoid、分割転送、身長換算、円形メニューの状態
plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin {
    jvmToolchain(21)
}

// ゲームを起動せずに、手元のアバターで絵や数を書き出す道具（src/tools）。テストではないので、ふだんのテストと CI では走らない
val tools: SourceSet by sourceSets.creating {
    compileClasspath += sourceSets.main.get().output
    runtimeClasspath += sourceSets.main.get().output
}
configurations[tools.implementationConfigurationName].extendsFrom(configurations.testImplementation.get())
configurations[tools.runtimeOnlyConfigurationName].extendsFrom(configurations.testRuntimeOnly.get())
// main の internal も使う
kotlin.target.compilations.getByName("tools").associateWith(kotlin.target.compilations.getByName("main"))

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

// 手元の .keshin で絵や数を書き出す道具を走らせる。渡したものに合う道具だけが動く:
// ./gradlew :core:tools --tests "*CheckFile*" -Dkeshin.check=<ファイル> [-Dkeshin.maxTriangles=<数> など]
tasks.register<Test>("tools") {
    description = "手元のアバターで絵や数を書き出す道具（src/tools）を走らせる"
    group = "verification"
    testClassesDirs = tools.output.classesDirs
    classpath = tools.runtimeClasspath
    useJUnitPlatform()
    // 渡したファイルや出力先しだいなので、毎回走らせる
    outputs.upToDateWhen { false }
    providers.systemPropertiesPrefixedBy("keshin.").get().forEach { (key, value) -> systemProperty(key, value) }
    // 大きなアバター（SELESTIA は展開すると数百 MB）を読むので、メモリを広げる
    maxHeapSize = "4g"
}
