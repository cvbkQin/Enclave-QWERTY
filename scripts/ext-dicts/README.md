# 扩展词库源文件

`scripts/build-ext-dicts.py` 把这里的词表和 THUOCL 词表转成 Rime 词库（带拼音），输出到 `Configs/ExtDicts/`（随 App 带的内置词库）和服务器用的在线词库目录。

- `*.txt`：飞地自整理的词包，一行一个词，`#` 开头是注释。只从官方公开资料（官网的英雄、角色列表、公告）自己整理，不照搬别人整理好的词表，不抓 fan wiki。
- 游戏词包用 `scripts/fetch-game-words.py` 从官网、官方维基的公开数据整理（先 `fetch` 下载原始数据，再 `parse` 写词表）；网络流行语 `meme.txt` 是 T108 整理的第一批（1,823 条，05 12-02 全量审过；去掉万象已有的词后约 300 条进词库）。以后每批新增先交 05 全量审，再改这个文件。流行语包除了整词匹配，还对敏感词表「低俗网络用语」一节做包含匹配（`CONTAINS_SECTIONS`）。
- 发布前所有词包都要过敏感词过滤：`--blocklist <词表文件>`，词表文件不进仓库。

生成：

```sh
python3 scripts/build-ext-dicts.py <万象 dicts 目录> <THUOCL data 目录> --online server/dicts --blocklist <敏感词表>
```

万象 dicts 目录是 rime_wanxiang 仓库的 `dicts/`（带声调的原版，用来标拼音）；THUOCL data 目录是 github.com/thunlp/THUOCL 的 `data/`。
`server/dicts/` 里是在线词库和清单 `catalog.json`，拷到服务器 `/var/www/enclavekb/dicts/`。百科词库加 `--baike <zhwiki-*.dict.yaml>`（github.com/felixonmars/fcitx5-pinyin-zhwiki 的 release）：跳过万象里已有的词和有生僻字的，按派生条目数和字频打分取前 20 万条，同时写出 `LICENSE-baike.txt`；`--baike-blocklist <表>` 是 05 审核加的百科补充屏蔽表（整词匹配，表不进仓库）。不给 `--baike` 就沿用上次生成的。

许可：THUOCL 是 MIT（Copyright (c) 2018 THUNLP），分发时附上 `Configs/ExtDicts/LICENSE-THUOCL.txt`。

专业领域词库（T108，项目文件 `research/词库扩展/给01的需求.md`）：在线的饮食 `food`、汽车 `car`、动物 `animal` 来自 THUOCL。T108 起新加或重整的词库（`FRESH_PACKS`，含流行语 `meme`）去掉万象里已有的词、单字和有生僻字的词；别的老词库不动。每个词库过敏感词表删掉的词写在敏感词表旁边的 `<词库>-blocked.txt`，交 05。只生成这几个：`--only food,car,animal`。

## 景点、机场、地标、餐厅和名人（Wikidata，T106）

内置词库 `lvyou`（景点、机场、地标、城市）和在线词库 `renwu`（名人）的词条名称来自 Wikidata 的中文标签和别名，CC0 1.0。许可写法和人物筛选规则是 05 定的（项目文件 `compliance/词库-Wikidata/许可和审核要求.md`）。

1. 在 Mac 上（要能上外网）：`bash scripts/update-wikidata-dicts.sh`，结果写到仓库外的 `~/Enclave-QWERTY/wikidata/`：`lvyou.tsv`、`renwu.tsv`（词、拼音、热度），待审的 `review-politicians.tsv`、`review-convicted.tsv`，和按规则排除掉的 `excluded.tsv`。这些文件不进仓库。
2. 生成词库（不用万象、THUOCL 目录，拼音已经在 tsv 里）：

```sh
python3 scripts/build-ext-dicts.py --only lvyou,renwu --wikidata ~/Enclave-QWERTY/wikidata --online server/dicts --blocklist <敏感词表>
```

人物规则（05 12-02 定）：抓取前把项目文件 `compliance/词库-Wikidata/人物规则/` 整个复制到 `~/Enclave-QWERTY/wikidata/rules/`。里面 `keep-politicians.tsv`、`keep-convicted.tsv` 是 05 审过保留的政治人物和有犯罪记录的人物（QID 和名字），这些人直接收录，其余同类人物照旧进待审；`drop.txt` 是 05 要求删掉的词。带「先生、主席、总理、总统、委员长、总书记、总裁」等称呼的别名一律不收。这三份文件含敏感人名，不进仓库。以后重新抓取时规则照用，只有新出现的人进待审交 05。

`--only` 只重新生成列出的词库，别的词库文件不动。过敏感词表删掉的词写到 `--wikidata` 目录的 `lvyou-blocked.txt`、`renwu-blocked.txt`，和待审文件一起交 05。在线目录里同时写出 `LICENSE-wikidata.txt`。

英文名（用户 11-27：「这些都需要中英文的」）：同一次抓取还写出 `en-lvyou.tsv`、`en-renwu.tsv`（英文名、热度）。
`python3 scripts/build-english-names.py ~/Enclave-QWERTY/wikidata --blocklist-en <英文屏蔽词表>` 把景点、机场、地标、餐厅英文名里英文词表没有的词
写进 `Keyboard/English/en_names.tsv`、`en_names_next.tsv`，随键盘打包，英文补全里能打出 Changi、下一个词联想出 Airport。
人名等 05 看完待审文件再加（`--people`）。

## 海外餐厅（OpenStreetMap，ODbL，T106）

`scripts/fetch-osm-names.py`（update-wikidata-dicts.sh 会顺带跑）从 OpenStreetMap 取新加坡、马来西亚、日本、韩国、泰国、越南、香港、澳门的餐厅、咖啡馆名称，只取名称不取坐标。
中文名写 `osm.tsv`，生成在线词库 `ext_osm`（`--only osm`）；英文名写 `en-osm.tsv`，`build-english-names.py` 生成 `Keyboard/English/en_osm.tsv`。
OSM 中文店名过敏感词表用包含匹配（店名长，整词匹配拦不住）；英文名过英文屏蔽词表（项目文件 `compliance/blocklist/英文屏蔽词表.txt`，整词匹配，命中整条不收）。香港、澳门来源的中文名另写 `review-osm-hkmo.tsv` 交 05。
ODbL 要求相同方式共享，所以这两份都单独成文件、按 ODbL 1.0 发布，署名「© OpenStreetMap contributors」，在线目录附 `LICENSE-osm.txt`，许可页单列一条（05 第四节）。

## 网红打卡（自己整理，T106）

`daka.txt`（中文名）和 `daka-en.txt`（英文名）是自己整理的网红餐厅、打卡地短表，凭常识和多方公开报道列，不照搬任何榜单，只收名称；05 审过（项目文件 `compliance/词库-网红打卡/05审核意见.md`）。
中文名生成在线词库 `daka`（「网红打卡」，许可页写「网红打卡：飞地输入法整理」）；英文名由 `build-english-names.py` 放进 `Keyboard/English/en_names.tsv`。
以后一次新增超过 50 条再交 05 审；台湾条目不收带「国立」「中华民国」「总统府」的名称；品牌名不加 ®。

## 工业品、药品与器械、化学品（政府公开目录，T108）

需求见项目文件 `research/词库扩展/给01的需求.md`，合规条件见 `compliance/词库-专业领域/05意见-第六节四个问题.md`：只取名称（不取编码、规格、说明），原目录文件和中间文件不进仓库也不上服务器，词库名和介绍不说「官方」「权威」「国家标准」，详情写明目录版本。

1. 在 Mac 上下载（云端连不上这些网站）：`python3 scripts/fetch-gov-catalogs.py all`，写到 `~/Enclave-QWERTY/wikidata/gov/`。放慢速度，User-Agent 写项目地址；断了再跑会接着下。
2. 整理成名称表：`python3 scripts/build-gov-dicts.py ~/Enclave-QWERTY/wikidata/gov --chem-exclude <化学品排除表>`，写到 `gov/lists/`。
   - 工业品：统计局《统计用产品分类目录》（2010）01–46 大类（产品部分，不含 27 医药），按大类拆成 7 个「工业品·××」词库（`GONGYE_PACKS`）。
     去掉规格参数（「，」「（」以后）、「其他」开头的、「未列明」的、并列的类名、零件类和超过 10 个字的。
   - 药品与器械：医保药品目录（2025）的西药、中成药、谈判药品、中药饮片名（西药去掉剂型），加医疗器械分类目录（2017）的「品名举例」；生成时再去掉 THUOCL 医学词库已有的词。
   - 化学品：只用 Wikidata 化合物的简体中文标签（sitelinks ≥ 5；不收别名，别名里俗称、玩笑名和毒品别名混在一起）。只标 `zh` 的标签要能用 GB2312 编码，含「醯」「烴」等港台用字的不收。
     不用危险化学品目录（用户 12-03 定），许可按 Wikidata（CC0）写，App 许可页算在 Wikidata 一条里。
     按项目文件 `compliance/blocklist/化学品排除表.txt`（第一类易制毒化学品、麻醉药品和精神药品、非药用类管制品种、俗称黑话、化学武器；不进仓库）排除，删掉的写 `gov/huaxue-excluded.txt` 交 05。
3. 生成词库：`python3 scripts/build-ext-dicts.py <万象> <THUOCL> --only gongye_dianqi,…,yaoxie,huaxue --gov ~/Enclave-QWERTY/wikidata/gov/lists --online server/dicts --blocklist <敏感词表>`。
   拼音按万象标，去掉万象已有的词、单字和有生僻字的词；清单里每个词库带一句写明目录版本的 `summary`，许可写 `gov`（App 许可页「政府公开目录」一条；化学品写 `wikidata`，见 `LICENSE_OF`）。

## 游戏短表（T111）

`wow.txt`、`minecraft.txt`、`arknights.txt`、`terraria.txt`、`eldenring.txt`、`azurlane.txt`、`bluearchive.txt`、`stardew.txt`：
这几款游戏的玩家维基是 CC BY-NC-SA 或禁止抓取，按 05 意见（项目文件 `compliance/词库-游戏维基/05意见-玩家维基许可.md` 第 2 节）不导出维基，
由 01 按游戏官方简体中文版的名称自己整理最有名的 100–300 个名字，05 全量审过（12-03）。做成在线词库，许可写「飞地输入法整理」（`own`），
生成时去掉万象已有的词（`GAME_SHORT_PACKS`）。多音字标错的在 `build-ext-dicts.py` 的 `READING_FIXES` 里改。

第二批（12-03 晚，05 全量审过，删了 2 条）：`pokemon`、`pvz`、`overwatch`、`identityv`、`monsterhunter`、`wukong`、`redalert`、`wc3sc`、
`witcher`、`cyberpunk`、`sekiro`、`darksouls`、`dontstarve`、`hollowknight`、`zelda`、`mario`、`xianjian`、`residentevil`，
加上两份通用的 `sanguo`（三国人物）和 `qipai`（棋牌）。做法同上。

- 棋牌以后补词，**不收**：下注、押注、抽水、上分、下分、赌资、筹码兑换、放水这类赌博说法；百家乐、炸金花、牛牛、推筒子、骰宝、老虎机这类以赌博为主的玩法；德州扑克（05 意见）。
- 只收官方叫法，不收玩家外号。
- 第三批（12-03 晚，05 全量审过，删了 2 条）：`starrail`、`honkai3`、`zzz`、`wuwa`、`onmyoji`、`sanguosha`、`naruto`、`onepiece`、`douluo`、
  `otome`、`sky`、`supercell`、`dnf`、`menghuan`、`jx3`、`nishuihan`、`naraka`、`pubg`、`apex`、`gujian`、`chuanqi`、`diablo`、`godofwar`、
  `fighting`（拳皇、街头霸王）、`moregames`（杀戮尖塔、戴森球计划、求生之路、英雄无敌、文明）。
- 不收真人名：游戏角色借了真人名字的（例如崩坏3 的爱因斯坦、特斯拉）也不收。
- 日本题材的游戏，不收和侵华战争、军国主义有关的词（靖国神社、旭日旗、神风特攻队之类，05 意见）。
- 第四批（12-03 晚，05 全量审过，删了 1 条）：`gamenames`（游戏名总表，以后用 Wikidata 的「游戏名」词库补全）、`gameterms`（游戏术语）、
  `xiuxian`（修仙）、`tft`、`valorant`、`hearthstone`、`rockstar`、`nintendo`、`jrpg`、`wangyou`（国产网游）、`childhood`（童年游戏）。
- 游戏术语不收「上分」「赌狗」这类说法；修仙不收「双修」「采补」「炉鼎」（05 意见）。
- 第五批（12-03 晚，05 全量审过）：`shooter`（穿越火线、反恐精英 2、逆战）、`poe`（流放之路）、`maplestory`（冒险岛）、`persona_fe`（女神异闻录与火焰纹章）、
  `xuanyuan`（轩辕剑）；`fighting` 补了铁拳，`moregames` 补了骑马与砍杀和哈迪斯。
- 第六批（12-03 晚，05 全量审过，删了 1 条）：`boardgame`（桌游：狼人杀、阿瓦隆、血染钟楼、剧本杀等）、`rhythm`（音乐游戏）、
  `esports`（电竞，只收赛事和术语，不收战队和选手）、`gacha2`（战双帕弥什、重返未来：1999、明日方舟：终末地）。
- 桌游以后补词，不收以赌博为主的玩法（05 意见）。
- `games-en.txt` 又补了 122 个角色和地名。不收拼音形式的名字（Zhongli、Xiao），免得打拼音时被补全成大写。
- `hpjy.txt`（和平精英，内置）在 `fetch-game-words.py` 的 `HPJY_EXTRA` 里补了 94 个游戏内叫法，05 审过。
- `games-en.txt`：游戏的官方英文名和少数最有名的角色、地名，进英文补全（`build-english-names.py`，热度按 `GAMES_POPULARITY`）。
  只收专有名词。`en_words.tsv` 里已有的词会被跳过，所以普通英文单词（Persona、Destiny 这类）收了也没用，还容易误会，不要加。

## 品牌与公司、产品与应用、游戏名扩充（Wikidata，用户 12-16）

用户 12-16：「现有的词库内容感觉还是太少了，先从中文来说，产品名称、有名的公司名称，游戏的名称、内容、物品等」。

- 在线词库 `pinpai`（品牌与公司）、`chanpin`（产品与应用），catalog 的 group 是 `brand`（02 词库页改版的「品牌和产品」方块；老版本 App 不认识就排进「常用」）。
  游戏名 `gamenames` 后面并上 Wikidata 的游戏中文名（`EXTRA_TSV`），从几百个扩到几千个。
- 来源：`scripts/fetch-wikidata-brands.py`（在 Mac 上跑：`bash scripts/update-wikidata-dicts.sh --brands`），写出 `pinpai.tsv`、`chanpin.tsv`、`youxi.tsv` 到 `~/Enclave-QWERTY/wikidata/`。
  先跑 `check` 核对类型编号。按类型（公司、上市公司、品牌、车型、手机、App、软件、游戏、游戏系列……）和 sitelinks 下限取，
  中国大陆、港澳台的公司和产品下限放低；只取中文标签和别名（CC0），公司全称另外生成去掉「有限公司」「控股」「科技」和地名前缀的简称。
- 排除：和法轮功有关联的（所有者、母公司、创办者），行业是博彩、色情的，类型是赌场的，名字带「博彩」「赌场」「娱乐场」的；
  网站和新闻、传媒、论坛、出版社这类名字不收；`~/Enclave-QWERTY/wikidata/rules/brands-drop.txt`（不进仓库）里的词整词删掉；
  排除掉的写 `brands-excluded.tsv` 交 05。生成时照样过敏感词表，删掉的写 `pinpai-blocked.txt`、`chanpin-blocked.txt`。
- 自己整理的补充短表 `pinpai.txt`、`chanpin.txt`：Wikidata 里还没有中文名的新品牌、新产品（新能源车、AI 大模型、新茶饮、新消费等），
  按各公司官网和公告里的中文名整理，只收纯中文名，不收博彩、成人用品、烟草电子烟。parse 时排在最前面。
- 生成：

```sh
python3 scripts/build-ext-dicts.py <万象> <THUOCL> --only pinpai,chanpin,gamenames --wikidata ~/Enclave-QWERTY/wikidata --online server/dicts --blocklist <敏感词表>
```

  没给 `--wikidata` 时 `gamenames` 沿用现有文件（不然会丢掉并进来的 Wikidata 游戏名）。
- 许可：`pinpai`、`chanpin` 写 `wikidata`；许可页 Wikidata 一条加上「品牌、产品和游戏名」。

### 品牌、产品的日常同码备选

[brand-guards.tsv](brand-guards.tsv) 是飞地人工整理的低权重备选，与 Wikidata 名称分开维护。每行按制表符分为词库 ID、专名、专名拼音、专名权重、日常短语、短语拼音。拼音按音节分隔，不标声调。专名权重填 `-` 沿用热度换算结果，填 1 到 9 则在换算后逐词覆盖。日常短语始终取 1。不要将这些短语写进 `pinpai.txt`、`chanpin.txt`，这两份短表中的词会优先获得最高热度。

只在所属扩展已收录对应专名且读音相符时补入。两者必须全拼或九键同码。已在随包基础表或本表出现的短语不重复补入，过滤或排除的词不补回。基础词库与其他扩展不改动。新增时用空白学习状态检查短语和专名两种意图，核对全拼、九宫格、小鹤、自然码的首选、前三、前五及整句反例。旧词已经可选时，以实测结果决定是否需要调权。

重建时用上文的完整万象和已审 Wikidata 输入，将 `--only` 限为 `pinpai,chanpin`。先用未改的生成器确认输入可重现上次审核通过的两份表，避免旧缓存带回已剔除的词。再更新规则、重建并检查两份 YAML 和 catalog 对应的条数、版本、文件大小、SHA-256 及下载参数。重复生成时 YAML 应逐字节一致，清单的生成时间会变化。测试命令为 `python3 -B scripts/test_brand_guards.py -v`，覆盖最高热度覆盖、锚定专名缺失、过滤、去重、读音变化、权重与打包清单。

## 星穹铁道、绝区零、鸣潮、三角洲行动扩充（官方维基，用户 12-16）

这四个游戏原来只有飞地自己整理的几十到一百多个词。12-16 起 `scripts/fetch-game-words.py parse` 也整理它们：
自整理的短表放在前面，后面接官方数据（只收角色、武器、装备、敌人、材料、地名这类名字栏目，见 `OBC_GAMES`、`WUWA_WANT`、`DELTA_WANT`）。
原始数据在 Mac 上下载（`~/Enclave-QWERTY/wikidata/games-raw/<游戏>/`），来源都是游戏公司自己的官方维基或官网，不用玩家维基：
米游社「观测枢」（星穹铁道 sr_wiki、绝区零 zzz_wiki）、库洛「库街区」（鸣潮）、三角洲行动官网 df.qq.com。
`python3 scripts/fetch-game-words.py parse ~/Enclave-QWERTY/wikidata/games-raw` 只重写有原始数据的游戏的词表。

## 「万象里已有的词不收」对基础词库查（12-16 改正）

T108 起新加的词库（`FRESH_PACKS`、游戏短表）和 Wikidata 的 tsv 原来按「整个万象词库里有没有」去重。
可 App 的基础词库是按 `scripts/build-dict.py` 的 `CN_DICTS` 词频下限裁过的（jichu 只留词频 ≥ 60 的），
万象里词频低的词（极氪、深度求索、燕云十六声、小丑牌）基础词库里没有，扩展词库又跳过了，哪儿都打不出来。
现在在线词库和 fetch-wikidata-*.py 都对 `shipped_words()`（裁过以后的基础词库）去重。内置词库（meme）暂时没改，免得动安装包。
`pinpai.txt`、`chanpin.txt` 改在 build-ext-dicts.py 里并（`SELF_FIRST`），改短表不用在 Mac 上重跑 parse。
