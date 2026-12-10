plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.ether4o4.odcm"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.ether4o4.odcm"
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
        minSdk = 30
        targetSdk = 35
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        versionCode = 17
        versionName = "0.3.8"
        manifestPlaceholders["appLabel"] = "ODCM"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        debug {
            applicationIdSuffix = ".debug"
        }
        create("preview") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".preview"
            manifestPlaceholders["appLabel"] = "ODCM Preview"
            matchingFallbacks += listOf("debug")
        }
        create("localPreview") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".localpreview"
            versionNameSuffix = "-local-preview"
            manifestPlaceholders["appLabel"] = "ODCM Local Preview"
            matchingFallbacks += listOf("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }

    packaging {
        resources {
            excludes += listOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "/META-INF/DEPENDENCIES",
                "/META-INF/LICENSE*",
                "/META-INF/NOTICE*",
                "/META-INF/*.kotlin_module",
                "/META-INF/versions/**",
            )
        }
    }

    lint {
        warningsAsErrors = false
        abortOnError = true
        checkReleaseBuilds = true
    }
    testOptions {
        unitTests.isIncludeAndroidResources = true
        // Robolectric resolves its Android runtime separately from Gradle's repositories.
        // Use Google's Maven Central mirror for the large SDK jars; keep checksum verification.
        // https://docs.cloud.google.com/docs/buildpacks/java#google_cloud_hosted_maven_central_mirror
        // https://robolectric.org/configuring/#system-properties
        unitTests.all {
            it.systemProperty("robolectric.dependency.repo.url", "https://maven-central.storage-download.googleapis.com/maven2")
        }
    }
}

androidComponents.onVariants(androidComponents.selector().withBuildType("preview")) { variant ->
    for (output in variant.outputs) {
        output.versionCode.set(19)
        output.versionName.set("0.3.10-preview")
    }
}

dependencies {
    implementation(files("libs/sherpa-onnx-1.13.3.aar"))
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    // Direct HTTP to the Claude Messages API. OkHttp is small and pools connections;
    // JSON uses Android's built-in org.json, so no reflection and nothing extra loaded at runtime.
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    testImplementation("org.robolectric:robolectric:4.14.1")
}
