import java.util.Properties

pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}
plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}
// 私有依赖凭据仅从被 Git 忽略的本机配置或 CI 环境读取。
val privateRepositoryProperties = Properties().apply {
    val propertiesFile = file("local.properties")
    if (propertiesFile.isFile) propertiesFile.inputStream().use { load(it) }
}
val packagesUser = privateRepositoryProperties.getProperty("github.user")
    ?: System.getenv("GH_PACKAGES_USER") ?: System.getenv("GITHUB_ACTOR")
val packagesToken = privateRepositoryProperties.getProperty("github.token")
    ?: System.getenv("GH_PACKAGES_TOKEN") ?: System.getenv("GITHUB_TOKEN")

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // 仅这两项依赖从官方示例使用的 JitPack 解析，避免影响其他库的来源。
        maven("https://jitpack.io") {
            content {
                includeModule("com.github.getActivity", "XXPermissions")
                includeModule("com.github.getActivity", "DeviceCompat")
            }
        }
        maven("https://artifact.bytedance.com/repository/pangle/")
        maven("https://repo.dgtverse.cn/repository/maven-public/")
        maven("https://dl-maven-android.mintegral.com/repository/mbridge_android_sdk_oversea")
        maven("https://android-sdk.is.com/")
        maven("https://jfrog.anythinktech.com/artifactory/overseas_sdk")
        maven("https://artifacts.applovin.com/android")
        // TopOn 的 Chartboost SDK 与桥接依赖由各自官方仓库发布。
        maven("https://cboost.jfrog.io/artifactory/chartboost-ads/") {
            content {
                includeGroup("com.chartboost")
                includeGroup("com.iab.omid.library")
            }
        }
        maven("https://cboost.jfrog.io/artifactory/chartboost-mediation") {
            content { includeGroup("com.chartboost") }
        }
        maven("https://cboost.jfrog.io/artifactory/chartboost-core") {
            content { includeGroup("com.chartboost") }
        }
        exclusiveContent {
            forRepository {
                maven {
                    name = "RemaxPrivatePackages"
                    url = uri("https://maven.pkg.github.com/toukaRemax/remax_sdk")
                    credentials {
                        username = packagesUser
                        password = packagesToken
                    }
                }
            }
            filter { includeGroup("com.github.toukaremax") }
        }
        exclusiveContent {
            forRepository {
                maven {
                    name = "RemaxNextGenPackages"
                    url = uri("https://maven.pkg.github.com/RemaxStudio/Remax-Next-Gen-SDK")
                    credentials {
                        username = packagesUser
                        password = packagesToken
                    }
                }
            }
            filter { includeGroup("com.remax") }
        }

    }
}

rootProject.name = "AIClean&PhoneStorage"
include(":app")

include(":notification")

include(":metrics")

// SDK Core 的加载与展示策略独立，所有渠道共用这一份源码。
include(":remax-ads-core")
project(":remax-ads-core").projectDir = file("sdk/remax-ads-core")
