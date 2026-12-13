import groovy.json.JsonSlurper
import java.io.DataInputStream
import java.util.zip.ZipFile
import org.tukaani.xz.LZMA2Options
import org.tukaani.xz.LZMAOutputStream

buildscript {
    dependencies { classpath(libs.xz) }
}

plugins {
    alias(libs.plugins.android.application)
}

// Separate streams keep stage loading lazy. Desktop and the export tools still use the originals.
@CacheableTask
abstract class CompressGameAssets : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sources: ConfigurableFileCollection

    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    @get:Inject
    abstract val files: FileSystemOperations

    @TaskAction
    fun compress() {
        files.delete { delete(outputDirectory) }
        val root = outputDirectory.get().asFile
        sources.asFileTree.visit {
            if (!isDirectory) {
                val output = root.resolve("$path.lzma")
                output.parentFile.mkdirs()
                check(!output.exists()) { "Duplicate game data: $path" }
                check(size <= 8L * 1024 * 1024) { "$path exceeds the Android asset size limit" }
                // Standard dictionary sizes let tools recognize the .lzma header automatically.
                var dictionary = 4096
                while (dictionary < size && dictionary < 1024 * 1024) dictionary *= 2
                val options = LZMA2Options(6)
                options.dictSize = dictionary
                LZMAOutputStream(output.outputStream().buffered(), options, size).use { encoder ->
                    file.inputStream().use { it.copyTo(encoder) }
                }
            }
        }
    }
}

val gameData = files(
    fileTree(rootProject.file("core/assets")) { include("*.json", "*.layers") },
    fileTree("src/main/assets") { include("*.json", "gfx/*.rxv") }
)
val compressGameAssets = tasks.register<CompressGameAssets>("compressGameAssets") {
    sources.from(gameData)
    outputDirectory.set(layout.buildDirectory.dir("generated/compressedGameAssets"))
}

abstract class ExtractGdxNatives : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val archives: ConfigurableFileCollection

    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    @get:Inject
    abstract val files: FileSystemOperations

    @TaskAction
    fun extract() {
        files.delete { delete(outputDirectory) }
        for (archive in archives.files) {
            val abi = archive.name.substringAfter("-natives-").removeSuffix(".jar")
            val destination = outputDirectory.file("$abi/libgdx.so").get().asFile
            ZipFile(archive).use { zip ->
                destination.parentFile.mkdirs()
                zip.getInputStream(zip.getEntry("libgdx.so")).use { source ->
                    destination.outputStream().use { target -> source.copyTo(target) }
                }
            }
        }
    }
}

val gdxNatives = configurations.create("gdxNatives") { isCanBeConsumed = false }
val extractGdxNatives = tasks.register<ExtractGdxNatives>("extractGdxNatives") {
    archives.from(gdxNatives)
    outputDirectory.set(layout.buildDirectory.dir("generated/gdxJni"))
}

// Expose Sync's destination as a generated Android source directory for packaging and lint.
abstract class VectorReferences : Sync() {
    @get:OutputDirectory abstract val outputDirectory: DirectoryProperty
}

val vectorReferences = tasks.register<VectorReferences>("vectorReferences") {
    into(outputDirectory)
}

android {
    namespace = "com.genius.raidenx"
    ndkVersion = "28.2.13676358"
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.genius.raidenx"
        minSdk = 24
        targetSdk = 37
        // Local upgrade checks build the second APK with -PlocalTestVersionCode=2.
        versionCode = providers.gradleProperty("localTestVersionCode").map { it.toInt() }.getOrElse(1)
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            proguardFiles("libgdx.pro")
            optimization {
                enable = true
                packageScope = setOf("androidx.**", "kotlin.**", "kotlinx.**", "com.badlogic.gdx.**", "org.tukaani.xz.**")
            }
        }
    }
    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    sourceSets.named("main") {
        assets.directories.add(rootProject.file("core/assets").path)
    }
    androidResources.ignoreAssetsPatterns.addAll(gameData.files.map { it.name })
    // Keep full raster references for export checks, outside the Android package.
    androidResources.ignoreAssetsPatterns.addAll(rootProject.fileTree("core/assets/gfx") {
        include("menu-motion-*.jpg", "ending-scene-*.png", "factory-takeoff-*.png",
            "menu-button-start-*.png", "menu-launch-confirm-*.png", "startup-intro-*.png",
            "stage2-boss-effects.png", "stage3-boss-defeat.png", "stage4-effects.png",
            "stage5-boss-effects.png", "stage8-boss-effects.png", "stage2-boss-smoke.png",
            "stage3-boss-smoke.png", "weapons/bomb-red-atlas-*.png",
            "bomb-blast-*.png", "title.png", "menu.png", "menu-portrait.png",
            "menu-title-portrait.png", "title-portrait.png")
    }.files.map { it.name })
    // AAPT filters by basename. Reject a collision rather than omitting an unrelated sprite.
    val artRoot = rootProject.file("core/assets")
    val projectileJson = JsonSlurper().parseText(providers.fileContents(
        rootProject.layout.projectDirectory.file("core/assets/projectile-atlas.json")
    ).asText.get()) as Map<*, *>
    val packedSprites = (projectileJson["regions"] as Map<*, *>).keys.map { it.toString() }
    val compressed = fileTree("src/main/assets/gfx") { include("*.webp", "*.pal.png") }.files.map {
        "gfx/" + it.name.removeSuffix(".webp").removeSuffix(".pal.png") + ".png"
    }
    val vectorPages = listOf("portraits", "combat", "terrain").flatMap { bank ->
        val bytes = providers.fileContents(
            layout.projectDirectory.file("src/main/assets/gfx/$bank.rxv")
        ).asBytes.get()
        DataInputStream(bytes.inputStream()).use { input ->
            check(input.readInt() == 0x52585631) { "Unexpected artwork format in $bank" }
            List(input.readUnsignedShort()) {
                val path = input.readUTF()
                input.readInt() // Width and height
                val size = input.readInt()
                check(input.skipBytes(size) == size) { "Incomplete artwork for $path" }
                path
            }
        }
    }
    val replacements = (packedSprites + compressed + vectorPages).toSet()
    check(replacements.size == packedSprites.size + compressed.size + vectorPages.size) {
        "Multiple Android replacements for the same artwork"
    }
    // Include the desktop originals only in the separate instrumentation APK.
    vectorReferences.configure {
        // The app's basename exclusions also apply to the test APK.
        from(artRoot) {
            include(vectorPages)
            rename { "$it.ref" }
        }
    }
    val basenames = replacements.map { it.substringAfterLast('/') }.toSet()
    val matches = rootProject.fileTree(artRoot) { include("**/*.png") }.files
        .filter { it.name in basenames }.map { it.relativeTo(artRoot).invariantSeparatorsPath }.toSet()
    check(matches == replacements) { "Ambiguous or missing optimized artwork: " + (matches - replacements) + (replacements - matches) }
    androidResources.ignoreAssetsPatterns.addAll(basenames)
    // Use the original SWF payloads. Retain FLAC reference renders only on the workstation.
    val audioBank = JsonSlurper().parseText(providers.fileContents(
        layout.projectDirectory.file("src/main/assets/audio-bank.json")
    ).asText.get()) as Map<*, *>
    androidResources.ignoreAssetsPatterns.addAll((audioBank["aliases"] as Map<*, *>).keys.map { it.toString() })
    androidResources.ignoreAssetsPatterns.addAll((audioBank["effects"] as Map<*, *>).keys.map { it.toString() })
    androidResources.ignoreAssetsPatterns.addAll(fileTree("src/main/assets/music") {
        include("*.flac")
    }.files.map { it.name })
}

androidComponents.onVariants { variant ->
    variant.sources.assets?.addGeneratedSourceDirectory(compressGameAssets, CompressGameAssets::outputDirectory)
    variant.sources.jniLibs?.addGeneratedSourceDirectory(extractGdxNatives, ExtractGdxNatives::outputDirectory)
    variant.androidTest?.sources?.assets?.addGeneratedSourceDirectory(vectorReferences, VectorReferences::outputDirectory)
}

dependencies {
    coreLibraryDesugaring(libs.desugar.jdk.libs)
    implementation(project(":core"))
    implementation(libs.gdx.android)
    implementation(libs.xz)
    for (abi in listOf("arm64-v8a", "armeabi-v7a", "x86_64", "x86")) {
        add(gdxNatives.name, "com.badlogicgames.gdx:gdx-platform:${libs.versions.gdx.get()}:natives-$abi")
    }
    testImplementation(libs.junit)
    androidTestImplementation(testFixtures(project(":core")))
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.junit)
    // The optimized game does not retain every runtime required by AndroidJUnitRunner.
    // Bundle it in the separate test APK when exercising the locally signed release.
    if (providers.gradleProperty("localReleaseTests").isPresent) {
        val runnerRuntime = providers.provider {
            configurations.getByName("debugRuntimeClasspath").incoming.artifactView {
                attributes.attribute(Attribute.of("artifactType", String::class.java), "android-classes-jar")
                componentFilter {
                    it is ModuleComponentIdentifier && it.group in setOf(
                        "org.jetbrains.kotlin", "androidx.tracing", "androidx.lifecycle", "androidx.arch.core"
                    )
                }
            }.files
        }
        androidTestImplementation(files(runnerRuntime))
    }
}
