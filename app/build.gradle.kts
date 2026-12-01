plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.fluidsynth_personalizado"
    compileSdk = 35
    ndkVersion = "27.0.12077973"

    signingConfigs {
        create("fixa") {
            storeFile = file("chave.keystore")
            storePassword = "senha123"
            keyAlias = "senha"
            keyPassword = "senha123"
        }
    }

    defaultConfig {
        applicationId = "com.fluidsynth_personalizado"
        minSdk = 26
        targetSdk = 35
        // minutos desde 1970: sempre cresce, então cada build novo instala por cima do anterior
        versionCode = (System.currentTimeMillis() / 60000).toInt()
        versionName = "0.2"
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
        externalNativeBuild {
            cmake {
                cppFlags += listOf("-std=c++17", "-O2")
                arguments += "-DANDROID_STL=c++_shared"
            }
        }
    }
    buildTypes {
		debug {
			signingConfig = signingConfigs.getByName("fixa")
		}
    }
    externalNativeBuild {
        cmake { path = file("src/main/cpp/CMakeLists.txt") }
    }
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.09.03"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.core:core-ktx:1.13.1")
}
