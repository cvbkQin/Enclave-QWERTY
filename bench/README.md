# 打字性能基准

每个大版本合进 main 之前，由代码审查线程在 Mac 上跑一次（AGENTS.md 第 7 节），看这一版打字有没有变慢、内存有没有变大。

```bash
scripts/bench/run-bench.sh            # 编开发版、装到「iPhone SE 0911b」、跑 3 次取中位数、和基线比
scripts/bench/run-bench.sh --no-build # 刚编过就不再编
```

退出码 0：没有变慢；1：有一项超过门槛、或有一组出过错（先再跑一次排除偶然，还在就报给用户，交 01 查），第一次就卡住没出结果或键盘报错（key timeout 等，更像真变慢了）、编译失败、找不到模拟器也是 1；2：没有基线、两边有一边少一组（比如旧基线没有九宫格）、双拼方案和基线不同、或缺字段，有的组没比过；3：模拟器环境不对（硬件键盘连着、键盘没添加、第一次跑时键盘没报到或弹出来的不是这次装的键盘），输出里写了怎么改；64：参数写错。

## 跑的是什么

App 带 `-keyboardDebug bench -playground` 启动，打开打字板弹出键盘。键盘一启动先在日志里报到（`ENCLAVE_BENCH_HELLO <键盘 bundle id>`），
脚本据此确认弹出来的是这次装的键盘。然后分两组打同一组 10 句常用拼音（和 memtest 同一组），每组 3 遍：

1. **全键盘**：切到全键盘，等 Rime 真正启动完（不只是词库文件在），一个字母一个字母地打全拼。
   部署了双拼时打不了全拼，改按部署的方案（小鹤或自然码）打双拼编码，结果记在 `doublePinyin…` 字段里，`notes` 里写一句；全拼那组这次没测。没部署双拼时 `notes` 里写「double pinyin not deployed」。
2. **九宫格**：切到九宫格，等引擎换好，把同样的句子换成数字键（abc → 2 … wxyz → 9）一个键一个键地打。

跑完、出错都切回原来的布局（出错时先改设置、再清引擎，引擎卡住也已经改回去了）。开始前的布局另存在共享设置里（带写入时间）：中途 Ctrl-C、超时、键盘被收起，键盘来不及切回时，脚本收尾不带 bench 启动一次 App，App 按它改回去；下次跑也按它当「原来的布局」。超过一小时的当作收尾没成功留下的，只删不改（不会把之后手动换的布局改掉）。
某一组出错（比如九宫格那组 key timeout、键盘控制器没了）时，测完的组照样出数，出错的组写进 `groupErrors`、`notes`；
合并几次时记进 `failedGroups`，compare 以 1 退出，`--save-baseline` 也不存。

结果整份写在共享容器的 `Library/Diagnostics/bench.json`，日志里只打一行短的 `ENCLAVE_BENCH_DONE <字节数>`（整份一千多字节，log stream 在约 1 KB 处截断）；
脚本有 bench.json 就读它，写不了文件时才退回读日志里的 `ENCLAVE_BENCH_RESULT {json}`。每组开始打时日志有 `ENCLAVE_BENCH_GROUP <组名>`，脚本显示「正在测：…」。
每个键走和手指按键同一条路：
`perform(.letter)` → `feedEngine` → 后台引擎 `inputLater` → `applyEngineResults`（上屏、纠错、候选菜单、刷新候选）
→ 下一轮主循环界面画完时 `TypingStats.record`，耗时取的就是 record 收到的那个数（App「拼音词库」页统计的也是它）。
一个键的候选画完，才按下一个键。

| 字段 | 意思 |
| --- | --- |
| `keyMedianMs`、`keyP95Ms`、`keyMaxMs` | 每个键：从交给引擎到界面按新候选画完 |
| `engineMedianMs`、`engineP95Ms` | 其中引擎自己算的时间 |
| `coldSentenceMs` | 键盘刚启动时打的第一句（热身那遍，不算进中位数） |
| `memStartMB`、`memPeakMB`、`memEndMB` | 键盘进程内存（phys_footprint，和系统杀键盘看的是同一个数）：这组引擎准备好、开始打时，打的过程中最高，这组打完时（和以前的口径一样） |
| `firstCandidates` | 每句打完的首选，变了只提示 |

上面是全键盘全拼那组（沿用老字段名，和以前的基线能比）。九宫格那组是同样的字段加前缀：`nineKeyMedianMs`、`nineKeyP95Ms`、`nineKeyMaxMs`、
`nineKeyEngineMedianMs`、`nineKeyEngineP95Ms`、`nineKeyColdSentenceMs`（切到九宫格后的第一句）、`nineKeyMemPeakMB`、`nineKeyFirstCandidates`；
`nineKeyMemStartMB`、`nineKeyMemEndMB`；双拼那组前缀是 `doublePinyin`，另有 `doublePinyinScheme`（方案和基线不同时这组不比）。`layouts` 列出这次测完了哪几组。

每组第 1 遍是热身，只用后 2 遍算中位数和 P95。

**测不到的：**

- 系统把触摸送到键盘那一段（`KeyTouchView` 之前），以及按键按下的气泡、震动、声音。
- 选词、上屏、学词、联想：每句打完直接清掉拼音，不选词，这样词库不学、几次跑的条件一样。
- 英文。双拼只在模拟器上部署了双拼时测（这时全拼那组不测）。
- iPad 模拟器（`--sim` 给 iPad）没验证过，布局会走 iPad 版，数字只能和同一台 iPad 模拟器的基线比。
- 测的是 Debug 编译（`bench` 选项只在 Debug 里有，-Onone），绝对数比手机上的正式包大，只拿来和基线前后比。

基准在跑时，按键耗时交给基准，不记进「拼音词库」页的统计。`bench` 选项和这个钩子只在 Debug 编译里有，
TestFlight 和正式包里没有；没改按键本身的代码。

## 门槛

和 `bench/baseline.json` 比（同一台模拟器前后比；模拟器的绝对数和手机不一样，只看变化），全键盘、九宫格（和双拼）每组一样的门槛：

- 按键耗时中位数：多 20% 且多 0.5 ms 以上
- 按键耗时 P95：多 30% 且多 2 ms 以上
- 内存峰值：多 10 MB 以上

门槛在 `scripts/bench/compare.py` 开头。基线里没有的组（0.98 以前的基线没有九宫格）列出这次的数，但这组没比过，以 2 退出（醒目提示）；基线里有、这次没测的组也以 2 退出。

## 基线

**现在还没有基线**（`bench/baseline.json` 没提交过；计时口径在 PR #78 换成了走真实按键路径，之前本地跑出的数也不能拿来比）。
基准合进开发分支后，04 第一次装机前先跑：

```bash
scripts/bench/run-bench.sh --save-baseline
```

确认数字正常后提交 `bench/baseline.json`。之后每个正式版合进 main，04 觉得合适时再用 `--save-baseline` 换新基线并提交。

## 前提

- 模拟器里已经添加**这次装的这个 Bundle ID 的**飞地键盘（设置 › 通用 › 键盘 › 键盘 › 添加新键盘）。脚本开跑前会查：
  - 没添加（模拟器的 `AppleKeyboards` 里没有）：以 3 退出，提示去添加。
  - 已添加但当前键盘（模拟器里 `com.apple.keyboard.preferences` 的 `KeyboardLastUsed`）是别的：自动切过去，输出「已把当前键盘从 X 切到 Y」，跑完切回。
  - 第一次跑时键盘弹出后 45 秒内没报到、或报到的是别的飞地键盘（模拟器上可能有好几个都叫「飞地输入法」的，前缀不同）：以 3 退出，提示在模拟器里按地球键切过去（提示里写开跑前的当前键盘）。第 2 次起偶尔没报到：前面的结果留着，跳过这次。
  - 第一次就没出结果或键盘报错：以 1 退出，不再空跑剩下几次。脚本等 log stream 打出表头才启动 App，不会漏收报到。
  最省事：在平时编开发版的那个目录里跑（有同一份 Local.xcconfig，装上去覆盖平时那个开发版，键盘早就加好了）；
  在没有 Local.xcconfig 的临时 worktree 里跑会装成 `com.example.enclave`，要先给它加键盘并切过去。
- 编译要有完整的 `Vendor/`（`scripts/fetch-rime.sh` 下载的 Frameworks、RimeData、KeyLM 等），只拷 KeyLM、RimeData 不够。
- 模拟器菜单 I/O › Keyboard 里关掉「Connect Hardware Keyboard」，否则软键盘不弹。脚本开跑前读 Simulator 的设置（这台模拟器的 `DevicePreferences`，没有再看全局的），连着、或两处都没设过（Simulator 默认连着）就以 3 退出。
- 部署了双拼时全键盘那组改测双拼（见上），要和全拼的基线比先在 App 里关掉双拼。
- 只编开发版（`INTERNAL_BUILD=NO PUBLIC_BUILD=NO`，Key 不会编进去），产物在 `build/bench/`。
  Bundle ID 跟着 Base.xcconfig：有 `Configs/Local.xcconfig` 时用里面的前缀，没有时是 `com.example`；脚本自己不读它。
- 跑完（包括中途出错、Ctrl-C）都会不带调试选项再启动一次 App，把 `bench` 选项清掉；键盘没来得及切回的布局也由这次启动改回去。
