# 飞地输入法词库发布分支

`dicts/` 是正在发布的热门词库，和 https://enclavekb.cn/dicts/ 内容相同。大陆服务器每天从这里更新。

这里只放审核过、同意发布的文件，由主仓库的 `server/dict-sync/dict_sync.py pack` 整理，不要手改。每次发布是一个提交：清单、词库和 `SHA256SUMS` 一起推。回退或撤词也要用更新的版本号发新提交，不要强推。

各词库的许可见 `dicts/LICENSE-*.txt` 和 `dicts/catalog.json` 的 `license`。
