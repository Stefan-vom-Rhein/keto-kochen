import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("org.jetbrains.kotlin.jvm")
    // Nachgebaute Server, die auch die Tests der App benutzen
    `java-test-fixtures`
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}
kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }

dependencies {
    // Auf Android ist org.json Teil des Systems.
    compileOnly("org.json:json:20240303")
    // Eigene Server (WebDAV braucht Methoden, die HttpURLConnection nicht kennt) und Agenten
    implementation("com.squareup.okhttp3:okhttp:5.4.0")
    testImplementation("org.json:json:20240303")
    testImplementation(kotlin("test-junit"))
}
