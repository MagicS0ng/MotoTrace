package com.mototrace.app.compat

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings

data class RomGuide(
    val romName: String,
    val tip: String
)

/**
 * Mitigates aggressive OEM background process killers across Chinese & global custom Android ROMs:
 * Samsung One UI, Xiaomi HyperOS/MIUI, vivo OriginOS, OPPO/OnePlus ColorOS, Honor MagicOS / Huawei.
 */
object RomKeepAliveHelper {

    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return true
        return pm.isIgnoringBatteryOptimizations(context.packageName)
    }

    @SuppressLint("BatteryLife")
    fun requestIgnoreBatteryOptimizations(context: Context) {
        try {
            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:${context.packageName}")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (_: Exception) {
            openAppSettings(context)
        }
    }

    fun openAppSettings(context: Context) {
        try {
            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.fromParts("package", context.packageName, null)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (_: Exception) {
            // Ignore on restricted head-units without standard Settings app
        }
    }

    fun detectRomGuide(): RomGuide {
        val brand = "${Build.MANUFACTURER} ${Build.BRAND}".lowercase()
        return when {
            "samsung" in brand -> RomGuide(
                romName = "Samsung One UI",
                tip = "请在「应用信息 → 电池」中选择「不受限制」，并避免将 MotoTrace 放入深度休眠应用列表。"
            )
            "xiaomi" in brand || "redmi" in brand || "poco" in brand -> RomGuide(
                romName = "小米 HyperOS / MIUI",
                tip = "请在「应用详情 → 省电策略」中设为「无限制」，并在最近任务卡片下拉加锁防止清后台。"
            )
            "vivo" in brand || "iqoo" in brand -> RomGuide(
                romName = "vivo OriginOS",
                tip = "请在「应用详情 → 耗电管理」中开启「允许后台高耗电」，并在多任务界面锁定应用。"
            )
            "oppo" in brand || "oneplus" in brand || "realme" in brand -> RomGuide(
                romName = "ColorOS / Realme UI",
                tip = "请在「耗电管理」中允许「完全后台行为」与「自启动」，锁屏骑行不断点。"
            )
            "honor" in brand || "huawei" in brand -> RomGuide(
                romName = "MagicOS / HarmonyOS",
                tip = "请在「应用启动管理」中关闭自动管理，手动勾选允许「后台活动」。"
            )
            else -> RomGuide(
                romName = "Android ${Build.VERSION.RELEASE}",
                tip = "建议将电池优化设为「无限制」，确保息屏导航几小时内旁听定位不中断。"
            )
        }
    }
}
