plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.hilt) apply false
}

// 隔离静态检查工具，避免其内置编译器进入应用依赖图。
val ktlintCli by configurations.creating {
    attributes {
        attribute(Bundling.BUNDLING_ATTRIBUTE, objects.named(Bundling.SHADOWED))
    }
}
val detektCli by configurations.creating

dependencies {
    ktlintCli(libs.ktlint.cli)
    detektCli(libs.detekt.cli)
}

tasks.register<JavaExec>("ktlintCheck") {
    group = "verification"
    classpath = ktlintCli
    mainClass.set("com.pinterest.ktlint.Main")
    args(
        "build.gradle.kts",
        "settings.gradle.kts",
        "app/build.gradle.kts",
        "data/build.gradle.kts",
        "domain/build.gradle.kts",
        "app/src",
        "data/src",
        "domain/src"
    )
}

tasks.register<JavaExec>("detekt") {
    group = "verification"
    classpath = detektCli
    mainClass.set("io.gitlab.arturbosch.detekt.cli.Main")
    args(
        "--input",
        "app/src,domain/src,data/src",
        "--config",
        "config/detekt/detekt.yml",
        "--build-upon-default-config",
        "--report",
        "html:build/reports/detekt/detekt.html"
    )
}

tasks.register("verifyM0") {
    group = "verification"
    description = "Build M0, run local tests and checks, and compile device tests."
    dependsOn(
        ":domain:build",
        ":data:assembleDebug",
        ":data:testDebugUnitTest",
        ":app:testDebugUnitTest",
        ":app:assembleDebug",
        ":app:assembleDebugAndroidTest",
        ":data:assembleDebugAndroidTest",
        ":app:lintDebug",
        ":data:lintDebug",
        "ktlintCheck",
        "detekt"
    )
}
