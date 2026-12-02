pluginManagement {
    includeBuild("build-logic")
    repositories {
        // 沙箱环境 Java 无法直连 dl.google.com / plugins.gradle.org / repo.maven.apache.org，
        // 统一使用可达的阿里云镜像（google 镜像含全部 AGP/AndroidX 组件）。
        maven { url = uri("https://maven.aliyun.com/repository/google") }
        maven { url = uri("https://maven.aliyun.com/repository/gradle-plugin") }
        maven { url = uri("https://maven.aliyun.com/repository/public") }
        maven { url = uri("https://maven.aliyun.com/repository/central") }
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        maven { url = uri("https://maven.aliyun.com/repository/google") }
        maven { url = uri("https://maven.aliyun.com/repository/public") }
        maven { url = uri("https://maven.aliyun.com/repository/central") }
    }
}

plugins {
    id("com.android.settings") version "9.4.1"
    // foojay-resolver removed: local JDK 25 is used (auto-download disabled), no toolchain provisioning needed.
}

android {
    compileSdk = 37
    minSdk = 28
    targetSdk = 37
    ndkVersion = "29.0.14206865"
    buildToolsVersion = "37.0.0"
}

enableFeaturePreview("TYPESAFE_PROJECT_ACCESSORS")
enableFeaturePreview("STABLE_CONFIGURATION_CACHE")
rootProject.name = "EhViewer"
include(":app")
include(":media3-ffmpeg")
include(":benchmark")
include(":core:common")
include(":core:data")
include(":core:i18n")
include(":core:ui")
