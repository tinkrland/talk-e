plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "com.talke.euicc"
    compileSdk = 35

    // the ndk build only turns on when the lpac submodule is checked out, so a
    // plain `assembleDebug` on a fresh clone still builds (and the app reports
    // that the lpa engine is missing instead of failing to link).
    val lpacDir = rootProject.file("third_party/lpac")
    val lpacPresent = File(lpacDir, "euicc/euicc.h").exists()

    if (lpacPresent) {
        ndkVersion = "27.2.12479018"
    }

    defaultConfig {
        minSdk = 28

        if (lpacPresent) {
            ndk {
                abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64")
            }
            externalNativeBuild {
                cmake {
                    arguments += listOf("-DANDROID_STL=c++_shared")
                    cppFlags += listOf("-std=c++17")
                }
            }
        }
    }

    if (lpacPresent) {
        externalNativeBuild {
            cmake {
                path = file("src/main/cpp/CMakeLists.txt")
                version = "3.31.0"
            }
        }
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
    implementation(libs.androidx.core.ktx)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.okhttp)
}
