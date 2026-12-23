package com.sproot.manager.core

import android.content.Context

object KeyMatch {

    enum class Verdict {
        MATCH,
        APP_KEY_CHANGED,
        NO_RECORD,
        DEPLOYED_KEY_STALE,
    }

    fun currentFingerprint(context: Context): String? =
        runCatching { SecretStore.get(context).readRootKey() }.getOrNull()
            ?.let { SecretStore.fingerprintOf(it) }

    fun patchedFingerprint(context: Context): String? =
        InstallState.load(context).keyFingerprint

    fun deployedFingerprint(context: Context): String? {
        val result = runCatching { ApdClient.versionProbe(context) }.getOrNull() ?: return null
        if (!result.ok) return null
        return MiniJson.string(result.stdout, "key_prefix_sha256")
            ?.takeIf { it.isNotBlank() && it != "null" }
    }

    fun check(context: Context): Verdict {
        val patched = patchedFingerprint(context)
        val current = currentFingerprint(context)
        if (patched == null || current == null) return Verdict.NO_RECORD
        return if (patched == current) Verdict.MATCH else Verdict.APP_KEY_CHANGED
    }

    fun escalationExplanation(context: Context): String {
        val patchedAt = InstallState.load(context).updatedAtText
        return when (check(context)) {
            Verdict.APP_KEY_CHANGED ->
                "刷入的镜像不是用当前管理器认证方式修补的（旧版本的随机密钥镜像，或管理器被卸载重装后 UID 变化；修补记录：$patchedAt）。\n" +
                    "解决：到「修补」页重新修补 boot.img 并刷入，重启后生效。"
            Verdict.MATCH ->
                "修补记录与当前管理器一致（修补于 $patchedAt），但内核未接受管理器提权。\n" +
                    "请核对实际刷入的镜像 sha256 是否等于修补页显示的产物 sha256" +
                    "（可能刷入了旧产物或刷写失败）；若多次重刷仍失败，" +
                    "请在设置页导出日志并反馈。"
            Verdict.NO_RECORD ->
                "内核拒绝了管理器提权，且本机没有可对账的修补记录，无法自动判断原因。请依次排查：\n" +
                    "① 核对刷入的镜像 sha256 是否等于修补页显示的产物 sha256；\n" +
                    "② 不一致则重新修补并刷入；一致仍失败，请导出日志并反馈。"
            Verdict.DEPLOYED_KEY_STALE ->
                "已部署的守护与当前管理器不一致。\n" +
                    "解决：到「设置」卸载 SPRoot，再重新打开管理器自动配置，然后重试。"
        }
    }
}
