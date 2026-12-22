package com.sproot.manager.ui.util

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast

/**
 * 复制纯文本到剪贴板并给出 Toast 回执。
 *
 * 必须在主线程调用：`Toast.makeText(...).show()` 在未调用 `Looper.prepare()`
 * 的后台线程上会抛 `Can't toast on a thread that has not called Looper.prepare()`。
 * 页面里所有调用点都在点击回调里，天然在主线程；后台线程要做回执时请自行
 * `Handler(Looper.getMainLooper()).post { ... }`。
 */
fun Context.copyToClipboard(label: String, text: String) {
    val manager = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    manager.setPrimaryClip(ClipData.newPlainText(label, text))
    Toast.makeText(this, "已复制$label", Toast.LENGTH_SHORT).show()
}

/**
 * 脱敏展示密钥：短串全打点，长串只留前 4 与后 4。
 *
 * SPRoot 的 Root 密钥固定 47 字符，脱敏后长度不变，切换「显示/隐藏」时
 * 不会引起布局跳动。
 */
fun maskSecret(raw: String): String {
    if (raw.length <= 12) return "•".repeat(raw.length)
    return raw.take(4) + "•".repeat(raw.length - 8) + raw.takeLast(4)
}
