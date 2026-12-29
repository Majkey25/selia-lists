import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val keystorePropertiesFile = rootProject.file("keystore.properties")
val keystoreProperties = Properties()
if (keystorePropertiesFile.isFile) {
    keystorePropertiesFile.inputStream().use(keystoreProperties::load)
}

val distributionChannel = providers.gradleProperty("distributionChannel").orNull
require(distributionChannel == null || distributionChannel in setOf("play", "github")) {
    "distributionChannel must be play or github"
}

android {
    ndkVersion = "28.2.13676358"
    namespace = "cz.teply.sheetset"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.majkeylab.sheetset"
        minSdk = 28
        targetSdk = 36
        versionCode = 41
        versionName = "1.2.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("boolean", "EXTERNAL_DONATIONS_ENABLED", (distributionChannel == "github").toString())
    }

    signingConfigs {
        if (keystorePropertiesFile.isFile) {
            create("release") {
                storeFile = rootProject.file(
                    requireNotNull(keystoreProperties.getProperty("storeFile")) {
                        "storeFile is missing from keystore.properties"
                    },
                )
                storePassword = requireNotNull(keystoreProperties.getProperty("storePassword")) {
                    "storePassword is missing from keystore.properties"
                }
                keyAlias = requireNotNull(keystoreProperties.getProperty("keyAlias")) {
                    "keyAlias is missing from keystore.properties"
                }
                keyPassword = requireNotNull(keystoreProperties.getProperty("keyPassword")) {
                    "keyPassword is missing from keystore.properties"
                }
            }
        }
    }

    buildTypes {
        debug {
            buildConfigField("boolean", "EXTERNAL_DONATIONS_ENABLED", (distributionChannel != "play").toString())
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            signingConfig = signingConfigs.findByName("release")
            isMinifyEnabled = true
            isShrinkResources = true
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
        compose = true
        buildConfig = true
    }

    sourceSets.getByName("main").assets.srcDir(rootProject.file("third_party"))
}

tasks.matching { it.name == "packageReleaseBundle" }.configureEach {
    val githubChannel = distributionChannel == "github"
    doFirst { check(!githubChannel) { "Google Play bundles must use distributionChannel=play" } }
}

kotlin {
    jvmToolchain(17)
}

val bloodJni = layout.buildDirectory.dir("generated/blood/jniLibs")
val ndkHome = androidComponents.sdkComponents.ndkDirectory
val buildBlood = tasks.register<Exec>("buildBlood") {
    val script = rootProject.file("tools/build-blood.py")
    val python = if (System.getProperty("os.name").startsWith("Windows")) "python" else "python3"
    inputs.file(script)
    inputs.files(rootProject.fileTree("blood") { include("*.blood", "*.c", "*.h") })
    inputs.property("ndkVersion", android.ndkVersion)
    outputs.dir(bloodJni)
    commandLine(python, script, "seliaink", ndkHome.get(), bloodJni.get())
}
android.sourceSets.getByName("main").jniLibs.directories.add(bloodJni.get().asFile.absolutePath)
tasks.named("preBuild") { dependsOn(buildBlood) }

dependencies {
    implementation("com.google.android.gms:play-services-mlkit-document-scanner:16.0.0")
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.appcompat:appcompat:1.8.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.10.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.10.0")

    implementation(platform("androidx.compose:compose-bom:2026.06.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20260814")

    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.7.0")
    androidTestImplementation(platform("androidx.compose:compose-bom:2026.06.01"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")

    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
