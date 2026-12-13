import groovy.json.JsonSlurper
import java.io.DataInputStream
import java.util.zip.ZipFile

plugins {
    alias(libs.plugins.android.application)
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
        minSdk = 23
        targetSdk = 37
        // Local upgrade checks build the second APK with -PlocalTestVersionCode=2.
        versionCode = providers.gradleProperty("localTestVersionCode").map { it.toInt() }.getOrElse(1)
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            optimization {
                enable = true
                packageScope = setOf("androidx.**", "kotlin.**", "kotlinx.**")
            }
        }
    }
    compileOptions {
        // GameSimulation initializes Java 8 comparators even on Android 6.0.
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    sourceSets.named("main") {
        assets.directories.add(rootProject.file("core/assets").path)
    }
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
    variant.sources.jniLibs?.addGeneratedSourceDirectory(extractGdxNatives, ExtractGdxNatives::outputDirectory)
    variant.androidTest?.sources?.assets?.addGeneratedSourceDirectory(vectorReferences, VectorReferences::outputDirectory)
}

dependencies {
    coreLibraryDesugaring(libs.desugar.jdk.libs)
    implementation(project(":core"))
    implementation(libs.gdx.android)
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
