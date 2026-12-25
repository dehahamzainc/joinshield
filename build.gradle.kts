plugins {
    java
}

group = "io.github.dehahamzainc"
version = "0.1.0"

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
}

dependencies {
    compileOnly("io.papermc.paper:paper-api:1.21.11-R0.1-SNAPSHOT")
}

tasks.jar {
    // The plugin uses no server internals, so Paper does not need to remap it.
    manifest.attributes("paperweight-mappings-namespace" to "mojang")
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.release = 21
}

// The tests are plain Java and need no test library.
val guardTest by tasks.registering(JavaExec::class) {
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass = "io.github.dehahamzainc.joinshield.GuardTest"
}

tasks.test {
    enabled = false
}

tasks.check {
    dependsOn(guardTest)
}
