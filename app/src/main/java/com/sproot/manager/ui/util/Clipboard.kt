package com.sproot.manager.ui.util

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast

fun Context.copyToClipboard(label: String, text: String) {
    val manager = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    manager.setPrimaryClip(ClipData.newPlainText(label, text))
    Toast.makeText(this, "已复制$label", Toast.LENGTH_SHORT).show()
}

fun maskSecret(raw: String): String {
    if (raw.length <= 12) return "•".repeat(raw.length)
    return raw.take(4) + "•".repeat(raw.length - 8) + raw.takeLast(4)
}
