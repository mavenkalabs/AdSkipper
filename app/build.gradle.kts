import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("com.google.gms.google-services")
}

android {
    namespace = "com.mavenkalabs.adskipper"
    compileSdk = 37

    defaultConfig {
        testInstrumentationRunnerArguments += mapOf("clearPackageData" to "true")
        applicationId = "com.mavenkalabs.adskipper"
        minSdk = 24
        targetSdk = 37
        versionCode = 32
        versionName = "1.0.32"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    buildTypes {
        debug {
            enableAndroidTestCoverage = false
        }
    }
    testOptions {
        execution = "ANDROIDX_TEST_ORCHESTRATOR"
        unitTests {
            isReturnDefaultValues = true
        }
    }

    buildTypes {
        debug {
            resValue("string", "revcat_key", "test_gYbxHvTUKhmJljLcCpYfPGzvWSR")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            resValue("string", "revcat_key", "goog_ycweEQBgTzAUEvLkxXeHaUmXILc")
        }
        create("releaseTest") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        buildConfig = true
        viewBinding = true
        resValues = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_11)
    }
}

dependencies {

    implementation("androidx.appcompat:appcompat:1.8.0")
    implementation("androidx.work:work-runtime-ktx:2.12.0")
    implementation("com.google.android.material:material:1.14.0")
    implementation("androidx.constraintlayout:constraintlayout:2.2.2")
    implementation("androidx.navigation:navigation-fragment:2.10.2")
    implementation("androidx.navigation:navigation-ui:2.10.2")
    implementation("androidx.preference:preference-ktx:1.2.1")
    implementation("androidx.annotation:annotation:1.11.0")
    implementation("androidx.preference:preference:1.2.1")
    implementation("androidx.fragment:fragment:1.9.2")
    implementation("androidx.core:core-ktx:1.20.0")
    implementation("com.revenuecat.purchases:purchases:11.10.1")
    implementation("com.google.mlkit:text-recognition:16.0.1")
    implementation("com.google.firebase:firebase-analytics:24.0.0")
    implementation("com.alphacephei:vosk-android:0.3.75")
    implementation("androidx.browser:browser:1.10.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20261213")
    testImplementation(kotlin("test"))
    testImplementation("org.mockito.kotlin:mockito-kotlin:6.4.0")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")

    // Core library
    androidTestImplementation("androidx.test:core:1.7.0")
    // AndroidJUnitRunner and JUnit Rules
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test:rules:1.7.0")
    androidTestUtil("androidx.test:orchestrator:1.6.1")
    // Assertions
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test.ext:truth:1.7.0")
    // uiautomator
    androidTestImplementation("androidx.test.uiautomator:uiautomator:2.4.1")
}

val mockitoAgent = configurations.create("mockitoAgent")

dependencies {
    testImplementation("org.mockito:mockito-core:5.25.0")
    mockitoAgent("org.mockito:mockito-core:5.14.2") { isTransitive = false }
}

tasks.withType<Test>().configureEach {
    jvmArgumentProviders.add(CommandLineArgumentProvider {
        listOf("-javaagent:${mockitoAgent.asPath}")
    })
}
val createDummyGoogleServices = tasks.register("createDummyGoogleServices") {
    description = "Create dummy google services json if missing"
    val targetFile = file("google-services.json")
    onlyIf { !targetFile.exists() }
    doLast {
        println("google-services.json not found. Generating dummy file...")
        targetFile.writeText(
            """
            {
              "project_info": {
                "project_number": "000000000000",
                "project_id": "dummy-project-id"
              },
              "client": [
                {
                  "client_info": {
                    "mobilesdk_app_id": "1:000000000000:android:0000000000000000",
                    "android_client_info": {
                      "package_name": "com.mavenkalabs.adskipper"
                    }
                  },
                  "api_key": [
                    {
                      "current_key": "AIzaSyDummyKeyForCIBuildOnly000000000"
                    }
                  ]
                }
              ],
              "configuration_version": "1"
            }
            """.trimIndent()
        )
    }
}

tasks.named("preBuild") {
    dependsOn(createDummyGoogleServices)
}