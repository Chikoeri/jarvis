plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
}

// Contract gate (spec Section 10). Runs scripts/verify_contract.sh as the first step of the build.
// A non-zero exit fails the build. There is no property, flag or switch that skips it.
val verifyContract = tasks.register<Exec>("verifyContract") {
    group = "verification"
    description = "Runs scripts/verify_contract.sh; a non-zero exit fails the build."
    workingDir = rootDir
    commandLine("bash", "${rootDir}/scripts/verify_contract.sh")
}

subprojects {
    tasks.matching { it.name == "preBuild" }.configureEach {
        dependsOn(verifyContract)
    }
    tasks.withType<Test>().configureEach {
        dependsOn(verifyContract)
    }
}
