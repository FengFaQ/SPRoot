import java.util.Properties

// SPRoot 管理器 —— app 模块
//
// 版本矩阵（与 KernelSU manager 完全同源，实证来源见 gradle/libs.versions.toml 注释）：
//   AGP 9.5.3 / Kotlin 2.5.0 / Compose BOM 2026.12.00 / miuix 0.9.5-rc05
//   compileSdk 37.2（miuix AAR 要求 minCompileSdk=37）/ build-tools 37.0.0 / minSdk 26 / JDK 21
plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

// ---------------------------------------------------------------------------
// 签名（方案 A：keystore 入 private 仓库；同时兼容环境变量，便于 fork/CI 覆盖）
// 查找顺序：newapp/keystore/keystore.properties > 环境变量 > 无（release 产出 unsigned，仍可编译）
// ---------------------------------------------------------------------------
val keystoreDir = rootProject.layout.projectDirectory.dir("keystore")
val keystorePropsFile = keystoreDir.file("keystore.properties").asFile
val keystoreProps = Properties().apply {
    if (keystorePropsFile.isFile) keystorePropsFile.inputStream().use { load(it) }
}

fun signingValue(props: Properties, key: String, env: String): String? =
    System.getenv(env)?.takeIf { it.isNotBlank() } ?: props.getProperty(key)?.takeIf { it.isNotBlank() }

val signingStoreFile: File? = signingValue(keystoreProps, "storeFile", "SPROOT_KEYSTORE")?.let { path ->
    val candidate = File(path)
    when {
        candidate.isAbsolute -> candidate
        // keystore.properties 里的 "keystore/xxx.jks" 是相对 newapp/ 的
        rootProject.layout.projectDirectory.file(path).asFile.isFile ->
            rootProject.layout.projectDirectory.file(path).asFile
        else -> keystoreDir.file(path).asFile
    }
}
val signingStorePassword = signingValue(keystoreProps, "storePassword", "SPROOT_KEYSTORE_PASSWORD")
val signingKeyAlias = signingValue(keystoreProps, "keyAlias", "SPROOT_KEY_ALIAS")
val signingKeyPassword = signingValue(keystoreProps, "keyPassword", "SPROOT_KEY_PASSWORD")
val hasSigningKey = signingStoreFile?.isFile == true && !signingStorePassword.isNullOrBlank() &&
    !signingKeyAlias.isNullOrBlank() && !signingKeyPassword.isNullOrBlank()
if (!hasSigningKey && gradle.startParameter.taskNames.any { it.contains("Release", ignoreCase = true) }) {
    throw org.gradle.api.GradleException("release build requires a signing key (set SPROOT_KEYSTORE* env or keystore/keystore.properties); refusing to produce an unsigned release")
}

android {
    namespace = "com.sproot.manager"

    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }
    buildToolsVersion = "37.0.0"

    defaultConfig {
        applicationId = "com.sproot.manager"
        minSdk = 26
        targetSdk = 37
        // 版本号：源码基线 0.1.0-CI；sproot-build.yml 每次新构建传 -PversionNameOverride=0.1.N-CI。
        val ciVersionName = providers.gradleProperty("versionNameOverride").orNull?.takeIf { it.isNotBlank() }
        val ciVersionCode = providers.gradleProperty("versionCodeOverride").orNull?.toIntOrNull()
        versionCode = ciVersionCode ?: 1
        versionName = ciVersionName ?: "0.1.0-CI"
        // 只交付 arm64：SK 修补引擎与 magiskboot 均只交叉编译 aarch64
        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }

    if (hasSigningKey) {
        signingConfigs {
            register("sproot") {
                storeFile = signingStoreFile
                storePassword = signingStorePassword
                keyAlias = signingKeyAlias
                keyPassword = signingKeyPassword
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            // 暂不混淆：修补/日志路径需要可读堆栈；R8 规则后续单独评估
            isMinifyEnabled = false
            if (hasSigningKey) {
                signingConfig = signingConfigs.getByName("sproot")
            }
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    packaging {
        jniLibs {
            // 必须解压：libmagiskboot.so 需是 nativeLibraryDir 下的真实可执行文件，
            // 才能被 ProcessBuilder 直接 exec（不是 filesDir —— 规避旧版缺陷 ⑨）。
            useLegacyPackaging = true
        }
        resources {
            excludes += listOf("/META-INF/{AL2.0,LGPL2.1}", "META-INF/*.version")
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_21)
        freeCompilerArgs.addAll(
            "-opt-in=androidx.compose.foundation.ExperimentalFoundationApi",
        )
    }
}

// ---------------------------------------------------------------------------
// miuix 版本差（Maven Central 实况，勿"顺手统一"）
//
// `miuix-icons-android`（经典 Icons：MiuixIcons.Extended.* / .Basic.*）**最新只发到
// 0.9.5-rc02**，而 -ui / -nav / -preference / -blur / -glass / -icons-symbol 都发到
// 0.9.5-rc05。若沿用统一的 `miuix` version.ref，构建会直接失败：
//   Could not find top.yukonga.miuix.kmp:miuix-icons-android:0.9.5-rc05
// 因此该模块在 libs.versions.toml 里单独用 `miuix-icons-legacy = 0.9.5-rc02` 钉版本。
// （KernelSU manager 不用这个模块，只用 icons-symbol；SPRoot 的 UI 复刻收尾时
//   会把 Extended/Basic 图标全部换成 Symbol，届时可移除该依赖。）
// ---------------------------------------------------------------------------

// miuix 的 ui/nav/preference 都会传递 material3-window-size-class（CMP 的 alpha 版），
// 其 runtime 变体会把 material3 约束抬到 alpha，造成编译期/运行期版本不一致。
// miuix 源码对 WindowSizeClass 零引用（docs/research/miuix-integration.md §1.3），全局排除最稳。
configurations.configureEach {
    exclude(group = "org.jetbrains.compose.material3", module = "material3-window-size-class")
    exclude(group = "org.jetbrains.compose.material3", module = "material3-window-size-class-android")
}

dependencies {
    testImplementation(libs.junit)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.runtime)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.activity.compose)

    // miuix 模块（照抄 KernelSU 的 miuix 实现所需，再补一个过渡期依赖）
    //  ui            —— 基础组件（Scaffold/TopAppBar/Card/NavigationBar/NavigationRail…）
    //  icons-symbol  —— MiuixIcons.Symbol（580 个 Symbol 图标；KSU 用的就是这套）
    //  icons         —— 经典 Icons（MiuixIcons.Extended.*），**过渡期保留**：
    //                   SPRoot 原有页面大量使用 MiuixIcons.Extended.Theme/Info/...，
    //                   复刻 KSU 各页时逐文件改成 Symbol 后即可删除本行。
    //                   （该 artifact Maven Central 最新只到 rc02，故单独钉 0.9.5-rc02）
    //  nav           —— NavDisplay/backstack（关于页等子页面转场）
    //  preference    —— 设置页的 SwitchPreference/ArrowPreference/DropdownPreference
    //  blur          —— TopAppBar/底栏毛玻璃；用 isRenderEffectSupported() 守卫
    //  material      —— isRenderEffectSupported()/isRuntimeShaderSupported()（blur 已传递，显式声明防漂移）
    //  glass         —— GlassNavigationBar/GlassSearchBar 等玻璃态组件（KSU 底栏复刻必需）
    implementation(libs.miuix.ui)
    implementation(libs.miuix.icons.symbol)
    implementation(libs.miuix.nav)
    implementation(libs.miuix.preference)
    implementation(libs.miuix.blur)
    implementation(libs.miuix.material)
    implementation(libs.miuix.glass)

    // KSU UI 复刻所需：androidx.navigationevent（GlassScreenSearch 的预测性返回）
    // 与 lifecycle-runtime-compose（ObserveAsEvents 的 LocalLifecycleOwner/repeatOnLifecycle）。
    implementation(libs.androidx.navigationevent.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
}
