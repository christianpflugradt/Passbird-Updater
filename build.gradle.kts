import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

plugins {
    idea
    application
    java
    jacoco
    kotlin("jvm") version "2.5.0"
    id("dev.detekt") version "2.0.0-alpha.8"
    id("org.jlleitschuh.gradle.ktlint") version "15.0.1"
    id("org.owasp.dependencycheck") version "13.1.0"
}

repositories {
    mavenCentral()
}

dependencies {
    testImplementation(kotlin("test"))
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

java.sourceCompatibility = JavaVersion.VERSION_17
group = "de.pflugradts"

ktlint.version = "1.8.0"

detekt {
    buildUponDefaultConfig = true
    allRules = true
    config.setFrom("$projectDir/detekt.yml")
}

tasks.withType<Jar> {
    archiveBaseName.set("passbird-updater")
    manifest {
        attributes["Main-Class"] = "de.pflugradts.passbirdupdater.PassbirdUpdaterKt"
    }
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    from(sourceSets.main.get().output)
    dependsOn(configurations.runtimeClasspath)
    from({ configurations.runtimeClasspath.get().filter { it.name.endsWith("jar") }.map { zipTree(it) } })
}

tasks.withType<KotlinCompile>().configureEach {
    compilerOptions {
        allWarningsAsErrors.set(true)
        freeCompilerArgs.set(listOf("-Xjsr305=strict"))
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
}

tasks.test {
    inputs.files(tasks.jar)
    systemProperty("passbird.test.jar", tasks.jar.flatMap { it.archiveFile }.get().asFile.absolutePath)
}

tasks.jacocoTestReport {
    dependsOn(tasks.test)
    reports.xml.required.set(true)
}

dependencyCheck {
    scanConfigurations = listOf("runtimeClasspath")
    failBuildOnCVSS = 11.0f
    formats = listOf("HTML", "JSON")
    nvd.apiKey = System.getenv("NVD_API_KEY")
    analyzers.apply {
        ossIndex.enabled = false
        nexus {
            enabled.set(false)
        }
        assemblyEnabled = false
        nodePackage.enabled = false
        nodeAudit.enabled = false
        retirejs.enabled = false
    }
    data {
        directory = System.getenv("DEPENDENCY_CHECK_DATA_LOCATION") ?: ".dependency-check"
    }
}
