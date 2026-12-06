#!/usr/bin/env bash
# 发布热门词库（第 99 条，specs/整句模型下载与热门词库自动更新-方案.md 三之 2）。在 Mac 上跑，不在服务器上跑。
#
#   bash server/publish-dicts.sh <ssh 主机> --blocklist <敏感词表.txt> [选项]
#
# 选项：
#   --wanxiang <万象 dicts 目录> --thuocl <THUOCL data 目录>   先重新生成词库（不给就用 server/dicts 里现有的，只重写清单）
#   --baike <zhwiki-*.dict.yaml> [--baike-blocklist <百科补充屏蔽表>]   重新生成百科词库
#   --grammar <wanxiang-lts-zh-hans.gram>   同时把整句模型传到 /grammar/，清单里的大小和 sha256 按它重算
#   --grammar-global-url <地址>   模型和万象上游 LTS 那份不一样时必须给：global 线路下哪个文件（见 build-ext-dicts.py）
#   --dry-run   只生成和检查，不上传
#
# 步骤：
#   1. 生成词库和 catalog.json（scripts/build-ext-dicts.py；内容没变的词库版本号不变）。
#   2. 过敏感词表、核对清单（scripts/check-dicts.py）。不通过就停，不上传（05 合规条件 5：开了自动更新，
#      服务器上的词库 7 天内会自动推到所有用户手机上）。
#   3. 先传词库文件和整句模型，最后传 catalog.json：清单先放临时文件再改名覆盖，App 任何时候拉到的清单指向的文件都已经在了。
#      （整句模型 391 MB 要传几分钟；要是先换清单，这几分钟里下载的手机拿到旧模型配新 sha256，校验不过、进度清零。T115）
#      整句模型按 sha256 前 8 位存成 wanxiang-lts-zh-hans.<sha8>.gram，清单的大陆地址指向它：换清单前后拿着旧清单的手机
#      下的还是旧文件（R3）。旧文件留到下一次发布再删（/grammar/ 里按 sha 命名的只留最新两份）。
#      不带 sha 的 wanxiang-lts-zh-hans.gram 也照样更新：给拉不到清单的 App 用（那时不校验 sha256）。
#   4. 拉一次线上的 catalog.json，核对 updated 是不是刚才生成的。
#
# 服务器上要能 sudo（文件放在 /var/www/enclavekb/ 下，属主 root）。请求里不带任何设备、用户编号（App 那边）。
set -euo pipefail

cd "$(dirname "$0")/.."
DIR=server/dicts
REMOTE_ROOT=/var/www/enclavekb
STAGING=enclave-dicts-staging

host="" blocklist="" baike_blocklist="" wanxiang="" thuocl="" baike="" grammar="" grammar_global_url="" dry_run=0
while [ $# -gt 0 ]; do
  case "$1" in
    --blocklist) blocklist=$2; shift 2 ;;
    --baike-blocklist) baike_blocklist=$2; shift 2 ;;
    --wanxiang) wanxiang=$2; shift 2 ;;
    --thuocl) thuocl=$2; shift 2 ;;
    --baike) baike=$2; shift 2 ;;
    --grammar) grammar=$2; shift 2 ;;
    --grammar-global-url) grammar_global_url=$2; shift 2 ;;
    --dry-run) dry_run=1; shift ;;
    -*) echo "不认识的选项：$1" >&2; exit 2 ;;
    *) host=$1; shift ;;
  esac
done

if [ -z "$blocklist" ] || [ ! -f "$blocklist" ]; then
  echo "要给 --blocklist（项目文件 compliance/blocklist/敏感词表.txt）。没过敏感词表不能发布。" >&2
  exit 2
fi
if [ -z "$host" ] && [ "$dry_run" = 0 ]; then
  echo "要给 ssh 主机（比如 ubuntu@enclavekb.cn），或者加 --dry-run 只检查。" >&2
  exit 2
fi

echo "== 1. 生成词库和清单"
build_args=(--online "$DIR" --blocklist "$blocklist")
[ -n "$baike" ] && build_args+=(--baike "$baike")
[ -n "$baike_blocklist" ] && build_args+=(--baike-blocklist "$baike_blocklist")
[ -n "$grammar" ] && build_args+=(--grammar "$grammar")
[ -n "$grammar_global_url" ] && build_args+=(--grammar-global-url "$grammar_global_url")
if [ -n "$wanxiang" ] && [ -n "$thuocl" ]; then
  python3 scripts/build-ext-dicts.py "$wanxiang" "$thuocl" "${build_args[@]}"
else
  echo "没给 --wanxiang / --thuocl：用 $DIR 里现有的词库，只重写清单。"
  python3 scripts/build-ext-dicts.py --catalog-only "${build_args[@]}"
fi

echo "== 2. 过敏感词表、核对清单"
check_args=("$DIR" --blocklist "$blocklist")
[ -n "$baike_blocklist" ] && check_args+=(--baike-blocklist "$baike_blocklist")
if ! python3 scripts/check-dicts.py "${check_args[@]}"; then
  echo "检查没通过，没有上传。" >&2
  exit 1
fi

updated=$(python3 -c 'import json,sys; print(json.load(open(sys.argv[1]))["updated"])' "$DIR/catalog.json")
if [ "$dry_run" = 1 ]; then
  echo "--dry-run：检查通过，没有上传（清单 $updated）。"
  exit 0
fi

echo "== 3. 上传：先词库文件和整句模型，最后清单"
ssh "$host" "mkdir -p ~/$STAGING"
rsync -av --delete --exclude catalog.json "$DIR/" "$host:$STAGING/"
ssh "$host" "set -e
  sudo mkdir -p $REMOTE_ROOT/dicts/builtin
  cd ~/$STAGING
  for f in \$(find . -type f); do sudo install -m 644 \"\$f\" \"$REMOTE_ROOT/dicts/\$f\"; done"
if [ -n "$grammar" ]; then
  echo "== 整句模型（传完、换好文件才换清单）"
  # 文件名照清单里大陆地址的最后一段（build-ext-dicts.py 按 sha 起的）。
  gram_name=$(python3 -c 'import json,sys; print(json.load(open(sys.argv[1]))["grammar"]["urls"]["cn"].split("?")[0].rsplit("/", 1)[1])' "$DIR/catalog.json")
  case "$gram_name" in wanxiang-lts-zh-hans.*.gram) ;; *) echo "清单里整句模型的文件名不对：$gram_name" >&2; exit 1 ;; esac
  # 不放进 ~/$STAGING：那里每次 rsync --delete 会被清掉。
  scp "$grammar" "$host:enclave-grammar.gram.new"
  ssh "$host" "set -e
    sudo mkdir -p $REMOTE_ROOT/grammar
    cd $REMOTE_ROOT/grammar
    sudo install -m 644 ~/enclave-grammar.gram.new .$gram_name.tmp
    sudo mv -f .$gram_name.tmp $gram_name
    sudo install -m 644 ~/enclave-grammar.gram.new .wanxiang-lts-zh-hans.gram.tmp
    sudo mv -f .wanxiang-lts-zh-hans.gram.tmp wanxiang-lts-zh-hans.gram
    rm -f ~/enclave-grammar.gram.new"
fi
echo "== 清单"
scp "$DIR/catalog.json" "$host:enclave-catalog.json.new"
ssh "$host" "set -e
  sudo install -m 644 ~/enclave-catalog.json.new $REMOTE_ROOT/dicts/.catalog.json.tmp
  sudo mv -f $REMOTE_ROOT/dicts/.catalog.json.tmp $REMOTE_ROOT/dicts/catalog.json
  rm -f ~/enclave-catalog.json.new"
if [ -n "$grammar" ]; then
  # 清单换好以后才删旧模型：按 sha 命名的只留最新两份（这次的和上一次的，拿着上一份清单正在下的手机还能下完）。
  ssh "$host" "set -e
    cd $REMOTE_ROOT/grammar
    ls -t wanxiang-lts-zh-hans.*.gram 2>/dev/null | tail -n +3 | xargs -r sudo rm -f --"
fi

echo "== 4. 核对线上清单"
online=$(curl -fsS -H 'Cache-Control: no-cache' https://enclavekb.cn/dicts/catalog.json \
  | python3 -c 'import json,sys; print(json.load(sys.stdin).get("updated"))')
if [ "$online" = "$updated" ]; then
  echo "发布好了：线上清单 updated = $online"
else
  echo "线上清单的 updated 是 $online，本地是 $updated，对不上。看一下 nginx 缓存和上传。" >&2
  exit 1
fi
