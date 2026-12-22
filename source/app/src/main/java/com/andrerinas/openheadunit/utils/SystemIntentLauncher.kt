package com.andrerinas.openheadunit.utils

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.widget.Toast
import com.andrerinas.openheadunit.R

/**
 * 打开系统设置页的统一入口（连接设置页、启动门禁共用）。
 *
 * <p>三级回退：目标设置页 → 系统设置首页 → Toast 提示用户手动找。任何一级抛异常都
 * 不会向上传播 —— 这里只是「带路」，带不到路也不该让应用崩。
 */
object SystemIntentLauncher {

    fun open(context: Context, intent: Intent) {
        runCatching { context.startActivity(launchable(context, intent)) }.onFailure {
            // 全限定：同包里还有一个 com.andrerinas.openheadunit.utils.Settings，写了 import 会歧义。
            runCatching {
                context.startActivity(launchable(context, Intent(android.provider.Settings.ACTION_SETTINGS)))
            }.onFailure {
                Toast.makeText(context, R.string.setup_open_settings_manually, Toast.LENGTH_LONG).show()
            }
        }
    }

    /** Activity 上下文按原样启动；其它上下文（Service 等）必须补 NEW_TASK，否则直接抛异常。 */
    private fun launchable(context: Context, intent: Intent): Intent =
        if (context is Activity) intent else intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}
