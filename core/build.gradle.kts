plugins { alias(libs.plugins.kotlin.jvm) }


java {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
}
tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
    compilerOptions.jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_11)
}

dependencies { testImplementation(kotlin("test")) }

tasks.test {
    useJUnitPlatform()
    testLogging { events("passed", "failed"); showStandardStreams = true }
}

// Training data for the clarity network, made by the same simulator the app uses.
tasks.register<JavaExec>("dataset") {
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("dev.roomtone.tools.Dataset")
    args = listOf((project.findProperty("rows") ?: "60000").toString(), layout.buildDirectory.file("clarity-dataset.csv").get().asFile.path)
}

tasks.register<JavaExec>("ranking") {
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("dev.roomtone.tools.Ranking")
}

tasks.register<JavaExec>("harness") {
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("dev.roomtone.tools.Harness")
}

// Measures the claps the app plays, calling the app's own renderer. Needs :app:compileDebugKotlin first.
tasks.register<JavaExec>("audioCheck") {
    classpath = sourceSets["test"].runtimeClasspath + files("../app/build/tmp/kotlin-classes/debug")
    mainClass.set("dev.roomtone.tools.AudioCheck")
    args = listOf(layout.buildDirectory.dir("audio").get().asFile.path)
}
