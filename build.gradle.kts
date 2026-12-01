import java.nio.file.Files
import java.nio.file.Path

plugins {
    kotlin("jvm") version "2.3.21"
    kotlin("plugin.serialization") version "2.3.21"
    id("org.graalvm.buildtools.native") version "1.1.20"
    application
}

group = "com.ktdeploy"
version = "0.1.0-SNAPSHOT"

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(25)
    }
}

repositories {
    mavenCentral()
}

dependencies {
    implementation(platform("dev.tamboui:tamboui-bom:0.5.0"))
    implementation("dev.tamboui:tamboui-core")
    implementation("dev.tamboui:tamboui-widgets")
    implementation("dev.tamboui:tamboui-tui")
    implementation("dev.tamboui:tamboui-jline3-backend")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.8.1")

    testImplementation(kotlin("test"))
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")
}

application {
    mainClass.set("com.ktdeploy.MainKt")
}

graalvmNative {
    toolchainDetection.set(true)
    metadataRepository {
        enabled.set(true)
    }
    binaries {
        named("main") {
            imageName.set("kt-deploy")
            mainClass.set("com.ktdeploy.MainKt")
            javaLauncher.set(
                javaToolchains.launcherFor {
                    languageVersion.set(JavaLanguageVersion.of(25))
                    vendor.set(JvmVendorSpec.GRAAL_VM)
                },
            )
            buildArgs.addAll(
                "--no-fallback",
                "-H:+ReportExceptionStackTraces",
                // Bindings do TamboUI (standard/vim/emacs/intellij.properties) e
                // provedores registrados em META-INF/services precisam estar na imagem.
                "-H:IncludeResources=.*\\.properties$",
                "-H:IncludeResources=META-INF/services/.*",
                "--enable-native-access=ALL-UNNAMED",
            )
        }
    }
}

tasks.withType<Test> {
    useJUnitPlatform()
}

tasks.named<JavaExec>("run") {
    standardInput = System.`in`
}

// Workaround for Gradle Foojay extractor turning GraalVM's bin/native-image symlink into a 0-byte file on macOS
tasks.matching { it.name == "nativeCompile" }.configureEach {
    doFirst {
        val graalHome = javaToolchains.launcherFor {
            languageVersion.set(JavaLanguageVersion.of(25))
            vendor.set(JvmVendorSpec.GRAAL_VM)
        }.get().metadata.installationPath.asFile
        val binNative = graalHome.resolve("bin/native-image").toPath()
        val svmNative = graalHome.resolve("lib/svm/bin/native-image").toPath()
        if (Files.exists(svmNative) &&
            Files.exists(binNative) &&
            !Files.isSymbolicLink(binNative) &&
            Files.size(binNative) == 0L
        ) {
            Files.delete(binNative)
            Files.createSymbolicLink(binNative, Path.of("../lib/svm/bin/native-image"))
        }
    }
}
