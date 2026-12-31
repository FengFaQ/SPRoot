package com.sproot.manager.core

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class BootReceiver : BroadcastReceiver() {

    companion object {
        const val BOOT_BUDGET_MS = 35_000L
    }

    override fun onReceive(context: Context, intent: Intent) {
        runCatching {
            if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
            val pending = goAsync()
            val done = CountDownLatch(1)
            val finished = AtomicBoolean(false)
            Thread {
                try {
                    runCatching { DaemonBootstrap.ensure(context, "boot_completed", startAttempts = 6) }
                        .onFailure { AppLog.warn("Boot", "开机自引导失败：${it.message}") }
                } finally {
                    finished.set(true)
                    done.countDown()
                }
            }.apply { isDaemon = false }.start()
            Thread {
                val inTime = done.await(BOOT_BUDGET_MS, TimeUnit.MILLISECONDS)
                if (!inTime && !finished.get()) {
                    AppLog.warn("Boot", "开机自引导超过 ${BOOT_BUDGET_MS}ms 预算，先放行广播（下次启动重试）")
                }
                runCatching { pending.finish() }
            }.apply { isDaemon = true }.start()
        }.onFailure {
            AppLog.error("Boot", "onReceive 异常（已吞掉，不闪退）：${it.message}", it)
        }
    }
}
