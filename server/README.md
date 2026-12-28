# enclavekb.cn 服务器

腾讯云上海轻量服务器（Ubuntu）上跑这些，都在 nginx 后面：

- `/`：首页（`www/index.html`），网站名「飞地输入法」和底部 ICP 备案号。拿到公安备案号后也加在页脚。
- `/grammar/`：整句模型的静态下载，支持 HTTPS 和 Range（断点续传），中国大陆店面的默认线路。清单里的地址指向按 sha256 前 8 位命名的 `wanxiang-lts-zh-hans.<sha8>.gram`（R3）；不带 sha 的 `wanxiang-lts-zh-hans.gram` 也在，给拉不到清单的 App 用。
- `/dicts/`：在线扩展词库（B6）的清单 `catalog.json`（也是自动更新的版本清单，含整句模型的版本和两条线路的地址）、词库文件和内置词库的服务器版（`builtin/`），原样是仓库里的 `server/dicts/`（由 `scripts/build-ext-dicts.py --online server/dicts` 生成，`server/publish-dicts.sh` 发布），连同 THUOCL 的许可原文 `LICENSE-THUOCL.txt` 和百科词库的许可说明 `LICENSE-baike.txt`（CC BY-SA 4.0）。
- `/api/feedback`：App 内反馈的接收接口（`feedback.py`，只用 Python 标准库），可带最多 3 张截图。收到后转成邮件发出，不写盘；同一 IP 每分钟 1 条、每天 20 条，全站每天 300 条。

请求格式、返回码和合规说明见项目文件 `compliance/A3-A4-服务器与反馈合规.md`。

## 安装

前提：enclavekb.cn 网站备案已通过、DNS 指到这台服务器、防火墙放行 80 和 443。

```sh
git clone https://github.com/cvbkQin/Enclave-QWERTY.git && cd Enclave-QWERTY/server
sudo bash setup.sh 你的邮箱          # 装 nginx、证书、反馈服务
sudo nano /etc/enclave-feedback.env  # 填发信邮箱和授权码
sudo systemctl restart enclave-feedback
```

整句模型放到 `/var/www/enclavekb/grammar/wanxiang-lts-zh-hans.gram`。在线词库第一次：`sudo mkdir -p /var/www/enclavekb/dicts && sudo cp -r dicts/* /var/www/enclavekb/dicts/`；以后用下面的发布脚本。

## 从 GitHub 自动更新词库（2026-12-28 起）

审核过、同意发布的词库放在本仓库的 `dict-release` 分支（`dicts/`，目录和 `/dicts/` 一样，另有一份 `SHA256SUMS`）。服务器每天 4:30 到 5:00 之间用 `dict-sync/dict_sync.py` 拉一次，不需要任何人的密钥。

- **装**（在服务器上，只做一次）：把 `dict-sync/` 里的文件放到服务器，`sudo bash install.sh`。它先只核对不改网站，通过才装，装完马上更新一次。
- **发布新词库**：
  1. 先过敏感词表：`python3 scripts/check-dicts.py <来源目录> --blocklist <敏感词表.txt> [--baike-blocklist <百科补充屏蔽表>]`，并得到用户同意。
  2. `python3 server/dict-sync/dict_sync.py pack <来源目录> <dict-release 工作树>/dicts`
  3. 清单、词库、`SHA256SUMS` 放在同一个提交里推到 `dict-release`。
- **版本只增不减**：内容变了的词库版本号要更大（同一天用 `.2`、`.3`），清单的 `updated` 也要更新，`pack` 和服务器都会查。撤词、回退也是发一份更新的，不能把旧文件原样放回。
- **装的时候**：全部文件下载完、和 `SHA256SUMS`、`catalog.json` 都对得上才换，词库先换、清单最后换，中途出错放回去；先下 GitHub 的整包（codeload，大陆较慢但能用），下不来再逐个下：词库文件可走 jsDelivr 加速，`SHA256SUMS` 只从 GitHub 拿，对不上就不用；都不行就保留现在的，第二天再试。整句模型一项必须和线上一样。
- **看结果**：`journalctl -u enclave-dict-sync -n 20`。马上更新一次：`sudo systemctl start enclave-dict-sync`。停掉：`sudo systemctl disable --now enclave-dict-sync.timer`。换之前的文件在 `/var/lib/enclavekb/dict-sync/backups/`，留最近 5 次。
- 下面的 `publish-dicts.sh` 仍用来换整句模型。用它换了词库或清单以后，要把同一份内容推到 `dict-release`，不然两边不一样；两边共用一把发布锁。

## 发布新词库（第 99 条）

App 的「自动更新词库」默认开：服务器上的 `dicts/catalog.json` 就是版本清单，App 约 7 天拉一次，按 sha256 判断哪些词库变了，变了的（下载过的和内置的）自动下载替换。所以**服务器上换了词库，7 天内会推到所有用户手机上**，发布前一定要过敏感词表。

在 Mac 上跑（不在服务器上跑），一条命令做完生成、检查、上传、核对：

```sh
bash server/publish-dicts.sh ubuntu@enclavekb.cn \
  --blocklist <项目文件 compliance/blocklist/敏感词表.txt> \
  --wanxiang <万象 dicts 目录> --thuocl <THUOCL data 目录> \
  [--baike <zhwiki-*.dict.yaml> --baike-blocklist <百科补充屏蔽表>] \
  [--grammar <wanxiang-lts-zh-hans.gram> [--grammar-global-url <地址>]]   # 同时更新整句模型（只提示，App 不自动下）
# 先看一遍不上传：加 --dry-run
```

0. 先拉线上的 `catalog.json`：**整句模型一项以线上清单为准**，本地 `server/dicts/catalog.json` 里的那项不参与发布（它会被 `--dry-run`、本地试跑改掉）。拉不到就停，什么都不动。
1. `scripts/build-ext-dicts.py` 重新生成。内容没变的词库**版本号和文件都不变**（不会误报「有更新」）；变了的写当天日期，同一天第二次写「2026-11-26.2」。清单里的地址带 `?v=sha256 前 8 位`。内置词库（游戏、流行语、成语等）的服务器版放在 `dicts/builtin/`，清单里在 `builtinUpdates`（不放 `dicts`，老版本 App 会当成可下载的词库）。热门词库页的分组（T109）也在清单里：每项的 `group`（common / pop / game / industry）、`family`（收进二级页的 game、gongye）、游戏的 `platform` 和 `aliases`，顶层 `families`（二级页名字和页底那句）、`gameTitles`（只收了游戏名的游戏，来自 `scripts/ext-dicts/game-titles.tsv`）；老版本 App 不认识这些字段，照旧显示。
2. `scripts/check-dicts.py` 过敏感词表（整词匹配；百科词库另按包含匹配），核对清单里每个文件的大小、sha256。**不通过就停，不上传。**
3. 先传整句模型（给了 `--grammar` 时），再传词库文件，最后传 `catalog.json`（先写临时文件再改名），App 任何时候拉到的清单指向的文件都已经在了。

整句模型这一项怎么定（T115、R3、R4、复审）：
- **不带 `--grammar`**：照抄线上清单的整句模型一项（地址、sha256、版本、global 都不变）。开始前 `curl -I` 线上的大陆地址，打不开就停（线上已经坏了，先查这个）。
- **带 `--grammar`**：按文件算 sha256，存成 `wanxiang-lts-zh-hans.<sha8>.gram`，清单的大陆地址指向它（保留线上地址的主机和路径，以后换成 CDN 也不会被改回源站），换清单前后拿着旧清单的手机下的还是旧文件。模型和线上的一样时版本不变（不会提示「更新」一模一样的文件）；不一样写当天，同一天第二次写「.2」。传上去以后先在服务器上核对 sha256 再改名；服务器上已经有这个文件、sha256 也对就不再传。模型传完、动词库文件之前先 HEAD 清单里真正写的大陆地址（可能是 CDN），打不开或大小（Content-Length）不对就停。清单换好以后清理旧模型：服务器上的 `/var/lib/enclavekb/grammar-referenced`（网站目录外面）记着每个按 sha 命名的文件最后一次被线上清单指着的时间，每次发布（带不带 `--grammar` 都算）在**换清单之前**把这次的和换清单前线上那个记成现在（先写临时文件再改名，用 sudo 读写，读不了就停）；换清单以后只删文件：14 天内被指过的都留着（拿着那几份清单的手机还在下、或者暂停着），别的删掉，从没被清单指过的（比如上次传完、写引用记录之前就失败了）也删；写完引用记录、换清单之前失败的，记录里有它，留 14 天。同一个模型再发一次、连着换两次模型、换完清单断线后重跑，上一个都还留着。第一次还没有记录时，已有的文件都记成现在（14 天后再按规则删）。上传中断留在 `/grammar/` 里的临时文件，10 分钟没动过的都会删；拉线上清单之前先拿发布锁 `/var/lib/enclavekb/publish.lock`（里面记着本机的 用户@主机、进程号、时间和脚本名，用户名、主机名里字母数字和 `@._: -` 以外的字符去掉；退出时只放自己拿的那把），两个人同时发布时后来的那个直接停，不会删掉对方正在传的临时文件，也不会照抄换模型之前的清单、把对方刚换上的模型撤回去。被挡时直接说锁是谁的（锁里没记是谁的：可能有人刚拿到，也可能是拿到一半断了留下的，后一种不会自己消失）。拿锁时连不上、登录失败、sudo 要密码、磁盘满会单独报，不当成有人在发布，这几种锁没建，退出时也不再连一次；放锁时锁已经不是自己的就不动。服务器上的每一步都带记号 `enclave-publish-step`：Ctrl-C、关终端、断网时本机退出了，服务器上那条命令没有终端，可能还在跑，放锁前先等它跑完（最多 30 秒，被打断或断线时等之前会先说一声），30 秒还没完就不放锁、说怎么查。这次拿到的锁没放掉（连接断了不确定放没放、sudo 出错、等不到命令跑完）或者中途被人删了时，都会打出提示；发布本身做完了的，退出码是 120 而不是 0（不用 3：rsync 自己会返回 3），发布本身没做完的，退出码照旧是停下的那一步的；参数不对是 64。放锁这一路不会被 Ctrl-C、关终端、kill 打断，终端关了写不出提示也照样放。锁是上次发布被强行打断（比如断电、`kill -9`）或者退出时断网放不掉留下的（被挡时如果锁看起来是这台电脑上、已经不在跑的那次发布的（进程不在了，或者进程号被别的程序用了：看那个进程是不是锁里记的脚本），脚本会说出来；放锁没成时脚本会说锁是谁的、能不能删），确认没有别的发布在跑以后手动删：`ssh <主机> sudo rm -rf /var/lib/enclavekb/publish.lock`；`--dry-run` 不拿锁。**大家都要用带锁的这一版脚本**：旧脚本不拿锁，和新脚本同时跑时，新脚本的清理可能删掉旧脚本正在传的临时文件（旧脚本那边会报 sha256 对不上、要重传，线上不会坏）。带 `--grammar` 时，global 地址在我们这里（和大陆地址同一个主机同一个目录，或者本服务器 `/grammar/` 下面，子目录也算；含 www、端口、结尾的点、`//`、`/../`、`%2E` 这类写法）就必须和大陆线路是同一个文件，不然脚本停下（global 线路下完不校验 sha256，指着别的文件手机会装上它、却记成这次的版本）。不带 `--grammar` 时照抄线上的 global，只在它指着清理会删的文件（`/grammar/` 这一层名字是 `wanxiang-lts-zh-hans.*.gram`、又不是大陆那个）时停（清理只按大陆地址记引用）；这项在第 0 步拉完线上清单就查，停下时用线上那个模型带 `--grammar <同一个模型> --grammar-global-url <新地址>` 重发。地址写错（比如 `http://[::1/x`）时说哪个地址不对。global 不要用服务器 IP 或别的域名指到源站（检查认不出，清理时也不会保护），用 GitHub 上游地址；要用 CDN，只能用大陆地址那个主机，别的 CDN 不能从源站 `/grammar/` 回源。
- global 线路是万象上游的 GitHub 地址：模型就是上游 LTS 那份（`build-ext-dicts.py` 里 `GRAMMAR` 的 sha256）时用上游地址；和线上那份一样时沿用线上的；别的情况要给 `--grammar-global-url`，不给就在重建词库之前停下。上游 LTS 换了新版：加 `--grammar-global-url <上游地址>`，并把 `GRAMMAR` 的 sha256、size、version 改成新的；我们自己的模型：写放这个文件的地址。
- **不带 sha 的 `wanxiang-lts-zh-hans.gram` 不再动**：留给 0.97 和拉不到清单的 App（它们不校验 sha256），也留给还拿着过渡前清单的手机（那份清单的 sha256 就是这个文件的）。
- **过渡（这个改动以后第一次带 `--grammar` 发布）**：线上清单还指着不带 sha 的文件名时，只能用同一个模型（同样的 sha256）发，让清单指向带 sha 的文件名；换别的模型脚本会停下。这次还会在服务器上核对不带 sha 的文件的 sha256 等于线上清单的（它以后不再变，当时不对就修不回来），不对就停。过渡以后再换模型不用等：不带 sha 的文件一直是过渡时那个模型，按 sha 命名的旧文件留 14 天。
- 所有检查都在动线上任何文件之前做；`--dry-run` 也做（服务器上核对 sha256 那两条除外），不管检查过没过，退出时都把本地清单的整句模型一项放回原样。

4. 拉线上的 `catalog.json`，核对 `updated` 是刚才生成的时间；再 `curl -I` 清单里整句模型的大陆地址，打不开就报错。

只改了清单（比如整句模型换版本）不重新生成词库：不给 `--wanxiang` / `--thuocl`，脚本只重写清单。

nginx 里 `catalog.json` 是 `Cache-Control: no-cache`（自带 ETag，没变时只回 304），带 `?v=` 的词库文件缓存一天。改 nginx 配置后：`sudo cp nginx/enclavekb.cn.conf /etc/nginx/sites-available/enclavekb.cn && sudo nginx -t && sudo systemctl reload nginx`（certbot 加的证书段要保留，先比一下再拷）。

## 检查

```sh
curl -sI https://enclavekb.cn/grammar/wanxiang-lts-zh-hans.gram          # 200，有 Accept-Ranges: bytes
curl -s -r 0-99 -o /dev/null -w '%{http_code}\n' https://enclavekb.cn/grammar/wanxiang-lts-zh-hans.gram   # 206
curl -s https://enclavekb.cn/api/feedback/health                         # {"ok": true}
curl -s -X POST https://enclavekb.cn/api/feedback -H 'Content-Type: application/json' \
  -d '{"category":"other","message":"服务器测试","meta":{"version":"test"}}'   # {"ok": true}，邮箱收到一封
```

## 日志

nginx 访问日志 `/var/log/nginx/enclavekb.access.log` 只记 IP、时间、地址、状态、大小、UA，不记正文，保留 180 天（网络安全法要求不少于六个月）。反馈服务只记发信失败的错误类型：`journalctl -u enclave-feedback`。
