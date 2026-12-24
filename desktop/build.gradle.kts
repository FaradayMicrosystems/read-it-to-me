import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import java.net.URI
import java.security.MessageDigest

plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.compose")
}

// Version numbers live in the Android build, so both apps always match.
evaluationDependsOn(":app")
val android = project(":app").extra
val baseVersion = android["baseVersion"] as String
val sherpaVersion = android["sherpaVersion"] as String
val sherpaAar = android["sherpaAar"] as File

kotlin {
    compilerOptions.jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    sourceSets["main"].kotlin.srcDir("../shared/src/main/java")
    sourceSets["test"].kotlin.srcDir("../shared/src/test/java")
}
java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

dependencies {
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.9.0")

    // Document reading: keep these the same as the Android app's (PDFBox is the desktop original).
    implementation("org.apache.pdfbox:pdfbox:2.0.27")
    implementation("org.commonmark:commonmark:0.24.0")
    implementation("org.commonmark:commonmark-ext-gfm-tables:0.24.0")
    implementation("org.jsoup:jsoup:1.18.3")
    implementation("net.dankito.readability4j:readability4j:1.0.8")

    // MP3 playback
    implementation("javazoom:jlayer:1.0.1") { exclude(group = "junit") }

    // Offline neural voices: the Kotlin half of the Android library, with Linux native code below
    implementation(files(provider { zipTree(sherpaAar).matching { include("classes.jar") }.singleFile }))
    implementation("org.apache.commons:commons-compress:1.27.1")

    testImplementation("junit:junit:4.13.2")
}

// ---- Native libraries: sherpa-onnx (downloaded, hash-checked) and our LAME encoder (built here) ----

val sherpaNativeSha256 = "30c93b59381113f9c20aedbbf9fc1ad399158f6bc03dddc0f8934a6e28e069ba"
val sherpaNativeJar = layout.buildDirectory.file("downloads/sherpa-native-$sherpaVersion.jar")
val nativeRoot = layout.buildDirectory.dir("native")
val nativeDir = nativeRoot.map { it.dir("linux-x64") }

val downloadSherpa by tasks.registering {
    val url = "https://github.com/k2-fsa/sherpa-onnx/releases/download/v$sherpaVersion/" +
        "sherpa-onnx-native-lib-linux-x64-$sherpaVersion.jar"
    val target = sherpaNativeJar
    val expected = sherpaNativeSha256
    inputs.property("sha256", expected)
    outputs.file(target)
    doLast {
        val file = target.get().asFile
        file.parentFile.mkdirs()
        URI(url).toURL().openStream().use { input -> file.outputStream().use { input.copyTo(it) } }
        val got = MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) }
        if (got != expected) {
            file.delete()
            error("sherpa-onnx native library hash mismatch: $got")
        }
    }
}

val lameBuild = layout.buildDirectory.dir("lame")
val configureLame by tasks.registering(Exec::class) {
    val source = rootProject.file("app/src/main/cpp")
    inputs.dir(source)
    outputs.dir(lameBuild)
    environment("JAVA_HOME", System.getProperty("java.home"))
    commandLine("cmake", "-S", source.path, "-B", lameBuild.get().asFile.path, "-DCMAKE_BUILD_TYPE=Release")
}
val buildLame by tasks.registering(Exec::class) {
    dependsOn(configureLame)
    inputs.dir(rootProject.file("app/src/main/cpp"))
    outputs.file(lameBuild.map { it.file("libnobodylame.so") })
    commandLine("cmake", "--build", lameBuild.get().asFile.path, "--parallel")
}

val nativeLibs by tasks.registering(Sync::class) {
    from(downloadSherpa.map { zipTree(sherpaNativeJar) }) {
        include("**/*.so")
        eachFile { path = name }
        includeEmptyDirs = false
    }
    from(buildLame) { include("libnobodylame.so") }
    into(nativeDir)
}

// The icons are the Android app's own; Android-only colour references become plain white (they're tinted anyway).
tasks.processResources {
    from(rootProject.file("app/src/main/res/drawable")) {
        into("drawable")
        filter { line ->
            line.replace("@android:color/white", "#FFFFFFFF")
                .replace("android:tint=\"?android:attr/colorControlNormal\"", "")
        }
    }
    from("packaging/icon.png")
}

tasks.test {
    dependsOn(nativeLibs)
    systemProperty("java.library.path", nativeDir.get().asFile.path)
    testLogging {
        events("passed", "failed", "skipped")
        showStandardStreams = true
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}

compose.desktop.application {
    mainClass = "com.faradaymicrosystems.nobodygenerator.ReadItToMe"
    // $APPDIR is filled in by the packaged launcher.
    jvmArgs += listOf(
        "-Djava.library.path=\$APPDIR/resources",
        "-Dreadittome.version=$baseVersion",
        "-Xmx1g",
    )
    nativeDistributions {
        targetFormats(TargetFormat.AppImage) // an unpacked app folder; packaging/appimage.sh turns it into one file
        packageName = "read-it-to-me"
        packageVersion = baseVersion.let { if (it.startsWith("0.")) "1.0.0" else it }
        appResourcesRootDir.set(nativeRoot)
        modules(
            "java.desktop", "java.logging", "java.management", "java.naming", "java.xml",
            "jdk.charsets", "jdk.crypto.ec", "jdk.unsupported",
        )
    }
    buildTypes.release.proguard { isEnabled.set(false) }
}

tasks.matching { it.name == "prepareAppResources" }.configureEach { dependsOn(nativeLibs) }

tasks.register("printVersion") {
    val v = baseVersion
    doLast { println(v) }
}
