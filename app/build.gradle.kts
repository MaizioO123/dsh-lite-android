import java.util.Properties

plugins {
    id("com.android.application")
}

android {
    namespace = "com.dshlite.preview"
    compileSdk = 36
    buildToolsVersion = "36.1.0"

    defaultConfig {
        applicationId = "com.dshlite.preview"
        minSdk = 26
        // Same as Termux / DSH Go: keep executing bundled binaries from app-private files allowed.
        targetSdk = 28
        versionCode = 18
        versionName = "0.9.3"
    }

    flavorDimensions += "abi"
    productFlavors {
        create("x64") {
            dimension = "abi"
        }
        create("arm64") {
            dimension = "abi"
        }
    }

    sourceSets {
        getByName("x64") {
            assets.srcDir("src/x64/assets")
            jniLibs.srcDir("src/x64/jniLibs")
        }
        getByName("arm64") {
            assets.srcDir("src/arm64/assets")
            jniLibs.srcDir("src/arm64/jniLibs")
        }
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }

    buildFeatures {
        aidl = true
    }

    androidResources {
        noCompress += listOf("xz")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    val keystoreProps = Properties().apply {
        val f = file("keystore.properties")
        if (f.exists()) f.inputStream().use { load(it) }
    }
    val hasKeystore = keystoreProps.isNotEmpty() &&
        file(keystoreProps.getProperty("storeFile", "")).exists()

    signingConfigs {
        if (hasKeystore) {
            create("preview") {
                storeFile = file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword", "")
                keyAlias = keystoreProps.getProperty("keyAlias", "dshlite")
                keyPassword = keystoreProps.getProperty("keyPassword", "")
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
            if (hasKeystore) signingConfig = signingConfigs.getByName("preview")
        }
        release {
            isMinifyEnabled = false
            if (hasKeystore) signingConfig = signingConfigs.getByName("preview")
        }
    }

    lint {
        abortOnError = true
        // targetSdk 28 is intentional: PRoot needs legacy exec from app-private files.
        disable += "ExpiredTargetSdkVersion"
    }
}

dependencies {
    implementation("org.tukaani:xz:1.10")
    implementation("org.apache.commons:commons-compress:1.27.1")
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
    testImplementation("junit:junit:4.13.2")
}
