import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.anchornotes.app"
    compileSdk = 35

    androidResources {
        // 视频要能直接按 AssetFileDescriptor 定位，所以不压缩
        noCompress += "mp4"
    }

    // SenseVoice 模型已经移出界面，assets 里不能再有它的目录：
    // AGP 8.7 的资产合并不认源集的 exclude 规则，写了也不生效，只能靠目录本身不存在。

    buildFeatures {
        // 云端优化要读 BuildConfig 里的接口地址和密钥；密钥只写在 local.properties，不进仓库
        buildConfig = true
    }

    defaultConfig {
        applicationId = "com.anchornotes.app"
        minSdk = 24
        targetSdk = 35
        versionCode = 2
        versionName = "0.1.1"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // 云端优化的密钥、接口地址和模型名只写在 local.properties（已被 .gitignore 忽略），
        // 编译时读进 BuildConfig；文件不存在就留空，应用只做本地优化。
        val localProperties = Properties().apply {
            val file = rootProject.file("local.properties")
            if (file.exists()) file.inputStream().use { load(it) }
        }

        fun localValue(name: String): String = localProperties.getProperty(name).orEmpty().trim()

        fun quoted(value: String): String =
            "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

        buildConfigField("String", "MINIMAX_API_KEY", quoted(localValue("minimax.apiKey")))
        buildConfigField("String", "MINIMAX_ENDPOINT", quoted(localValue("minimax.endpoint")))
        buildConfigField("String", "MINIMAX_MODEL", quoted(localValue("minimax.model")))
        buildConfigField("String", "MINIMAX_ASR_ENDPOINT", quoted(localValue("minimax.asrEndpoint")))
        buildConfigField("String", "MINIMAX_ASR_MODEL", quoted(localValue("minimax.asrModel")))
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // 暂用 debug 签名，保证 release APK 可以直接安装；
            // 换成正式 keystore 时把这里改为自定义 signingConfig
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    // 仅用于 androidTest：验证三个模型能从 assets 加载并正确转写
    androidTestImplementation("androidx.test.ext:junit:1.1.5")
    androidTestImplementation("androidx.test:runner:1.5.2")
}
