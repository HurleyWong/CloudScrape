plugins {
    alias(libs.plugins.app)
    alias(libs.plugins.compose)
    alias(libs.plugins.serialization)
    alias(libs.plugins.ksp)
}
android {
    namespace = "com.cloudscrape.app"
    compileSdk = 37
    val aliClient = providers.gradleProperty("cloudscrape.aliClientId").orNull.orEmpty().trim()
    require(aliClient.matches(Regex("[a-zA-Z0-9_.-]{0,128}")))
    defaultConfig {
        buildConfigField("String","ALI_CLIENT_ID","\"$aliClient\"")
        applicationId = "com.cloudscrape.app"
        minSdk = 26
        targetSdk = 37
        versionCode = 19
        testInstrumentationRunner = "com.cloudscrape.verify.BridgeCheck"
        versionName = "1.9.6"
        ndk {
            abiFilters += "arm64-v8a"
        }
    }
    androidResources {
        localeFilters += listOf("en", "zh", "zh-rCN")
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            vcsInfo.include = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
        resources {
            excludes += setOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "/META-INF/LICENSE*",
                "/META-INF/**/LICENSE*",
                "/META-INF/NOTICE*",
                "/META-INF/**/NOTICE*",
                "/META-INF/*.kotlin_module",
                "/META-INF/*.version",
                "/META-INF/CHANGES",
                "/META-INF/README*",
                "/META-INF/com/android/build/gradle/**",
                "DebugProbesKt.bin",
                "kotlin-tooling-metadata.json",
                "kotlin/*.kotlin_builtins",
                "kotlin/**/*.kotlin_builtins",
            )
        }
    }
    bundle { language { enableSplit = false } }
    buildFeatures { compose = true; buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
ksp { arg("room.schemaLocation", "$projectDir/schemas") }
dependencies {
    implementation(platform(libs.bom))
    implementation(libs.material)
    implementation(libs.icons)
    implementation(libs.activity)
    implementation(libs.lifecycle)
    implementation(libs.viewmodel)
    implementation(libs.nav)
    implementation(libs.coil)
    implementation(libs.room)
    implementation(libs.datastore)
    implementation(libs.work)
    ksp(libs.compiler)
    implementation(libs.security)
    implementation(libs.http)
    implementation(libs.retrofit)
    implementation(libs.converter)
    implementation(libs.json)
    implementation(libs.coroutines)
    testImplementation(libs.junit)
    testImplementation(libs.mock)
}
