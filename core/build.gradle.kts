plugins {
    `java-library`
    `java-test-fixtures`
}

tasks.withType<JavaCompile>().configureEach {
    options.release.set(11)
}

dependencies {
    api(libs.gdx.core)
    testImplementation(libs.junit)
}
