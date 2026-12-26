package cn.enclavekb.enclave

import android.content.res.Resources

/**
 * 是不是中国大陆：安卓没有 iOS 的商店地区（Storefront.isMainlandChina），用手机的系统地区代替（国家是 CN）。
 * 看系统的地区，不看 App 内语言：在日本把 App 换成中文，不算大陆。
 * 用在：整句模型的默认下载线路、常用 API 地址列不列海外线路、问答联网的默认档（大陆默认禁止）。
 */
object Region {
    val isMainland: Boolean
        get() = Resources.getSystem().configuration.locales[0]?.country.equals("CN", ignoreCase = true)
}
