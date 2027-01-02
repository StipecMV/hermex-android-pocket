plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.legacy.kapt)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// Firebase config carries the project's API key, so it is a per-machine file, never committed:
// CI materialises it from the GOOGLE_SERVICES_JSON secret. Applying the plugin unconditionally
// would fail every build that has no such file, so it is applied only when the file is there.
// The *dependencies* are not gated: RelayMessagingService extends FirebaseMessagingService, so
// the vendor class must compile in every clone. Initialisation is what the json controls — a
// build without it has no default FirebaseApp, and the service's callbacks return early.
val hasFirebaseConfig = file("google-services.json").exists()
if (hasFirebaseConfig) {
    apply(plugin = "com.google.gms.google-services")
}

val releaseSigningEnvNames = listOf(
    "HERMEX_ANDROID_KEYSTORE_FILE",
    "HERMEX_ANDROID_KEYSTORE_PASSWORD",
    "HERMEX_ANDROID_KEY_ALIAS",
    "HERMEX_ANDROID_KEY_PASSWORD",
)
val hasReleaseSigningEnv = releaseSigningEnvNames.all { name ->
    providers.environmentVariable(name).orNull?.isNotBlank() == true
}

android {
    namespace = "com.uzairansar.hermex"
    compileSdk = 36

    defaultConfig {
        applicationId = "sk.stipecmv.hermex.pocket"
        minSdk = 26
        targetSdk = 36
        versionCode = 100
        versionName = "2.6.0.31"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables.useSupportLibrary = true
    }

    signingConfigs {
        if (hasReleaseSigningEnv) {
            create("release") {
                storeFile = file(providers.environmentVariable("HERMEX_ANDROID_KEYSTORE_FILE").get())
                storePassword = providers.environmentVariable("HERMEX_ANDROID_KEYSTORE_PASSWORD").get()
                keyAlias = providers.environmentVariable("HERMEX_ANDROID_KEY_ALIAS").get()
                keyPassword = providers.environmentVariable("HERMEX_ANDROID_KEY_PASSWORD").get()
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            if (hasReleaseSigningEnv) {
                signingConfig = signingConfigs.getByName("release")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        buildConfig = true
        compose = true
    }

    testOptions {
        managedDevices {
            localDevices {
                create("pixel2api27") {
                    device = "Pixel 2"
                    apiLevel = 27
                    systemImageSource = "aosp"
                    testedAbi = "x86"
                }
                create("pixel2api35") {
                    device = "Pixel 2"
                    apiLevel = 35
                    systemImageSource = "aosp-atd"
                    testedAbi = "x86_64"
                }
                create("pixel2api36") {
                    device = "Pixel 2"
                    apiLevel = 36
                    systemImageSource = "aosp"
                    testedAbi = "x86_64"
                }
            }
        }
    }
}

kapt {
    arguments {
        arg("room.schemaLocation", "$projectDir/schemas")
    }
}

dependencies {
    implementation(project(":core:hermes-transport"))

    // Unconditional: RelayMessagingService extends FirebaseMessagingService, so the vendor
    // class has to be on the compile classpath in every clone, config or no config. Whether
    // Firebase actually initialises is decided by google-services.json (see the plugin block).
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.messaging)

    implementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(platform(libs.androidx.compose.bom))

    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.biometric)
    implementation(libs.androidx.browser)
    // androidx.activity 1.12 mints ActivityResult request codes >= 0x10000, while the fragment 1.2.5
    // pulled in transitively by androidx.biometric 1.1.0 rejected them in
    // FragmentActivity.checkForValidRequestCode -> IllegalArgumentException on every permission
    // request (2.5.1 crashed the app when the composer asked for CAMERA). Fragment 1.9.2's
    // validator is a no-op, so the activity's codes are accepted.
    implementation(libs.androidx.fragment)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.room.ktx)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.security.crypto)
    implementation(libs.haze)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.markwon.core)
    implementation(libs.markwon.ext.strikethrough)
    implementation(libs.markwon.ext.tables)
    implementation(libs.markwon.ext.tasklist)
    implementation(libs.markwon.ext.latex)
    implementation(libs.markwon.html)
    implementation(libs.markwon.inline.parser)
    implementation(libs.markwon.linkify)
    implementation(libs.markwon.syntax.highlight) {
        exclude(group = "org.jetbrains", module = "annotations-java5")
    }
    implementation(libs.okhttp)
    implementation(libs.okhttp.logging)
    implementation(libs.okhttp.sse)
    implementation(project(":core:hermes-transport"))
    implementation(libs.prism4j) {
        exclude(group = "org.jetbrains", module = "annotations-java5")
    }

    kapt(libs.androidx.room.compiler)
    kapt(libs.prism4j.bundler)

    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.mockwebserver)
    testImplementation(libs.turbine)

    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.mockwebserver)
    // The transport is a plain Kotlin/JVM module with no Android types, so its on-device smoke
    // has to live in :app — the only module here that can run instrumented tests. Test-only.
    androidTestImplementation(project(":core:hermes-transport"))
}
