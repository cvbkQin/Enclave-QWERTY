package cn.enclavekb.enclave.ime

/**
 * 键盘按键 → librime 用的 X11 键码（和 iOS 的 Keyboard/RimeEngine.swift 一样）。
 * 不是 Android 的 KeyEvent 键码：librime 只认 X11 的 keysym。
 */
object X11Keys {
    const val BACKSPACE = 0xff08
    const val RETURN = 0xff0d
    const val ESCAPE = 0xff1b
    const val SPACE = 0x20

    /** 字母 a–z 是 0x61–0x7a，A–Z 是 0x41–0x5a（就是 ASCII 码）；其他字符不送引擎，返回 null。 */
    fun letter(c: Char): Int? = when (c) {
        in 'a'..'z', in 'A'..'Z' -> c.code
        else -> null
    }
}
