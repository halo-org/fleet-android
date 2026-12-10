plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.roborazzi)
}

android {
    namespace = "org.halo.fleet"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "org.halo.fleet"
        minSdk = 37
        targetSdk = 37
        // CI numbers each build by its workflow run, so an APK names the
        // run and commit it came from. Local builds are version 1, "local".
        val run = providers.environmentVariable("GITHUB_RUN_NUMBER")
        val commit = providers.environmentVariable("GITHUB_SHA")
        versionCode = run.map(String::toInt).getOrElse(1)
        versionName = run.zip(commit) { number, sha -> "$number-${sha.take(7)}" }.getOrElse("local")
    }

    signingConfigs {
        // A throwaway key committed on purpose so that release builds from any
        // checkout upgrade each other in place. It is not secret and proves
        // nothing about who built the APK.
        create("release") {
            storeFile = file("release.keystore")
            storePassword = "fleet-not-secret"
            keyAlias = "fleet"
            keyPassword = "fleet-not-secret"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    buildFeatures {
        compose = true
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all { test ->
                test.systemProperty("robolectric.pixelCopyRenderMode", "hardware")
            }
        }
    }

    lint {
        abortOnError = true
        warningsAsErrors = true
        // These report newer releases of tools and libraries, so they would
        // fail an unchanged checkout over time.
        disable += setOf("GradleDependency", "NewerVersionAvailable", "AndroidGradlePluginVersion", "OldTargetApi")
    }
}

roborazzi {
    outputDir = file("src/test/screenshots")
}

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.androidx.core)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.viewmodel.navigation3)
    implementation(libs.compose.material3)
    implementation(libs.compose.material3.adaptive.navigation3)
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.navigation3.runtime)
    implementation(libs.navigation3.ui)
    implementation(libs.okhttp)
    implementation(libs.commonmark)
    implementation(libs.commonmark.autolink)
    implementation(libs.commonmark.strikethrough)
    implementation(libs.commonmark.tables)
    implementation(libs.commonmark.task.list.items)
    implementation(libs.kotlinx.serialization.json)
    debugImplementation(libs.compose.ui.tooling)

    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.compose.ui.test.junit4)
    debugImplementation(libs.compose.ui.test.manifest)
}

composeCompiler {
    stabilityConfigurationFiles.add(layout.projectDirectory.file("compose-stability.conf"))
}
