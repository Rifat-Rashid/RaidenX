plugins {
    application
}

tasks.withType<JavaCompile>().configureEach {
    options.release.set(11)
}

application {
    mainClass.set("com.genius.raidenx.desktop.DesktopLauncher")
}

dependencies {
    implementation(project(":core"))
    implementation(libs.gdx.desktop)
    runtimeOnly("com.badlogicgames.gdx:gdx-platform:${libs.versions.gdx.get()}:natives-desktop")
}

tasks.named<JavaExec>("run") {
    workingDir = rootProject.file("core/assets")
    if (System.getProperty("os.name").startsWith("Mac")) {
        jvmArgs("-XstartOnFirstThread")
    }
}
