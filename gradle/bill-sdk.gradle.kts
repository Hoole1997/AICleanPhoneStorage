import org.gradle.api.artifacts.ExternalModuleDependency

// 直接引用 AAR 不会带入发布元数据。以下坐标和排除项与 Bill .23 的 release Gradle 模块一致。
// 升级 AAR 时一并核对 release API / runtime 两组依赖。
val billCompileDependencies = listOf(
    "org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.1",
    "org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.1",
    "androidx.lifecycle:lifecycle-runtime-ktx:2.9.2",
    "com.github.toukaremax:core:1.0.15",
    "com.squareup.okhttp3:okhttp:4.12.0",
    "com.google.android.libraries.ads.mobile.sdk:ads-mobile-sdk:1.2.1",
    "com.pangle.global:pag-sdk-m:8.1.6.8",
    "com.pangle.global:mintegral-adapter:16.9.91.1",
    "com.thinkup.sdk:core-tpn:6.6.40",
    "androidx.appcompat:appcompat:1.6.1",
    "androidx.browser:browser:1.4.0",
    "com.thinkup.sdk:adapter-tpn-sdm:6.5.79.1.0",
    "com.smartdigimkttech.sdk:smartdigimkttech-sdk:6.5.79",
    "com.thinkup.sdk:adapter-tpn-vungle:7.7.3.1.1",
    "com.vungle:vungle-ads:7.7.3",
    "com.google.android.gms:play-services-basement:18.1.0",
    "com.google.android.gms:play-services-ads-identifier:18.0.1",
    "com.thinkup.sdk:adapter-tpn-bigo:5.9.0.1.1",
    "com.bigossp:bigo-ads:5.9.0",
    "com.thinkup.sdk:adapter-tpn-pangle:8.1.0.3.1.0",
    "com.google.android.gms:play-services-ads-identifier:18.2.0",
    "com.thinkup.sdk:adapter-tpn-facebook:6.21.0.1.1",
    "com.facebook.android:audience-network-sdk:6.21.0",
    "androidx.annotation:annotation:1.0.0",
    "com.thinkup.sdk:adapter-tpn-gma-next-gen:1.2.1.1.0",
    "com.thinkup.sdk:adapter-tpn-mintegral:17.1.61.1.1",
    "com.mbridge.msdk.oversea:mbridge_android_sdk:17.1.61",
    "androidx.recyclerview:recyclerview:1.1.0",
    "com.thinkup.sdk:adapter-tpn-ironsource:9.2.0.1.2",
    "com.unity3d.ads-mediation:mediation-sdk:9.2.0",
    "com.google.android.gms:play-services-appset:16.0.2",
    "com.thinkup.sdk:adapter-tpn-kwai:1.2.21.1.2",
    "io.github.kwainetwork:adApi:1.2.21",
    "io.github.kwainetwork:adImpl:1.2.21",
    "androidx.media3:media3-exoplayer:1.0.0-alpha01",
    "com.google.android.material:material:1.2.1",
    "androidx.annotation:annotation:1.2.0",
    "org.jetbrains.kotlin:kotlin-stdlib-jdk7:1.4.10",
    "com.thinkup.sdk:adapter-tpn-fyber:8.4.2.1.2",
    "com.fyber:marketplace-sdk:8.4.2",
    "com.google.android.gms:play-services-basement:18.9.0",
    "com.thinkup.sdk:adapter-tpn-moloco:4.10.1.1.0",
    "com.moloco.sdk:moloco-sdk:4.10.1",
    "com.thinkup.sdk:adapter-tpn-unityads:4.18.0.1.0",
    "com.unity3d.ads:unity-ads:4.18.0",
    "com.thinkup.sdk:adapter-tpn-chartboost:9.12.0.1.1",
    "com.chartboost:chartboost-sdk:9.12.0",
    "com.chartboost:chartboost-mediation-sdk:5.3.0",
    "com.chartboost:chartboost-core-sdk:1.1.0",
    "com.chartboost:chartboost-mediation-adapter-chartboost:5.9.11.0.0",
    "androidx.media3:media3-exoplayer:1.4.1",
    "androidx.media3:media3-ui:1.4.1",
    "com.jakewharton.retrofit:retrofit2-kotlinx-serialization-converter:1.0.0",
    "com.squareup.okhttp3:logging-interceptor:4.11.0",
    "com.squareup.retrofit2:converter-scalars:2.9.0",
    "com.squareup.retrofit2:retrofit:2.9.0",
    "org.jetbrains.kotlinx:kotlinx-coroutines-android:1.7.3",
    "org.jetbrains.kotlinx:kotlinx-serialization-json:1.5.1",
    "com.thinkup.sdk:tramini-plugin-tpn:6.5.73",
    "com.google.ads.mediation:facebook:6.21.0.2",
    "com.applovin:applovin-sdk:13.6.4",
    "com.applovin.mediation:mintegral-adapter:17.1.61.0",
    "com.applovin.mediation:fyber-adapter:8.4.2.0",
    "com.applovin.mediation:moloco-adapter:4.10.1.0",
    "androidx.databinding:viewbinding:8.13.2",
)

val billRuntimeOnlyDependencies = listOf(
    "com.google.code.gson:gson:2.10.1",
    "org.jsoup:jsoup:1.23.2",
    "com.blankj:utilcodex:1.31.1",
    "androidx.core:core-ktx:1.17.0",
    "com.google.android.material:material:1.12.0",
    "com.github.li-xiaojun:XPopup:2.10.0",
    "com.github.bumptech.glide:glide:4.16.0",
)

dependencies {
    val dependenciesByScope = mapOf(
        "implementation" to billCompileDependencies,
        "runtimeOnly" to billRuntimeOnlyDependencies,
    )
    dependenciesByScope.forEach { (configuration, coordinates) ->
        coordinates.forEach { coordinate ->
            val dependency = create(coordinate) as ExternalModuleDependency
            // Bill 使用 GMA Next-Gen；旧版 GMA 传递依赖按原 SDK 规则排除。
            dependency.exclude(mapOf("group" to "com.google.android.gms", "module" to "play-services-ads"))
            dependency.exclude(mapOf("group" to "com.google.android.gms", "module" to "play-services-ads-lite"))
            if (coordinate.startsWith("com.google.ads.mediation:facebook:")) {
                dependency.exclude(mapOf("group" to "com.google.android.gms", "module" to "play-services-ads-api"))
            }
            add(configuration, dependency)
        }
    }
}
