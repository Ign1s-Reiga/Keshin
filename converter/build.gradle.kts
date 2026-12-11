// アバター変換ツール（glTF → .keshin）。./gradlew :converter:fatJar で 1 ファイルの jar を作る
plugins {
    alias(libs.plugins.kotlin.jvm)
    application
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    implementation(project(":core"))
    implementation(libs.kotlinx.serialization.json)
    testImplementation(libs.kotlin.test)
}

application {
    mainClass.set("net.reiga7953.keshin.converter.MainKt")
    applicationName = "keshin-convert"
    applicationDefaultJvmArgs = listOf("-Djava.awt.headless=true")
}

tasks.test {
    useJUnitPlatform()
    systemProperty("java.awt.headless", "true")
}

tasks.register<Jar>("fatJar") {
    group = "build"
    description = "依存ライブラリ込みの実行可能 jar（java -jar keshin-convert.jar ...）"
    archiveFileName.set("keshin-convert.jar")
    manifest { attributes["Main-Class"] = application.mainClass.get() }
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    from(sourceSets.main.get().output)
    dependsOn(configurations.runtimeClasspath)
    from({ configurations.runtimeClasspath.get().filter { it.name.endsWith(".jar") }.map { zipTree(it) } })
    exclude("META-INF/*.SF", "META-INF/*.DSA", "META-INF/*.RSA")
}
