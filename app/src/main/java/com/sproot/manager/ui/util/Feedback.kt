package com.sproot.manager.ui.util

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.Toast

private val MAIN = Handler(Looper.getMainLooper())

fun showToast(context: Context, message: String) {
    val appContext = context.applicationContext
    MAIN.post {
        runCatching { Toast.makeText(appContext, message, Toast.LENGTH_LONG).show() }
    }
}
