// Sample app. Not published: it has no maven-publish block.
plugins {
    id("com.android.application")
}

android {
    namespace = "com.amazoflow.sample"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.amazoflow.sample"
        minSdk = 23
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(project(":amazoflow"))
}
