import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
// CI uses a monotonically increasing main-history version; local builds retain 1.
val ciVersionCode = providers.gradleProperty("unplugpayCiVersionCode").orNull?.toInt() ?: 1
require(ciVersionCode in 1..2100000000) { "Invalid Android versionCode" }

android {
    namespace = "pl.cherryjuice.otc.debug"
    compileSdk = 35
    defaultConfig {
        applicationId = "pl.cherryjuice.otc.debug"
        minSdk = 31
        targetSdk = 35
        versionCode = ciVersionCode
        versionName = "0.1"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}
dependencies {
    implementation("com.google.android.gms:play-services-nearby:19.3.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("org.bouncycastle:bcprov-jdk18on:1.80")
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    testImplementation("org.bouncycastle:bcpkix-jdk18on:1.80")
}
