plugins {
    id("com.android.application")
}

android {
    compileSdk = 30

    defaultConfig {
        applicationId = "com.yume.kizuna"
        minSdk = 26
        targetSdk = 30
    versionCode = 2
    versionName = "1.1"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

}

dependencies {
    implementation(files("../.buildtools/shizuku/api-classes.jar"))
    implementation(files("../.buildtools/shizuku/aidl-classes.jar"))
    implementation(files("../.buildtools/shizuku/shared-classes.jar"))
    implementation(files("../.buildtools/shizuku/provider-classes.jar"))
    implementation(files("../.buildtools/shizuku/annotation-1.3.0.jar"))
    implementation(files("../.buildtools/zxing-core-3.5.3.jar"))
}
