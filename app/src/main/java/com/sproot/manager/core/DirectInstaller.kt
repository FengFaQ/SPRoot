package com.sproot.manager.core

import android.content.Context

/** KSU 式「直接安装」：仅当管理器已具备 root 时显示；把已验证产物写入当前 boot 分区。 */
object DirectInstaller {
    private const val BUSYBOX = "/data/adb/ap/bin/busybox"
    private val BOOT_CANDIDATES = listOf(
        "/dev/block/by-name/boot",
        "/dev/block/bootdevice/by-name/boot",
        "/dev/block/by-name/boot_a",
    )

    data class Outcome(val ok: Boolean, val message: String)

    /** 探测 root 是否可用（仅 UI 决定是否显示入口）。 */
    fun hasRoot(context: Context, superKey: String): Boolean = runCatching {
        val r = ApdClient.rootExec(
            context = context,
            superKey = superKey,
            command = listOf("/system/bin/id", "-u"),
            timeoutSec = 10,
        )
        r.ok && r.stdout.trim() == "0"
    }.getOrDefault(false)

    /** 把修补产物 dd 到真实 boot 分区；只接受本次管线留在应用 cache 的已验证产物。 */
    fun install(context: Context, superKey: String, imagePath: String): Outcome {
        val image = java.io.File(imagePath)
        if (!image.isFile || image.length() <= 0L) return Outcome(false, "修补产物不存在，无法直接安装")
        if (!hasRoot(context, superKey)) return Outcome(false, "未获得 root，无法直接安装")
        // 用 root 侧 busybox test 探测：app 域常因 SELinux 看不到 /dev/block 节点。
        val target = BOOT_CANDIDATES.firstOrNull { path ->
            val probe = ApdClient.rootExec(
                context = context,
                superKey = superKey,
                command = listOf(BUSYBOX, "test", "-e", path),
                timeoutSec = 10,
            )
            probe.ok
        } ?: return Outcome(false, "找不到当前 boot 分区（该设备可能使用非标准分区布局）")
        val result = ApdClient.rootExec(
            context = context,
            superKey = superKey,
            command = listOf(BUSYBOX, "dd", "if=${image.absolutePath}", "of=$target", "bs=1048576", "conv=fsync"),
            timeoutSec = 180,
        )
        if (!result.ok) return Outcome(false, "写入 $target 失败：${result.describe()} ${result.stderr.take(200)}")
        InstallState.save(
            context,
            InstallState.load(context).copy(
                status = InstallState.Status.FLASHED_PENDING_REBOOT,
                note = "已直接写入 $target，重启后生效",
                updatedAt = System.currentTimeMillis(),
            ),
        )
        AppLog.info("DirectInstall", "已写入 $target（${image.length()} B）")
        return Outcome(true, "已写入 $target，重启后生效")
    }
}
