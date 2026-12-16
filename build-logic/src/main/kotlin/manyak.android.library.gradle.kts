plugins {
    id("com.android.library")
    id("manyak.quality")
}

android {
    compileSdk {
        version = release(AndroidSdk.COMPILE)
    }

    defaultConfig {
        minSdk = AndroidSdk.MIN
    }

    compileOptions {
        sourceCompatibility = AndroidSdk.java
        targetCompatibility = AndroidSdk.java
    }
}
