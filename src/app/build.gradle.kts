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

    packaging {
        jniLibs {
            // libonnxruntime.so 已经在 src/main/jniLibs 里（1.28.2，给语音识别用的），
            // AAR 里那份同名文件不取，包内已有的那份优先
            pickFirsts += "**/libonnxruntime.so"
            // Java 桥接库取本地那份：版本需求字符串被改成 VERS_1.28.2，
            // 才和包内的运行时对得上（.tools/patch_ort_jni.py 生成的）
            pickFirsts += "**/libonnxruntime4j_jni.so"
        }
    }

    defaultConfig {
        applicationId = "com.anchornotes.app"
        minSdk = 24
        targetSdk = 35
        versionCode = 28
        versionName = "0.5.6"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // 只留这两个 ABI：包里本来就只有它们的原生库（sherpa-onnx 和 onnxruntime），
        // 32 位设备装上也跑不起来，索性不让它装。省下五十多兆。
        ndk {
            abiFilters += listOf("arm64-v8a", "x86_64")
        }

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

    // 离线 OCR 的推理框架：只有 Java 层用官方 AAR，
    // native 库继续用包里已有的 onnxruntime 1.28.2（AAR 里那份同名文件取包内这份）
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.28.0")
    // Markdown 解析：课堂笔记要显示成真正的排版，不能是一堆井号和星号
    implementation("org.commonmark:commonmark:0.22.0")
    implementation("org.commonmark:commonmark-ext-gfm-tables:0.22.0")
    // 删除线：GFM 的一部分，笔记里偶尔要标掉作废的要点
    implementation("org.commonmark:commonmark-ext-gfm-strikethrough:0.22.0")
    // WebDAV 要发 PROPFIND 这种非常规方法，HttpURLConnection 不认（会抛
    // ProtocolException），只能用 OkHttp。它不挑方法，列目录才走得通。
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
}
