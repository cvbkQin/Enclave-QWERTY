package cn.enclavekb.enclave.ime

/**
 * App 的双拼练习页和键盘之间的约定（07-4，iOS DoublePinyinPracticeLink）：练习框的 EditorInfo.privateImeOptions 写这个标记，
 * 键盘看到自己 App 的包名加这个标记，就知道是练习框，字母原样上屏（见 KeyboardModel.practiceActive）。
 * iOS 的键盘扩展和 App 不在一个进程、看不到对方的输入框，所以要 App 每几秒写一个「到这个时间为止」；安卓的输入框直接告诉键盘它是谁，
 * 包名系统核对过，别的 App 冒充不了，不用这一套。
 */
object DoublePinyinPracticeLink {
    const val MARKER = "cn.enclavekb.enclave.doublePinyinPractice"
}
