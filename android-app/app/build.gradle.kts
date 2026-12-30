plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.uncertainproductions.saxmlg"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.uncertainproductions.saxmlg"
        minSdk = 23
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("androidx.webkit:webkit:1.12.1")
}


val verifyWebAssets by tasks.registering {
    doLast {
        val assets = file("src/main/assets")
        val required = listOf("index.html", "global.css", "build/bundle.js", "build/bundle.css")
        val missing = required.filter { !file("${assets.path}/$it").isFile }
        val wasmFiles = fileTree(assets).matching { include("**/*.wasm") }.files
        if (missing.isNotEmpty() || wasmFiles.isEmpty()) {
            throw GradleException("Offline web assets are missing. Run npm run build:android from svelte-frontend first.")
        }
    }
}

tasks.named("preBuild") {
    dependsOn(verifyWebAssets)
}
