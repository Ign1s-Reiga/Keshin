import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    `java-library`
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.moddev)
}

// core の sourceSets を参照するので、先に core を評価させる
evaluationDependsOn(":core")
val coreMain: SourceSet = project(":core").the<SourceSetContainer>()["main"]

val modId = providers.gradleProperty("mod_id").get()

base {
    archivesName.set(modId)
}

repositories {
    maven("https://thedarkcolour.github.io/KotlinForForge/") {
        name = "Kotlin for Forge"
        content { includeGroup("thedarkcolour") }
    }
    // CurseForge のファイルを Maven として取る（開発用の起動で読み込む Mod に使う）
    maven("https://cursemaven.com") {
        name = "Cursemaven"
        content { includeGroup("curse.maven") }
    }
}

// 開発用の起動（runClient など）でだけ読み込む Mod。配布する jar の依存関係には入れない
val localRuntime: Configuration by configurations.creating
configurations.runtimeClasspath { extendsFrom(localRuntime) }

java {
    // Minecraft 26.2 は Java 25 で動く
    toolchain.languageVersion.set(JavaLanguageVersion.of(25))
}

kotlin {
    jvmToolchain(25)
    compilerOptions {
        // NeoForge 26.2 の部品は Java 25 専用なので、こちらも Java 25 向けに出す。
        // 21 向けにすると、Gradle が Java 21 用の部品を探して依存関係の解決に失敗する
        jvmTarget.set(JvmTarget.JVM_25)
    }
}

tasks.withType<JavaCompile>().configureEach {
    options.release.set(25)
}

neoForge {
    version = libs.versions.neoforge.get()

    runs {
        create("client") {
            client()
            gameDirectory.set(file("run"))
            systemProperty("neoforge.enabledGameTestNamespaces", modId)
        }
        create("server") {
            server()
            gameDirectory.set(file("run-server"))
            programArguments.add("--nogui")
        }
        configureEach {
            systemProperty("forge.logging.markers", "REGISTRIES")
        }
    }

    mods {
        create(modId) {
            sourceSet(sourceSets.main.get())
            // core のクラスも同じ Mod として開発環境で読み込ませる
            sourceSet(coreMain)
        }
    }
}

dependencies {
    implementation(libs.kotlinforforge)
    // Kotlin の標準ライブラリは Kotlin for Forge が用意するので、core からは持ち込まない
    implementation(project(":core")) {
        exclude(group = "org.jetbrains.kotlin")
    }
    // core が使う AVIF デコーダー（javif）を Mod の jar に入れる（jar の中の jar として。ライセンスの文も一緒に入る）
    jarJar(libs.glavo.avif)
    localRuntime(libs.jei)
}

// core のクラスを Mod の jar に同梱する
tasks.jar {
    from(coreMain.output)
}

// src/main/templates の ${...} を埋めて neoforge.mods.toml を作る。
// 版はバージョンカタログから、Mod の情報は gradle.properties から取る
val generateModMetadata = tasks.register<ProcessResources>("generateModMetadata") {
    val versions = mapOf(
        "minecraft_version" to libs.versions.minecraft.get(),
        "minecraft_version_range" to libs.versions.minecraftRange.get(),
        "neo_version" to libs.versions.neoforge.get(),
        "neo_version_range" to libs.versions.neoforgeRange.get(),
        "kff_version_range" to libs.versions.kotlinforforgeRange.get(),
    )
    val modInfo = listOf("mod_id", "mod_name", "mod_license", "mod_version")
        .associateWith { providers.gradleProperty(it).get() }
    val props = versions + modInfo
    inputs.properties(props)
    // ひな形に日本語を含むので、Windows でも UTF-8 として読む
    filteringCharset = "UTF-8"
    expand(props)
    from("src/main/templates")
    into(layout.buildDirectory.dir("generated/sources/modMetadata"))
}
sourceSets.main.get().resources.srcDir(generateModMetadata)
neoForge.ideSyncTask(generateModMetadata)
