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
                "当前密钥与刷入镜像内嵌的密钥不一致（密钥可能因重装 App、清除数据、" +
                    "「重新生成」或旧格式迁移被重置；镜像修补于 $patchedAt）。\n" +
                    "解决：直接到「修补」页点「开始修补」重新修补 boot.img 并刷入" +
                    "（会用当前密钥），刷入重启后 root 即可恢复。"
            Verdict.MATCH ->
                "当前密钥与修补记录一致（修补于 $patchedAt），但内核未接受提权。\n" +
                    "请核对实际刷入的镜像 sha256 是否等于修补页显示的产物 sha256" +
                    "（可能刷入了旧产物或刷写失败）；若多次重刷仍失败，" +
                    "请在设置页导出日志并反馈（需要进一步定位内核 hook 路径）。"
            Verdict.NO_RECORD ->
                "提权被内核拒绝（当前密钥与内核不匹配），且本机没有可对账的修补记录，" +
                    "无法自动判断原因。请依次排查：\n" +
                    "① 核对刷入的镜像 sha256 是否等于修补页显示的产物 sha256；\n" +
                    "② 不一致则重新修补并刷入；一致仍失败，请导出日志并反馈。"
            Verdict.DEPLOYED_KEY_STALE ->
                "已部署的 AP key 文件与当前 App 密钥不一致（deploy 之后密钥被更换过）。\n" +
                    "解决：到「设置 → AP 部署」重新部署 AP（deploy 会写入当前密钥），" +
                    "然后重试。"
        }
    }
}
