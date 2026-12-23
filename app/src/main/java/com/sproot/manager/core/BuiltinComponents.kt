package com.sproot.manager.core

import android.content.Context

object BuiltinComponents {
    private const val TAG = "Builtin"

    const val ASSET_DIR = "builtin"

    const val MOUNT_DEVICE_NAME_KEY = "MOUNT_DEVICE_NAME"

    const val MOUNT_DEVICE_NAME_VALUE = "APatch"

    private const val BUSYBOX = "/data/adb/ap/bin/busybox"

    const val MOUNTIFY_CONFIG = "/data/adb/mountify/config.sh"

    private const val CACHE_PREFIX = "builtin-"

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

    data class Injection(
        val ok: Boolean,
        val verified: Boolean,
        val wrote: Boolean,
        val line: String,
        val detail: String,
    )

    data class Outcome(
        val ok: Boolean,
        val component: Component,
        val message: String,
        val steps: List<String>,
        val installExitCode: Int = 0,
        val installMessage: String = "",
        val injection: Injection? = null,
    )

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
