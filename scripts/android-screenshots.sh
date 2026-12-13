#!/usr/bin/env bash
# 安卓主 App 每一页的截图（07-6，PR 附图用）：浅色、深色各一张。在 CI 的模拟器上跑（android.yml），也可以连着手机或模拟器在本地跑。
# 用法（在 android/ 下）：bash ../scripts/android-screenshots.sh [输出目录]
# 靠 MainActivity 的 enclave.route / enclave.tab 直接打开某一页；深浅色用系统的夜间模式切（App 默认跟随系统）。
# 截图编号号段（12-08 协调者定，AGENTS.md 第 1 节同一张表）：新加的截图只用自己的号段，免得撞号。
#   80 以前：已有的，不再改号
#   07-10：81–109    07-11：110–129   07-6：130–149   07-8：150–169
#   07-9：170–189    07-4：190–209    07 自己：210 以后
set -uo pipefail

OUT="${1:-../android-screenshots}"
PKG=cn.enclavekb.enclave.dev
ACT="$PKG/cn.enclavekb.enclave.MainActivity"
mkdir -p "$OUT"

apk=$(ls app/build/outputs/apk/debug/*.apk | head -1)
adb install -r -g "$apk" >/dev/null
# 模拟器默认英文；截中文界面（API 33 起可以单独给 App 设语言）。
adb shell cmd locale set-app-locales "$PKG" --locales zh-CN >/dev/null 2>&1 || true

shot() { # 名字 am start 的附加参数…
  local name=$1; shift
  adb shell am start -W -S -n "$ACT" "$@" >/dev/null
  sleep 3
  adb exec-out screencap -p > "$OUT/$name.png"
}

for mode in light dark; do
  if [ "$mode" = dark ]; then adb shell cmd uimode night yes; else adb shell cmd uimode night no; fi
  sleep 2
  # 先截启用引导（第一次打开、输入法没启用时进的就是这一页）。
  shot "$mode-01-setup" --es enclave.route Setup
  shot "$mode-02-home" --es enclave.tab HOME
  shot "$mode-03-keyboard" --es enclave.tab KEYBOARD
  shot "$mode-04-settings" --es enclave.tab SETTINGS
  n=5
  for route in Dicts GameDicts Words Phrases Clipboard ClipboardConsent Fuzzy Voice Backup Language Diagnostics Feedback About Licenses TestTools; do
    shot "$mode-$(printf %02d $n)-$(echo "$route" | tr 'A-Z' 'a-z')" --es enclave.route "$route"
    n=$((n + 1))
  done
  # 游戏词库页：往下滑以后搜索框和分类停在顶上；搜索「三国」出「有词库」「只收了游戏名」两组。
  adb shell am start -W -S -n "$ACT" --es enclave.route GameDicts >/dev/null
  sleep 3
  read -r w h < <(adb shell wm size | sed -n 's/.*: *\([0-9]*\)x\([0-9]*\).*/\1 \2/p' | tail -1)
  adb shell input swipe $((w / 2)) $((h * 3 / 4)) $((w / 2)) $((h / 4)) 400
  sleep 2
  adb exec-out screencap -p > "$OUT/$mode-$(printf %02d $n)-gamedicts-scrolled.png"
  n=$((n + 1))
  shot "$mode-$(printf %02d $n)-gamedicts-search" --es enclave.route GameDicts --es enclave.query 三国
  # 07-8：接口和提示词、历史两个标签，接口配置页、最近 20 次。
  # 先清掉「最近 20 次」：浅色那轮后面首页摘要（103）放的示例记录会留到深色这轮（02 复查 #258），30、34 要拍没有记录的样子。
  shot "$mode-30-ai" --es enclave.tab AI --es enclave.demoRecent clear
  shot "$mode-31-history" --es enclave.tab HISTORY
  shot "$mode-32-ai-api" --es enclave.route AiApi
  shot "$mode-33-ai-answer-api" --es enclave.route AiAnswerApi
  shot "$mode-34-ai-recent" --es enclave.route AiRecent --es enclave.demoRecent clear
  # 07-8 第二轮：新建配置、常用 API 地址、历史记录设置；再放一个示例配置和几条历史（debug 包才认 enclave.demoAi），
  # 截「接口页配好一个配置」「历史页有记录」。
  shot "$mode-35-ai-editor-new" --es enclave.route AiEditorNew
  shot "$mode-36-ai-common-urls" --es enclave.route AiCommonUrls
  shot "$mode-37-ai-history-settings" --es enclave.route AiHistorySettings
  # 07-10：首次设置第 3 步「选择服务商」（还没有接口配置时才是这一屏，所以放在 38 放示例接口之前，深色那轮已经有了，只拍浅色）。
  [ "$mode" = light ] && shot "$mode-93-setup-ai-step-provider" --es enclave.route Setup --es enclave.demoSetup done --es enclave.privacy agree
  shot "$mode-38-ai-api-configured" --es enclave.route AiApi --ez enclave.demoAi true
  shot "$mode-39-history-records" --es enclave.tab HISTORY --ez enclave.demoAi true
  shot "$mode-40-ai-configured" --es enclave.tab AI --ez enclave.demoAi true
  # 07-8（02 复查 #252）：「最近 20 次」有记录时两行（「12 次成功 · 平均 1.6 秒」）、右边最近 12 次的小柱；最近 20 次那页（照 iOS：统计卡、20 根大柱、按天分组；没记录的样子是 34）成功、慢、失败、联网、测试连接都有。
  # 截完清掉记录，别带到深色那轮的 30、34。
  shot "$mode-156-ai-recent-records" --es enclave.tab AI --ez enclave.demoAi true --es enclave.demoRecent mixed
  shot "$mode-157-ai-recent-list" --es enclave.route AiRecent --es enclave.demoRecent mixed
  # 往下滑两次：按天分组的后半、最下面的说明和「清空记录」。
  for part in 160-ai-recent-list-scrolled 161-ai-recent-list-bottom; do
    adb shell input swipe $((w / 2)) $((h * 3 / 4)) $((w / 2)) $((h / 4)) 400
    sleep 2
    adb exec-out screencap -p > "$OUT/$mode-$part.png"
  done
  adb shell am start -W -S -n "$ACT" --es enclave.demoRecent clear >/dev/null
  sleep 2
  # 07-6 双拼：选上双拼后的键盘页，「双拼方案」页（小鹤 + 固定提示，往下滑两次看零声母和也认全拼；自然码 + 跟着按键变；
  # 提示关 + 也认全拼开）。debug 包才认 enclave.settings；截完换回全拼，别带到下一轮。
  shot "$mode-41-keyboard-double" --es enclave.tab KEYBOARD --es enclave.settings doublePinyin=flypy,doublePinyinHintMode=fixed
  shot "$mode-42-doublepinyin" --es enclave.route DoublePinyin
  for part in 43-doublepinyin-scrolled 44-doublepinyin-bottom; do
    adb shell input swipe $((w / 2)) $((h * 3 / 4)) $((w / 2)) $((h / 4)) 400
    sleep 2
    adb exec-out screencap -p > "$OUT/$mode-$part.png"
  done
  shot "$mode-45-doublepinyin-dynamic" --es enclave.route DoublePinyin --es enclave.settings doublePinyin=ziranma,doublePinyinHintMode=dynamic
  shot "$mode-46-doublepinyin-off" --es enclave.route DoublePinyin --es enclave.settings doublePinyinHintMode=off,doublePinyinMixFull=true
  adb shell am start -W -S -n "$ACT" --es enclave.settings doublePinyin=,doublePinyinHintMode=,doublePinyinMixFull= >/dev/null
  sleep 2
  # 07-8：App 已经开着（停在「设置 › 语言」）时从键盘点「去配置」：不重开 App，也要跳到 AI › 接口 › 润色接口页（照 iOS enclave://api）。
  # 和键盘发的一样带 NEW_TASK | CLEAR_TOP | SINGLE_TOP（0x34000000），不加 -S，请求交给 onNewIntent。
  shot "$mode-47-app-open-on-language" --es enclave.tab SETTINGS --es enclave.route Language
  adb shell am start -W -n "$ACT" -f 0x34000000 --es enclave.route AiApi --es enclave.tab AI >/dev/null
  sleep 3
  adb exec-out screencap -p > "$OUT/$mode-48-ai-api-from-keyboard.png"
  # 返回回到「接口和提示词」；再点底部「设置」，还停在「语言」（每个标签各记各的，iOS 一样）。
  adb shell input keyevent KEYCODE_BACK
  sleep 2
  adb exec-out screencap -p > "$OUT/$mode-48b-back-to-ai-tab.png"
  adb shell input tap $((w * 9 / 10)) $((h - 50))
  sleep 2
  adb exec-out screencap -p > "$OUT/$mode-48c-settings-tab-still-language.png"
  # 07-11：常用词、常用语放几条示例（debug 包才认 enclave.demoWords），截列表和编辑页；备份的导出面板（带示例 Key，可以开「同时带上接口 Key」）。
  shot "$mode-49-words-demo" --es enclave.route Words --ez enclave.demoWords true
  shot "$mode-50-words-edit" --es enclave.route WordsEdit --ez enclave.demoWords true
  shot "$mode-51-phrases-demo" --es enclave.route Phrases --ez enclave.demoWords true
  shot "$mode-52-phrases-edit" --es enclave.route PhrasesEdit --ez enclave.demoWords true
  shot "$mode-53-backup" --es enclave.route Backup --ez enclave.demoAi true
  shot "$mode-54-backup-export" --es enclave.route BackupExport --ez enclave.demoAi true
  # 07-4（编号接在 07-11 的 49–54 后面）：键盘 › 按键判定，放一份假的手指习惯（debug 包才认 enclave.demoTouch）；全键盘、九宫格各一张，截完换回全键盘。
  shot "$mode-55-touch" --es enclave.route TouchCalibration --ez enclave.demoTouch true
  shot "$mode-56-touch-nine" --es enclave.route TouchCalibration --es enclave.settings keyboardLayout=nineKey
  adb shell am start -W -S -n "$ACT" --es enclave.settings keyboardLayout= >/dev/null
  # 07-10（编号 81–105：70–76 和 07-11 撞号，02 复查 07-10 后重排；102–105 是复查 #224 后重拍、补拍的）：
  # 隐私说明（顶上、滚到底、点「不同意」后的提示框）、设置 › 隐私（同意、没同意）、政策全文、首次设置（没同意时两步）、关于；
  # enclave.demoSetup done 让首次设置前两步算做完（CI 里 ime set 以后系统不一定认），再拍首页摘要、第 3 步、一切就绪；
  # 最后设置页上下半截、反馈页下半截和「收到了，谢谢」。截完同意情况换回「仅基础功能」。
  swipe_up() { adb shell input swipe $((w / 2)) $((h * 3 / 4)) $((w / 2)) $((h / 4)) 400; sleep 2; }
  shot "$mode-81-privacy-welcome" --es enclave.route PrivacyWelcome
  # 底部按钮区固定不动：从内容区中间往上滑（1/2 → 1/8），拍到第三条「无第三方中转」（02 复查 #224）。
  adb shell input swipe $((w / 2)) $((h / 2)) $((w / 2)) $((h / 8)) 400; sleep 2
  adb exec-out screencap -p > "$OUT/$mode-102-privacy-welcome-bottom.png"
  shot "$mode-83-privacy-basic-ask" --es enclave.route PrivacyWelcome --ez enclave.demoAskBasic true
  shot "$mode-84-privacy" --es enclave.route Privacy --es enclave.privacy agree
  shot "$mode-85-privacy-policy" --es enclave.route PrivacyPolicy
  shot "$mode-86-privacy-not-agreed" --es enclave.route Privacy --es enclave.privacy basic
  shot "$mode-87-setup-basic" --es enclave.route SetupGuide
  shot "$mode-88-setup-step2" --es enclave.route SetupGuide --es enclave.demoSetup enabled
  shot "$mode-89-about" --es enclave.route About
  # 没同意（只用基础打字）：两步做完就是首页摘要、一切就绪（只有试打框）。
  shot "$mode-90-home-basic" --es enclave.tab HOME --es enclave.demoSetup done --es enclave.privacy basic
  shot "$mode-91-setup-done-basic" --es enclave.route Setup --es enclave.demoSetup done
  # 同意了：第 3 步「选择服务商」（只有浅色：深色前面已经放了示例接口）、「测试连接」，测通以后首页摘要、一切就绪（带试试润色）。
  shot "$mode-92-setup-ai-step-test" --es enclave.route Setup --es enclave.demoSetup done --ez enclave.demoAi true --es enclave.privacy agree-untested
  shot "$mode-103-home-summary" --es enclave.tab HOME --es enclave.demoSetup done --ez enclave.demoAi true --es enclave.privacy agree-tested
  # 首页摘要滑到底：四格和语音那张通栏卡。
  adb shell input swipe $((w / 2)) $((h / 2)) $((w / 2)) $((h / 8)) 400; sleep 2
  adb exec-out screencap -p > "$OUT/$mode-105-home-summary-bottom.png"
  shot "$mode-104-setup-done" --es enclave.route Setup --es enclave.demoSetup done
  shot "$mode-96-privacy-ai-sending" --es enclave.route Privacy
  shot "$mode-97-settings-agreed" --es enclave.tab SETTINGS --es enclave.demoSetup done
  swipe_up; swipe_up
  adb exec-out screencap -p > "$OUT/$mode-98-settings-bottom.png"
  shot "$mode-99-feedback" --es enclave.route Feedback
  swipe_up; swipe_up
  adb exec-out screencap -p > "$OUT/$mode-100-feedback-bottom.png"
  shot "$mode-101-feedback-sent" --es enclave.route Feedback --ez enclave.demoFeedbackSent true
  adb shell am start -W -S -n "$ACT" --es enclave.privacy basic >/dev/null
  sleep 2
  # 07-4：双拼练习首页，放一份假的练习记录（debug 包才认 enclave.demoPractice）；一组练完（debug 包才有的示例，不记）。
  # 练习中的样子要飞地键盘，在仪器测试 DoublePinyinPracticeTest 里截。
  shot "$mode-57-practice" --es enclave.route DoublePinyinPractice --ez enclave.demoPractice true
  shot "$mode-58-practice-results" --es enclave.route DoublePinyinPracticeResults
  # 词组只练会四分之一：「短句」那一行写「词组练到 60% 解锁」，没有进度条（02 复查要的）。
  shot "$mode-59-practice-locked" --es enclave.route DoublePinyinPractice --ez enclave.demoPracticeEarly true
  # 07-6（07-6 的截图从 60 起编号，免得和别的线程撞号）词库页分两层：三张卡往下滑看「扩展词库」两行；热门词库页（自动更新一组 + 四组，往下滑一次）；导入的词库页（没导入过）。
  adb shell am start -W -S -n "$ACT" --es enclave.route Dicts >/dev/null
  sleep 3
  adb shell input swipe $((w / 2)) $((h * 3 / 4)) $((w / 2)) $((h / 4)) 400
  sleep 2
  adb exec-out screencap -p > "$OUT/$mode-60-dicts-scrolled.png"
  # 再滑到底：「导入的词库」那一行（没导入时写「未导入」）和组下面的脚注（02 复查 r8 要的）。
  for _ in 1 2; do adb shell input swipe $((w / 2)) $((h * 3 / 4)) $((w / 2)) $((h / 4)) 300; sleep 1; done
  sleep 1
  adb exec-out screencap -p > "$OUT/$mode-68-dicts-bottom.png"
  shot "$mode-61-hotdicts" --es enclave.route HotDicts
  adb shell input swipe $((w / 2)) $((h * 3 / 4)) $((w / 2)) $((h / 4)) 400
  sleep 2
  adb exec-out screencap -p > "$OUT/$mode-62-hotdicts-scrolled.png"
  shot "$mode-63-importeddicts" --es enclave.route ImportedDicts
  # 07-6 键盘页小图卡：全键盘 + 双拼（卡下写「双拼 · 小鹤」），拼音显示选侧边，往下滑看「打法」一组的「，。」键和拼音显示卡；
  # 再截选九宫格的样子。截完换回默认。
  shot "$mode-64-keyboard-cards" --es enclave.tab KEYBOARD --es enclave.settings doublePinyin=flypy,pinyinDisplay=side
  adb shell input swipe $((w / 2)) $((h * 3 / 4)) $((w / 2)) $((h / 3)) 400
  sleep 2
  adb exec-out screencap -p > "$OUT/$mode-65-keyboard-cards-scrolled.png"
  shot "$mode-66-keyboard-nine" --es enclave.tab KEYBOARD --es enclave.settings keyboardLayout=nineKey,doublePinyin=,pinyinDisplay=
  adb shell am start -W -S -n "$ACT" --es enclave.settings keyboardLayout=,doublePinyin=,pinyinDisplay= >/dev/null
  sleep 2
  # 「按键和外观」一组第一行「按键判定 ›」（07-4 的页面，入口归 07-6）和「词库和常用词」一组（02 复查 r10，编号 134、135）。
  # 快滑会甩，滑两次到不了、三次又过头；改成慢滑（不甩），每滑一次用 uiautomator 看那一行在哪，挪到离顶上 1/4 屏处再截。
  # 134：「按键判定」一行；135：「词库和常用词」一组（词库那行右边的圆点和部署状态）。
  row_top() { # 文字开头 → 写着这段字的那一行顶边的 y；找不到输出空
    adb shell rm -f /sdcard/enclave-ui.xml
    adb shell uiautomator dump /sdcard/enclave-ui.xml >/dev/null 2>&1
    adb exec-out cat /sdcard/enclave-ui.xml 2>/dev/null | tr '>' '\n' | grep -F "text=\"$1" | head -1 \
      | sed -n 's/.*bounds="\[[0-9]*,\([0-9]*\)\].*/\1/p'
  }
  scroll_row_to() { # 文字开头 目标 y：差得多就慢滑过去，最多八次，滑不动（到底了）就停
    local y last=-1 d from to
    for _ in 1 2 3 4 5 6 7 8; do
      y=$(row_top "$1")
      if [ -z "$y" ]; then d=$((h / 2)); else d=$((y - $2)); fi
      if [ "$d" -le 16 ] && [ "$d" -ge -16 ]; then return 0; fi
      if [ -n "$y" ] && [ "$y" = "$last" ]; then return 0; fi
      last=${y:-$last}
      # 从内容区里起手（底下是标签栏），手指先要动过 touch slop（mdpi 约 8）才开始滚，所以多滑 8。
      if [ "$d" -gt 0 ]; then from=$((h * 3 / 4)); to=$((from - d - 8)); [ "$to" -lt $((h / 8)) ] && to=$((h / 8))
      else from=$((h / 4)); to=$((from - d + 8)); [ "$to" -gt $((h * 3 / 4)) ] && to=$((h * 3 / 4)); fi
      adb shell input swipe $((w / 2)) "$from" $((w / 2)) "$to" 1500
      sleep 1
    done
  }
  adb shell am start -W -S -n "$ACT" --es enclave.tab KEYBOARD >/dev/null
  sleep 3
  scroll_row_to "按键判定" $((h / 4))
  sleep 1
  adb exec-out screencap -p > "$OUT/$mode-134-keyboard-keys.png"
  scroll_row_to "词库和常用词" $((h / 4))
  sleep 1
  adb exec-out screencap -p > "$OUT/$mode-135-keyboard-dicts-words.png"
  # 07（12-11，T127）：安卓独有角标（定版只用机器人的头，和标题上下居中）：
  # 217 首页摘要滑到底的语音卡片、218 键盘页「词库和常用词」一组的「语音输入」行、219 语音输入页顶部。
  adb shell am start -W -S -n "$ACT" --es enclave.tab HOME --es enclave.demoSetup done --ez enclave.demoAi true >/dev/null
  sleep 3
  adb shell input swipe $((w / 2)) $((h / 2)) $((w / 2)) $((h / 8)) 400; sleep 2
  adb exec-out screencap -p > "$OUT/$mode-217-mark-home.png"
  adb shell am start -W -S -n "$ACT" --es enclave.tab KEYBOARD >/dev/null
  sleep 3
  scroll_row_to "词库和常用词" $((h / 4))
  sleep 1
  adb exec-out screencap -p > "$OUT/$mode-218-mark-keyboard.png"
  shot "$mode-219-mark-voice" --es enclave.route Voice
  # 07 T130 语音页「识别模型」（02 12-13 定稿，design/android-对齐/识别模型/）：226 A 新装都没下、228 B 正在下 X-ASR、
  # 230 C 老用户只下了 SenseVoice、232 D 打勾的已下载；双号是顶上，单号（+1）滑到底（按钮、识别方式、署名；导入说明长，滑两次）。
  # 模型文件是 debug 包放的占位空文件，截完用 none 删掉。
  vn=226
  for state in none:new downloading:downloading sensevoice:upgrade installed:installed; do
    shot "$mode-$vn-voice-model-${state#*:}" --es enclave.route Voice --es enclave.demoVoice "${state%%:*}"
    for _ in 1 2; do adb shell input swipe $((w / 2)) $((h * 3 / 4)) $((w / 2)) $((h / 8)) 400; sleep 1; done
    sleep 1
    adb exec-out screencap -p > "$OUT/$mode-$((vn + 1))-voice-model-${state#*:}-bottom.png"
    vn=$((vn + 2))
  done
  adb shell am start -W -S -n "$ACT" --es enclave.demoVoice none >/dev/null
  sleep 2
  # 模糊拼音页滑到底：「应用并重新部署词库」按钮和状态行（02 复查 r9）。
  adb shell am start -W -S -n "$ACT" --es enclave.route Fuzzy >/dev/null
  sleep 3
  for _ in 1 2; do adb shell input swipe $((w / 2)) $((h * 3 / 4)) $((w / 2)) $((h / 4)) 300; sleep 1; done
  sleep 1
  adb exec-out screencap -p > "$OUT/$mode-133-fuzzy-bottom.png"
  # 07-6 第 16、17 条：「设置」页滑到底看「测试工具」一行（只在开发版显示，带「测试」小标签）；「语言」页往下滑看「会改哪些」。
  adb shell am start -W -S -n "$ACT" --es enclave.tab SETTINGS >/dev/null
  sleep 3
  for _ in 1 2 3; do adb shell input swipe $((w / 2)) $((h * 3 / 4)) $((w / 2)) $((h / 4)) 300; sleep 1; done
  sleep 1
  adb exec-out screencap -p > "$OUT/$mode-130-settings-bottom.png"
  adb shell am start -W -S -n "$ACT" --es enclave.route Language >/dev/null
  sleep 3
  adb shell input swipe $((w / 2)) $((h * 3 / 4)) $((w / 2)) $((h / 4)) 400
  sleep 2
  adb exec-out screencap -p > "$OUT/$mode-131-language-scrolled.png"
  # 热门词库的自动更新提示和小标签（02 定稿 design/android-对齐/词库更新标签 HD1–HD3）：debug 包认 enclave.demoDictUpdate，
  # 只在内存里放一条假的「自动更新了…」、一个「有更新」、几个「新」。136：提示收着、「刚更新」的行；137：提示展开；
  # 138、139：往下滑看「已下载」「有更新」「新」「内置」和「下载」胶囊；140：游戏词库入口的「新」（02 复查 #257 要补的，挪到半屏处再截）。
  shot "$mode-136-hotdicts-recent" --es enclave.route HotDicts --es enclave.demoDictUpdate on
  shot "$mode-137-hotdicts-recent-expanded" --es enclave.route HotDicts --es enclave.demoDictUpdate expanded
  adb shell input swipe $((w / 2)) $((h * 3 / 4)) $((w / 2)) $((h / 4)) 1500
  sleep 2
  adb exec-out screencap -p > "$OUT/$mode-138-hotdicts-badges.png"
  adb shell input swipe $((w / 2)) $((h * 3 / 4)) $((w / 2)) $((h / 4)) 1500
  sleep 2
  adb exec-out screencap -p > "$OUT/$mode-139-hotdicts-badges-more.png"
  scroll_row_to "游戏词库" $((h / 2))
  sleep 1
  adb exec-out screencap -p > "$OUT/$mode-140-hotdicts-game-new.png"
  # 07-11 第二轮（02 复查要补的，编号用 07-11 的号段 110–129）：常用词页、备份页拉到底；导入预览（示例文件）；导出面板开着 Key、两次密码不一样；恢复带 Key 的文件输密码。
  bottom() { # 名字 am start 的附加参数…：打开后往上滑两次再截
    local name=$1; shift
    adb shell am start -W -S -n "$ACT" "$@" >/dev/null
    sleep 3
    for _ in 1 2; do adb shell input swipe $((w / 2)) $((h * 3 / 4)) $((w / 2)) $((h / 4)) 300; sleep 1; done
    sleep 1
    adb exec-out screencap -p > "$OUT/$name.png"
  }
  bottom "$mode-110-words-bottom" --es enclave.route Words --ez enclave.demoWords true
  shot "$mode-111-words-import" --es enclave.route WordsImport --ez enclave.demoWords true
  shot "$mode-112-backup" --es enclave.route Backup --ez enclave.demoAi true
  bottom "$mode-113-backup-bottom" --es enclave.route Backup --ez enclave.demoAi true
  shot "$mode-114-backup-export-keys" --es enclave.route BackupExportKeys --ez enclave.demoAi true
  shot "$mode-115-backup-restore-keys" --es enclave.route BackupRestoreKeys --ez enclave.demoAi true
  bottom "$mode-116-backup-restore-keys-bottom" --es enclave.route BackupRestoreKeys --ez enclave.demoAi true
  # 07-11 左滑删除（02 12-09 定稿，号段 110–129）：117、118 常用词「张伟」滑到一半、删掉后带「撤销」；119 点「撤销」后回到原位；
  # 120、121 常用语「我在开会」同样。滑到一半用 motionevent 按住拖过去、截完拖回去再松手（弹回，不删）。
  node_center() { # 文字开头 [last] → 写着这段字的（第一个；给 last 时最后一个）节点中心的「x y」；找不到输出空
    adb shell rm -f /sdcard/enclave-ui.xml
    adb shell uiautomator dump /sdcard/enclave-ui.xml >/dev/null 2>&1
    adb exec-out cat /sdcard/enclave-ui.xml 2>/dev/null | tr '>' '\n' | grep -F "text=\"$1" | if [ "${2:-}" = last ]; then tail -1; else head -1; fi \
      | sed -n 's/.*bounds="\[\([0-9]*\),\([0-9]*\)\]\[\([0-9]*\),\([0-9]*\)\]".*/\1 \2 \3 \4/p' \
      | awk '{ print int(($1 + $3) / 2), int(($2 + $4) / 2) }'
  }
  # 常用词页的「张伟」在「本周上屏」卡里也有一个（排在前面）：先把卡里那个滚到 1/4 屏，列表里那行就在屏幕中间偏下，取最后一个。
  # 常用语页的「我在开会」下面「键盘里看起来」也有一个：取第一个。
  swipe_demo() { # 文字开头 页面路由 起手的x 取first|last 半截图名 删后截图名 撤销后截图名（撤销那张可以空）
    local text=$1 route=$2 x0=$3 pick=$4 half=$5 gone=$6 undone=$7 at y x
    adb shell am start -W -S -n "$ACT" --es enclave.route "$route" --ez enclave.demoWords true >/dev/null
    sleep 3
    if [ "$pick" = last ]; then scroll_row_to "$text" $((h / 4)); else scroll_row_to "$text" $((h / 2)); fi
    sleep 1
    at=$(node_center "$text" "$pick"); y=${at#* }
    [ -z "$at" ] && return 0
    adb shell input motionevent DOWN "$x0" "$y"
    for x in $((x0 - w / 12)) $((x0 - w / 6)) $((x0 - w / 4)) $((x0 - w * 3 / 10)); do adb shell input motionevent MOVE "$x" "$y"; done
    sleep 1
    adb exec-out screencap -p > "$OUT/$half.png"
    adb shell input motionevent MOVE "$x0" "$y"
    adb shell input motionevent UP "$x0" "$y"
    sleep 1
    adb shell input swipe "$x0" "$y" $((w / 12)) "$y" 150
    sleep 1
    adb exec-out screencap -p > "$OUT/$gone.png"
    if [ -n "$undone" ]; then
      at=$(node_center "撤销")
      [ -n "$at" ] && adb shell input tap ${at% *} ${at#* }
      sleep 1
      adb exec-out screencap -p > "$OUT/$undone.png"
    fi
  }
  swipe_demo "张伟" Words $((w * 5 / 6)) last "$mode-117-words-swipe" "$mode-118-words-deleted" "$mode-119-words-undone"
  swipe_demo "我在开会" Phrases $((w * 3 / 5)) first "$mode-120-phrases-swipe" "$mode-121-phrases-deleted" ""
  # 07 T128 测试工具页（02 12-13 定稿）：223 有按键耗时（示例数据）、224 清空后没数据、225 滑到底点「重新部署」拍部署中。
  # 拍完等部署做完（最多 3 分钟）再往下，免得下一个 am start -S 把部署进程杀在一半。
  shot "$mode-223-test-tools" --es enclave.route TestTools --es enclave.demoMetrics data
  shot "$mode-224-test-tools-empty" --es enclave.route TestTools --es enclave.demoMetrics clear
  adb shell am start -W -S -n "$ACT" --es enclave.route TestTools --es enclave.demoMetrics data >/dev/null
  sleep 3
  adb shell input swipe $((w / 2)) $((h * 3 / 4)) $((w / 2)) $((h / 4)) 300
  sleep 1
  at=$(node_center "重新部署")
  if [ -n "$at" ]; then
    adb shell input tap ${at% *} ${at#* }
    sleep 1
    adb exec-out screencap -p > "$OUT/$mode-225-test-tools-deploying.png"
    for _ in $(seq 1 36); do [ -n "$(node_center "已部署")" ] && break; sleep 5; done
  fi
  # 07（12-09）：桌面图标和版本号。系统「应用信息」页顶上是图标，滑到底是版本（应显示 0.1_N）；
  # 再回桌面、从底部上滑打开应用列表，看自适应图标裁成圆形后的样子。
  adb shell am start -W -a android.settings.APPLICATION_DETAILS_SETTINGS -d "package:$PKG" >/dev/null
  sleep 3
  adb exec-out screencap -p > "$OUT/$mode-210-app-info.png"
  for _ in 1 2 3; do adb shell input swipe $((w / 2)) $((h * 3 / 4)) $((w / 2)) $((h / 4)) 300; sleep 1; done
  sleep 1
  adb exec-out screencap -p > "$OUT/$mode-211-app-info-version.png"
  adb shell input keyevent KEYCODE_HOME
  sleep 2
  adb shell input swipe $((w / 2)) $((h * 9 / 10)) $((w / 2)) $((h / 5)) 300
  sleep 3
  adb exec-out screencap -p > "$OUT/$mode-212-app-drawer.png"
  adb shell input keyevent KEYCODE_HOME
done
adb shell cmd uimode night no
ls -1 "$OUT" | wc -l | xargs echo "截图："
