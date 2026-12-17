// Top-level build file where you can add configuration options common to all sub-projects/modules.
buildscript {
    dependencies {
        classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.4.0")
    }
}
plugins {
    id("com.android.application") version "9.5.3" apply false
    id("com.google.gms.google-services") version "4.6.0" apply false
}