package com.sproot.manager.core

import android.content.Context

/**
 * 内置模块组件（B 步）：把随 APK 分发的官方 release zip 装成 apd 模块。
 *
 * ## 为什么组件表硬编码，而不读 `app/builtin-components.json`
 * 那份清单在仓库的 `app/` 目录下，**不在 `src/main/assets/` 里，不进 APK**
 * （`app/build.gradle.kts` 未做任何 assets sourceSets 定制）。运行时读不到它，
 * 所以这里保留一份与清单逐字一致的表；两边的漂移由
 * `quality/static/check_builtin_assets.py`（校验 assets 文件 sha256/size）
 * 与 `tools/check.py` 的 Kotlin 静态自检兜住。改这里必须同步改那份 JSON。
 *
 * ## 为什么要在装完之后再改 Mountify 的 config.sh
 * Mountify 的 `customize.sh` 在安装末尾会把 `config.sh` 复制到持久目录
 * `/data/adb/mountify/config.sh`（**只在文件缺失或旧版 <166 时复制**），此后
 * `post-fs-data.sh` 只 source 持久副本、不再读模块目录里那份。而 zip 里那份
 * 是 `MOUNT_DEVICE_NAME="overlay"`，必须改成 `"APatch"` 才能让 Zygisk 助手
 * 认出并卸载 SPRoot 的挂载点（zip 内注释原文：「you can put "KSU", "APatch"
 * here so a zygisk provider can umount」）。安装后覆盖持久副本是**幂等**的：
 * 重装时 `customize.sh` 发现文件已存在就不再覆盖。
 *
 * ## 为什么注入走 `busybox sed -i` 而不是 `sh -c`
 * 本项目铁律：`ApdClient` 与 `PatchPipeline` 都禁止 `sh -c` 拼串（见
 * `core/ApdClient.kt:17`、`core/PatchPipeline.kt:38` 的 KDoc）。`rootExec` 的
 * argv 是数组，直接调 `busybox sed -i <expr> <file>` 只传参数、不经 shell，
 * 既守住铁律又能拿到逐个参数的日志。`busybox` 里确有 `sed` applet（实测
 * Magisk v31.1 的 aarch64 busybox 含 sed/cat/grep/setfattr）。
 */
object BuiltinComponents {
    private const val TAG = "Builtin"

    /** assets 下的目录名（`app/src/main/assets/builtin/`） */
    const val ASSET_DIR = "builtin"

    /** Mountify 持久配置里控制挂载设备名的键 */
    const val MOUNT_DEVICE_NAME_KEY = "MOUNT_DEVICE_NAME"

    /** 让 Zygisk 助手能认出并卸载 SPRoot 挂载点所需的取值 */
    const val MOUNT_DEVICE_NAME_VALUE = "APatch"

    /** apd 部署时装好的 busybox（`defs::BINARY_DIR` + `busybox`） */
    private const val BUSYBOX = "/data/adb/ap/bin/busybox"

    /** Mountify 的持久配置副本（运行时只读这一份） */
    const val MOUNTIFY_CONFIG = "/data/adb/mountify/config.sh"

    private const val CACHE_PREFIX = "builtin-"

    /**
     * 一个内置组件。[size] 与 [sha256] 必须与官方 release 逐字一致，也必须在
     * `app/builtin-components.json` 里同样登记；复制到 cache 后会逐步校验。
     */
    data class Component(
        val id: String,
        val name: String,
        val version: String,
        val versionCode: Int,
        val moduleId: String,
        val assetName: String,
        val size: Long,
        val sha256: String,
        val license: String,
        val licenseUrl: String,
        val sourceUrl: String,
        val notes: String,
        /** 装完后是否需要注入 `MOUNT_DEVICE_NAME`（只有 Mountify 需要） */
        val injectMountDevice: Boolean = false,
    ) {
        val assetPath: String get() = "$ASSET_DIR/$assetName"
    }

    val COMPONENTS: List<Component> = listOf(
        Component(
            id = "neozygisk",
            name = "NeoZygisk",
            version = "v2.4",
            versionCode = 289,
            moduleId = "zygisksu",
            assetName = "neozygisk-v2.4.zip",
            size = 2401208L,
            sha256 = "93a1425c67bb89f58a0dcb9fc823ec93f6472214f221e667a70b67c6a6e061a1",
            license = "GPL-3.0",
            licenseUrl = "https://www.gnu.org/licenses/gpl-3.0.html",
            sourceUrl = "https://github.com/JingMatrix/NeoZygisk/releases/download/v2.4/NeoZygisk-v2.4-289-release.zip",
            notes = "官方 release 原样分发（module.prop: id=zygisksu, versionCode=289）；不修改源码/脚本",
        ),
        Component(
            id = "mountify",
            name = "Mountify",
            version = "v2.0.5",
            versionCode = 205,
            moduleId = "mountify",
            assetName = "mountify-205.zip",
            size = 554882L,
            sha256 = "2b1850e73bfb0b3dcec8b250272ee9a172b7456f5e2cb53bb5b11d5a0b8848c9",
            license = "Unlicense",
            licenseUrl = "https://unlicense.org/",
            sourceUrl = "https://github.com/backslashxx/mountify/releases/download/205/mountify.zip",
            notes = "公有领域（module.prop: id=mountify, versionCode=205）；zip 原样分发，装完后由 App 注入 " +
                "MOUNT_DEVICE_NAME=\"APatch\"",
            injectMountDevice = true,
        ),
    )

    fun byId(id: String): Component? = COMPONENTS.firstOrNull { it.id == id }

    /** 注入结果：`verified` 只有在回读到的行逐字等于目标值时才为 true */
    data class Injection(
        val ok: Boolean,
        val verified: Boolean,
        val wrote: Boolean,
        val line: String,
        val detail: String,
    )

    /** 一次安装的完整结果（交给 UI 直接展示，不做二次解读） */
    data class Outcome(
        val ok: Boolean,
        val component: Component,
        val message: String,
        /** 人类可读的步骤流水，UI 原样显示，便于用户/开发者定位失败环节 */
        val steps: List<String>,
        val installExitCode: Int = 0,
        val installMessage: String = "",
        val injection: Injection? = null,
    )

    /**
     * 把 assets 里的 zip 复制到 cache 并逐项校验。
     *
     * 校验顺序刻意从便宜到贵：先 `ModuleRepository.validateZip`（PK 头/大小上限），
     * 再比 size，最后算 sha256。任何一步失败都会删掉半成品，不把坏包留给 apd。
     *
     * @return (文件, null) 成功；(null, 原因) 失败
     */
    fun stage(context: Context, component: Component): Pair<java.io.File?, String?> {
        val target = java.io.File(context.cacheDir, "$CACHE_PREFIX${component.id}.zip")
        val copied = runCatching {
            context.assets.open(component.assetPath).use { input ->
                target.outputStream().use { out -> input.copyTo(out) }
            }
        }
        if (copied.isFailure) {
            target.delete()
            val cause = copied.exceptionOrNull()
            return null to "读取 assets/${component.assetPath} 失败：${cause?.javaClass?.simpleName}: ${cause?.message}"
        }
        val invalid = ModuleRepository.validateZip(target)
        if (invalid != null) {
            target.delete()
            return null to "内置包校验失败：$invalid"
        }
        if (target.length() != component.size) {
            val actual = target.length()
            target.delete()
            return null to "内置包大小不符：期望 ${component.size} B，实际 $actual B（assets 被替换？）"
        }
        val digest = runCatching {
            java.security.MessageDigest.getInstance("SHA-256")
                .digest(target.readBytes())
                .joinToString("") { "%02x".format(it) }
        }.getOrDefault("")
        if (!digest.equals(component.sha256, ignoreCase = true)) {
            target.delete()
            return null to "内置包 sha256 不符：期望 ${component.sha256}，实际 $digest（assets 被替换？）"
        }
        return target to null
    }

    /**
     * 安装一个内置组件（**必须在后台线程调用**：内部会起 apd 子进程，
     * `ModuleRepository.install` 的单次超时是 300 s）。
     *
     * 步骤：assets → cache（校验）→ `apd module install` →（Mountify）注入并回读。
     */
    fun install(context: Context, superKey: String, component: Component): Outcome {
        val steps = mutableListOf<String>()
        if (superKey.isBlank()) {
            return Outcome(
                ok = false,
                component = component,
                message = "Root 密钥不可用：请到「设置 → Root 密钥」重新生成",
                steps = listOf("未开始：缺少 Root 密钥"),
            )
        }
        val (zip, stageError) = stage(context, component)
        if (zip == null) {
            steps += "复制内置包到缓存：失败"
            AppLog.error(TAG, "内置组件 ${component.id} 复制失败：$stageError")
            return Outcome(false, component, stageError ?: "内置包准备失败", steps)
        }
        steps += "复制内置包到缓存并校验 sha256：${component.sha256.take(16)}…（${Capabilities.formatBytes(zip.length())}）"
        AppLog.info(TAG, "内置组件 ${component.id} 已就绪：${zip.absolutePath}")

        val result = ModuleRepository.install(context, superKey, zip)
        steps += "apd module install：exit=${result.exitCode}"
        if (!result.ok) {
            // 失败保留缓存包，方便用户重试时看清原因（同 ModulesPage.installFromUri 的取舍）
            AppLog.error(TAG, "内置组件 ${component.id} 安装失败：${result.message}")
            return Outcome(
                ok = false,
                component = component,
                message = result.message,
                steps = steps,
                installExitCode = result.exitCode,
                installMessage = result.message,
            )
        }
        steps += "安装完成：${result.message}"
        zip.delete()

        if (!component.injectMountDevice) {
            return Outcome(
                ok = true,
                component = component,
                message = result.message,
                steps = steps,
                installExitCode = result.exitCode,
                installMessage = result.message,
            )
        }

        val injection = injectMountDevice(context, superKey)
        steps += "注入 ${MOUNT_DEVICE_NAME_KEY}=\"$MOUNT_DEVICE_NAME_VALUE\"：${injection.detail}"
        return Outcome(
            ok = injection.verified,
            component = component,
            message = if (injection.verified) {
                "${result.message}；已注入 ${MOUNT_DEVICE_NAME_KEY}=\"$MOUNT_DEVICE_NAME_VALUE\" 并回读确认"
            } else {
                "${result.message}；但注入未生效：${injection.detail}"
            },
            steps = steps,
            installExitCode = result.exitCode,
            installMessage = result.message,
            injection = injection,
        )
    }

    /**
     * 把 `/data/adb/mountify/config.sh` 里的 `MOUNT_DEVICE_NAME` 改成 `"APatch"`，
     * **并回读确认**（ARCHIVE §6 的 B 步明确要求「注入并回读验证」）。
     *
     * 全部通过 `rootExec` 调 busybox 完成，argv 数组、不经 shell：
     * `busybox sed -i 's|^MOUNT_DEVICE_NAME=.*$|MOUNT_DEVICE_NAME="APatch"|' <file>`，
     * 随后 `busybox cat <file>` 读回。
     */
    fun injectMountDevice(context: Context, superKey: String): Injection {
        val expr = "s|^$MOUNT_DEVICE_NAME_KEY=.*$|$MOUNT_DEVICE_NAME_KEY=\"$MOUNT_DEVICE_NAME_VALUE\"|"
        val write = ApdClient.rootExec(
            context = context,
            superKey = superKey,
            command = listOf(BUSYBOX, "sed", "-i", expr, MOUNTIFY_CONFIG),
            timeoutSec = 30,
        )
        if (!write.ok) {
            AppLog.error(TAG, "注入 $MOUNT_DEVICE_NAME_KEY 失败：${write.describe()}")
            return Injection(
                ok = false,
                verified = false,
                wrote = false,
                line = "",
                detail = "sed 失败（${write.describe()}）${write.stderr.take(200)}",
            )
        }
        val read = ApdClient.rootExec(
            context = context,
            superKey = superKey,
            command = listOf(BUSYBOX, "cat", MOUNTIFY_CONFIG),
            timeoutSec = 30,
        )
        if (!read.ok) {
            AppLog.error(TAG, "回读 $MOUNTIFY_CONFIG 失败：${read.describe()}")
            return Injection(
                ok = false,
                verified = false,
                wrote = true,
                line = "",
                detail = "写入成功但回读失败（${read.describe()}）${read.stderr.take(200)}",
            )
        }
        val line = read.stdout.lineSequence()
            .map { it.trim() }
            .firstOrNull { it.startsWith("$MOUNT_DEVICE_NAME_KEY=") }
            .orEmpty()
        val expected = "$MOUNT_DEVICE_NAME_KEY=\"$MOUNT_DEVICE_NAME_VALUE\""
        val verified = line == expected
        if (verified) {
            AppLog.info(TAG, "已注入并回读确认：$line")
        } else {
            AppLog.error(TAG, "注入未生效：回读到「${line.ifBlank { "<空>" }}」，期望「$expected」")
        }
        return Injection(
            ok = verified,
            verified = verified,
            wrote = true,
            line = line,
            detail = if (verified) "回读确认：$line" else "回读到「${line.ifBlank { "<空>" }}」，期望「$expected」",
        )
    }
}
