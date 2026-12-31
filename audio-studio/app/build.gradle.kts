plugins {
    id("com.android.application")
    kotlin("android")
    kotlin("plugin.compose")
    kotlin("plugin.serialization")
    id("com.google.devtools.ksp")
}
android {
    namespace = "studio.smoky"
    compileSdk = 35
    buildToolsVersion = "35.0.0"
    ndkVersion = "27.0.12077973"
    defaultConfig {
        applicationId = "studio.smoky"
        minSdk = 30
        targetSdk = 35
        versionCode = 3
        versionName = "0.3"
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64") }
    }
    signingConfigs {
        System.getenv("SMOKY_STORE")?.let { path ->
            create("studio") {
                storeFile = file(path)
                storePassword = System.getenv("SMOKY_PASSWORD")
                keyAlias = "smoky"
                keyPassword = storePassword
            }
        }
    }
    buildTypes {
        debug { signingConfig = signingConfigs.findByName("studio") ?: signingConfigs.getByName("debug") }
        release { signingConfig = signingConfigs.findByName("studio") }
    }
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
ksp { arg("room.schemaLocation", "$projectDir/schemas") }
dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.activity:activity-compose:1.10.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation("androidx.room:room-runtime:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")
    testImplementation("junit:junit:4.13.2")
}

val hostDsp by tasks.registering(Exec::class) {
    workingDir = rootDir
    commandLine("sh", "app/src/main/cpp/test-host.sh")
}
tasks.withType<Test>().configureEach {
    if (System.getProperty("os.name") == "Linux") {
        dependsOn(hostDsp)
        systemProperty("java.library.path", layout.buildDirectory.dir("host-dsp").get().asFile)
    }
}

// Optional Android framework tests, kept out of the small DSP suite.
if (providers.gradleProperty("screens").isPresent) {
    android.testOptions.unitTests.isIncludeAndroidResources = true
    android.sourceSets["test"].java.srcDir("src/screens/java")
    dependencies {
        testImplementation("org.robolectric:robolectric:4.14.1")
        testImplementation("androidx.compose.ui:ui-test-junit4:1.7.6")
    }
    tasks.withType<Test>().configureEach {
        maxHeapSize = "1500m"
        System.getenv("ROBOLECTRIC_SDK")?.let { systemProperty("robolectric.dependency.dir",it) }
    }
}
