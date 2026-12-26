# 中文表情候选词表

`Keyboard/Emoji/zh_emoji.tsv` 是生成物。生成脚本先按 CLDR 注释和既有 `EXTRA` 得出原表，再按完整词匹配合并 [emoji-additions.tsv](emoji-additions.tsv)。T132 在原有 5,041 个词上新增 144 个触发词，使用 69 种面板已有的表情。增补由项目人工整理，没有导入外部词表或用户数据。Unicode 数据许可沿用 [LICENSE-cldr](../Licenses/LICENSE-cldr)。

## 如何增补

- 在增补源写一至四个汉字、一个制表符和一个面板原形。用 UTF-8，不带 BOM。以 `#` 开头的行可写分组说明。保留 ㊗️、㊙️ 等的变体选择符。
- 优先收完整短语。短词尤其是单字先核对九宫格同码候选。当前测试单独列出审核过的 18 个单字。修改这组词时同步检查测试和候选冲突。
- 生成器会拒绝重复项、原表同名词、未收录的字形和非标准写法。升级 CLDR 后如果出现同名词，先核对上游选择和原先顺序再决定如何处理。仅调整人工增补时不要改动原有 `EXTRA` 和上游版本。
- 键盘按系统版本过滤字形。本批图标的 Emoji 版本均不高于 13.0。离线测试对新增词检查 iOS 16 可用范围，键盘的显示和点选需要另外验证。

## 重生成和检查

在仓库根目录运行。下列三个输入文件只需保存在临时目录，核对校验值后再生成。下载地址对应 Unicode 官方仓库。

| 输入 | SHA-256 |
| --- | --- |
| [zh.xml](https://raw.githubusercontent.com/unicode-org/cldr/release-49/common/annotations/zh.xml) | `820de5034133077d2baa31464de0c91e748ae3c659880c2918bf6a55e560a282` |
| [derived-zh.xml](https://raw.githubusercontent.com/unicode-org/cldr/release-49/common/annotationsDerived/zh.xml) | `4fff4592df54051e4b8ebe49f17e3b6bd9c951303f99abeb989446b80ef64a1f` |
| [emoji-test.txt](https://raw.githubusercontent.com/unicode-org/unicodetools/main/unicodetools/data/emoji/17.0/emoji-test.txt) | `1d8a944f88d7952f7ef7c5167fef3c67995bcae24543949710231b03a201acda` |

```sh
# DATA 指向上述三个输入文件所在的目录
shasum -a 256 "$DATA/zh.xml" "$DATA/derived-zh.xml" "$DATA/emoji-test.txt"
python3 -B scripts/build-emoji.py "$DATA/zh.xml" "$DATA/derived-zh.xml" "$DATA/emoji-test.txt" "$DATA/zh_emoji.tsv"
cmp "$DATA/zh_emoji.tsv" Keyboard/Emoji/zh_emoji.tsv
python3 -B scripts/test-build-emoji.py -v
```

第一轮比对可先直接执行最后一行，无需下载。若有意增补，先审核 `diff -u Keyboard/Emoji/zh_emoji.tsv "$DATA/zh_emoji.tsv"`，再将输出路径改为 `Keyboard/Emoji/zh_emoji.tsv` 重跑生成和测试。测试会把增补项剥离后与 `48d2da31` 原始文件的 SHA-256 比较。升级上游时需要重新审核完整差异和基线。
