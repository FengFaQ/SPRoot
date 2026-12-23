package com.sproot.manager

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import com.sproot.manager.ui.AppRoot

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        runCatching {
        setContent {
            AppRoot(modifier = Modifier.fillMaxSize())
        }
        }.onFailure { error ->
            com.sproot.manager.core.AppLog.error("Activity", "首屏 setContent 失败（兜底 UI）", error)
            runCatching {
                android.widget.TextView(this).apply {
                    text = "SPRoot 首屏加载失败\n\n${error.javaClass.simpleName}: ${error.message}\n\n" +
                        "崩溃报告已写入 filesDir/crash/，请反馈日志。"
                    setPadding(48, 96, 48, 48)
                    setTextSize(16f)
                }.also { setContentView(it) }
            }.onFailure {
                throw error
            }
        }
        if (android.os.Build.VERSION.SDK_INT <= android.os.Build.VERSION_CODES.P &&
            checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(android.Manifest.permission.WRITE_EXTERNAL_STORAGE), 1001)
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<String>,
        grantResults: IntArray,
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 1001) {
            val granted = grantResults.isNotEmpty() &&
                grantResults[0] == android.content.pm.PackageManager.PERMISSION_GRANTED
            com.sproot.manager.core.AppLog.info(
                "Activity",
                "WRITE_EXTERNAL_STORAGE 授权结果：${if (granted) "已授予" else "被拒绝（导出时将引导去设置）"}",
            )
        }
    }
}
