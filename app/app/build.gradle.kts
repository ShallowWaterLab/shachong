plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "app.suishen.shachong"
    compileSdk = 35
    defaultConfig {
        applicationId = "app.suishen.shachong"
        minSdk = 29
        targetSdk = 35
        // build_apk.sh 每次打包传入递增的版本号，在线升级靠它判断新旧
        versionCode = (System.getenv("PHONE_CLAUDE_VC") ?: "1").toInt()
        versionName = System.getenv("PHONE_CLAUDE_VN") ?: "0.1"
    }
    signingConfigs {
        create("release") {
            // 签名密钥只在打包的电脑上，路径和口令来自环境变量，不进仓库
            val ks = System.getenv("PHONE_CLAUDE_KEYSTORE")
            if (ks != null) {
                storeFile = file(ks)
                storePassword = System.getenv("PHONE_CLAUDE_KS_PASS")
                keyAlias = "phoneclaude"
                keyPassword = System.getenv("PHONE_CLAUDE_KS_PASS")
            }
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
    testOptions { unitTests.isReturnDefaultValues = true }
    packaging { resources { excludes += listOf("/META-INF/{AL2.0,LGPL2.1}", "META-INF/versions/*/OSGI-INF/MANIFEST.MF") } }
}

// 没有正式钥匙就直接失败，不悄悄换成 debug 钥匙：签名一换，手机上就不能覆盖升级了
gradle.taskGraph.whenReady {
    if (System.getenv("PHONE_CLAUDE_KEYSTORE") == null && allTasks.any { it.project == project && it.name.contains("Release") })
        throw GradleException("没有正式签名钥匙：请用 build_apk.sh 打包，或设置 PHONE_CLAUDE_KEYSTORE 和 PHONE_CLAUDE_KS_PASS")
}

dependencies {
    val bom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(bom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.github.mwiede:jsch:0.2.21")
    // 扫码填写设置（不依赖 Google Play 服务）
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")
    // 安卓自带加密库没有 Ed25519，JSch 会自动改用 BouncyCastle
    implementation("org.bouncycastle:bcprov-jdk18on:1.79")
    // 终端页的 VT100/xterm 解析（Termux，Apache-2.0）；显示由我们自己用 Compose 画
    implementation("com.github.termux.termux-app:terminal-emulator:v0.118.1")
    // 单元测试（只测不依赖界面的规则）；安卓自带的 org.json 在电脑上是空壳，测试时换成真的
    testImplementation("junit:junit:4.13.2")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")   // 假的语音服务器
    testImplementation("org.json:json:20240303")
}
