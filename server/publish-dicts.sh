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
#   0. 拉线上的 catalog.json：整句模型一项以它为准（见下）。拉不到就停。
#   1. 生成词库和 catalog.json（scripts/build-ext-dicts.py；内容没变的词库版本号不变）。
#   2. 过敏感词表、核对清单（scripts/check-dicts.py）。不通过就停，不上传（05 合规条件 5：开了自动更新，
#      服务器上的词库 7 天内会自动推到所有用户手机上）。
#   3. 先传整句模型，再传词库文件，最后传 catalog.json：清单先放临时文件再改名覆盖，App 任何时候拉到的清单指向的文件都已经在了。
#      （整句模型 391 MB 要传几分钟；要是先换清单，这几分钟里下载的手机拿到旧模型配新 sha256，校验不过、进度清零。T115）
#      整句模型按 sha256 前 8 位存成 wanxiang-lts-zh-hans.<sha8>.gram，清单的大陆地址指向它：换清单前后拿着旧清单的手机
#      下的还是旧文件（R3）。旧文件被清单指过以后留 14 天（服务器上 /var/lib/enclavekb/grammar-referenced 记着），再删。
#   4. 拉一次线上的 catalog.json，核对 updated 是不是刚才生成的。
#
# 整句模型一项以线上清单为准（复审）：开头先拉线上的 catalog.json；不带 --grammar 时原样照抄线上的，本地 catalog.json 里的
# 不参与发布；带 --grammar 时版本、global 地址也以线上的为准。所有检查（线上地址打得开、过渡、global 线路、服务器上的文件
# sha256 对得上）都在动线上任何文件之前做，--dry-run 也做（服务器上的那条除外），而且 --dry-run 不改本地清单的整句模型一项。
# 不带 sha 的 wanxiang-lts-zh-hans.gram 过渡以后不再动：留给 0.97 和拉不到清单的 App（它们不校验 sha256），也留给还拿着
# 过渡前清单的手机（那份清单的 sha256 就是这个文件的）。线上清单还指着它时，第一次只能用同一个模型发（脚本会停下说明）。
#
# 服务器上要能 sudo（文件放在 /var/www/enclavekb/ 下，属主 root）。请求里不带任何设备、用户编号（App 那边）。
set -euo pipefail

cd "$(dirname "$0")/.."
DIR=server/dicts
REMOTE_ROOT=/var/www/enclavekb
STAGING=enclave-dicts-staging
# 按 sha 命名的旧模型被线上清单指过以后留几天（App 约 7 天拉一次清单，加上暂停着的下载）。
KEEP_DAYS=14
# 记每个模型文件最后一次被清单指着的时间：放在网站目录外面（/var/www/enclavekb 整个是网站根目录）。
REFERENCED=/var/lib/enclavekb/grammar-referenced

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

tmp=$(mktemp -d)
# --dry-run 不改本地清单的整句模型一项（复审 4）：生成前存一份，退出时（检查通过、没通过都算，三审 4）放回去。
restore_local_grammar() {
  [ "$dry_run" = 1 ] && [ -f "$tmp/local.json" ] && [ -f "$DIR/catalog.json" ] || return 0
  python3 -c '
import json, sys
new, old = json.load(open(sys.argv[1])), json.load(open(sys.argv[2]))
if "grammar" in old and new.get("grammar") != old["grammar"]:
    new["grammar"] = old["grammar"]
    open(sys.argv[1], "w", encoding="utf-8").write(json.dumps(new, ensure_ascii=False, indent=1) + "\n")' "$DIR/catalog.json" "$tmp/local.json" || true
}
trap 'restore_local_grammar; rm -rf "$tmp"' EXIT

# 大陆地址打得开、大小和清单写的一样（HEAD；地址可能是 CDN，所以查的是清单里真正写的地址，三审 2）。
check_cn() {
  local url=$1 size=$2 length
  length=$(curl -fsSI "$url" | tr -d '\r' | awk 'tolower($1) == "content-length:" { n = $2 } END { print n }') || return 1
  [ "$length" = "$size" ]
}

echo "== 0. 拉线上清单（整句模型一项以它为准）"
if ! curl -fsS -H 'Cache-Control: no-cache' -o "$tmp/online.json" https://enclavekb.cn/dicts/catalog.json \
  || ! read -r online_gram online_cn online_size online_sha < <(python3 -c '
import json, sys
g = json.load(open(sys.argv[1]))["grammar"]
print(g["urls"]["cn"].split("?")[0].rsplit("/", 1)[1], g["urls"]["cn"], g["size"], g["sha256"])' "$tmp/online.json" 2>/dev/null); then
  echo "拉不到线上清单（或者里面没有整句模型一项），什么都没改。看一下 https://enclavekb.cn/dicts/catalog.json。" >&2
  exit 1
fi
if [ -z "$grammar" ] && ! check_cn "$online_cn" "$online_size"; then
  echo "线上清单里整句模型的大陆地址现在就打不开、或者大小不是 $online_size：$online_cn。先查这个（大陆手机下载会失败），什么都没改。" >&2
  exit 1
fi

echo "== 1. 生成词库和清单"
[ -f "$DIR/catalog.json" ] && cp "$DIR/catalog.json" "$tmp/local.json"
build_args=(--online "$DIR" --online-catalog "$tmp/online.json" --blocklist "$blocklist")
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
# 清单里的整句模型：带 --grammar 时文件名必须是按 sha 起的；不带时必须和线上的一模一样（复审 2）。
read -r gram_name gram_sha gram_cn gram_size < <(python3 -c '
import json, sys
g = json.load(open(sys.argv[1]))["grammar"]
online = json.load(open(sys.argv[2]))["grammar"]
name = g["urls"]["cn"].split("?")[0].rsplit("/", 1)[1]
if sys.argv[3]:
    if name != "wanxiang-lts-zh-hans.%s.gram" % g["sha256"][:8]:
        sys.exit("清单里整句模型的文件名 %s 和 sha256 %s… 对不上" % (name, g["sha256"][:8]))
elif g != online:
    sys.exit("没给 --grammar，清单里的整句模型却和线上的不一样")
print(name, g["sha256"], g["urls"]["cn"], g["size"])' "$DIR/catalog.json" "$tmp/online.json" "$grammar") || { echo "没有上传。" >&2; exit 1; }

updated=$(python3 -c 'import json,sys; print(json.load(open(sys.argv[1]))["updated"])' "$DIR/catalog.json")
if [ "$dry_run" = 1 ]; then
  echo "--dry-run：检查通过，没有上传（清单 $updated，整句模型 $gram_name；本地清单的整句模型一项没改）。"
  exit 0
fi

echo "== 3. 上传：先整句模型，再词库文件，最后清单"
if [ -n "$grammar" ] && [ "$online_gram" = "wanxiang-lts-zh-hans.gram" ]; then
  # 过渡这次：不带 sha 的文件以后永远不变，拿着过渡前清单的手机校验的是线上清单的 sha256，先核对它就是那个文件（三审 3）。
  if [ "$(ssh "$host" "sha256sum $REMOTE_ROOT/grammar/wanxiang-lts-zh-hans.gram 2>/dev/null | cut -d' ' -f1")" != "$online_sha" ]; then
    echo "服务器上不带 sha 的 wanxiang-lts-zh-hans.gram 和线上清单的 sha256（${online_sha:0:8}…）对不上，拿着线上清单的手机现在就校验不过。" >&2
    echo "先把对的模型放成这个文件（sha256 要等于线上清单的），再发。什么都没改。" >&2
    exit 1
  fi
fi
if [ -n "$grammar" ]; then
  echo "== 整句模型：$gram_name"
  # 服务器上已经有这个文件、sha256 也对（比如同一个模型再发一次）就不再传 391 MB。
  if [ "$(ssh "$host" "sha256sum $REMOTE_ROOT/grammar/$gram_name 2>/dev/null | cut -d' ' -f1")" = "$gram_sha" ]; then
    echo "服务器上已经有这个模型，不再上传。"
  else
    # 不放进 ~/$STAGING：那里每次 rsync --delete 会被清掉。传上去以后 mv 过去（不再复制一份）；改名前在服务器上核对 sha256。
    scp "$grammar" "$host:enclave-grammar.gram.new"
    if ! ssh "$host" "set -e
      sudo mkdir -p $REMOTE_ROOT/grammar
      cd $REMOTE_ROOT/grammar
      sudo mv -f ~/enclave-grammar.gram.new .$gram_name.tmp
      sudo chown root:root .$gram_name.tmp
      sudo chmod 644 .$gram_name.tmp
      if [ \"\$(sha256sum .$gram_name.tmp | cut -d' ' -f1)\" != $gram_sha ]; then sudo rm -f .$gram_name.tmp; exit 3; fi
      sudo mv -f .$gram_name.tmp $gram_name"; then
      echo "整句模型传上去以后 sha256 对不上（或者服务器上出错），删掉了；词库和清单都没动。再传一次。" >&2
      exit 1
    fi
  fi
fi
ssh "$host" "mkdir -p ~/$STAGING"
rsync -av --delete --exclude catalog.json "$DIR/" "$host:$STAGING/"
ssh "$host" "set -e
  sudo mkdir -p $REMOTE_ROOT/dicts/builtin
  cd ~/$STAGING
  for f in \$(find . -type f); do sudo install -m 644 \"\$f\" \"$REMOTE_ROOT/dicts/\$f\"; done"
echo "== 清单"
# 换清单前就核对清单里真正写的大陆地址（可能是 CDN）打得开、大小对（三审 2）。不对就停，线上清单不动。
if ! check_cn "$gram_cn" "$gram_size"; then
  echo "新清单里整句模型的大陆地址打不开、或者大小不是 $gram_size：$gram_cn。线上清单没有动。" >&2
  exit 1
fi
scp "$DIR/catalog.json" "$host:enclave-catalog.json.new"
ssh "$host" "set -e
  sudo install -m 644 ~/enclave-catalog.json.new $REMOTE_ROOT/dicts/.catalog.json.tmp
  sudo mv -f $REMOTE_ROOT/dicts/.catalog.json.tmp $REMOTE_ROOT/dicts/catalog.json
  rm -f ~/enclave-catalog.json.new"
# 清单换好以后删旧模型（三审 1）：服务器上的 $REFERENCED 记着每个按 sha 命名的文件最后一次被线上清单指着的时间。
# 这次的和换清单前线上那个记成现在；14 天内被指过的都留着（拿着那几份清单的手机还在下、或者暂停着），别的删掉，
# 从没被清单指过的（比如上次传完、换清单前失败了）也删；第一次还没有记录时都留着。同一个模型再发一次、连着换两次模型，上一个都还留着。
# 不带 sha 的 wanxiang-lts-zh-hans.gram 不动（见文件头）。不带 --grammar 时也更新记录（清单一直指着它）。
ssh "$host" "set -e
  cd $REMOTE_ROOT/grammar
  now=\$(date +%s)
  keep=\$((now - $KEEP_DAYS * 86400))
  sudo mkdir -p \$(dirname $REFERENCED)
  # 第一次还没有记录：已有的文件都当作刚被指过，这次不删（不知道哪份清单还在用它们）。
  first=0
  [ -f $REFERENCED ] || first=1
  sudo touch $REFERENCED
  { grep -v -e '^$gram_name ' -e '^$online_gram ' $REFERENCED || true
    echo '$gram_name' \$now
    [ '$online_gram' = '$gram_name' ] || echo '$online_gram' \$now
  } > ~/enclave-referenced.new
  for f in wanxiang-lts-zh-hans.*.gram; do
    [ -e \"\$f\" ] || continue
    at=\$(awk -v f=\"\$f\" '\$1 == f { print \$2 }' ~/enclave-referenced.new | tail -n 1)
    if [ -z \"\$at\" ] && [ \$first = 1 ]; then echo \"\$f\" \$now >> ~/enclave-referenced.new; continue; fi
    if [ -z \"\$at\" ] || [ \"\$at\" -lt \$keep ]; then sudo rm -f -- \"\$f\"; echo \"删掉旧模型：\$f\"; fi
  done
  awk '{ if (system(\"test -e \" \$1) == 0) print }' ~/enclave-referenced.new | sudo tee $REFERENCED.tmp > /dev/null
  sudo mv -f $REFERENCED.tmp $REFERENCED
  rm -f ~/enclave-referenced.new"

echo "== 4. 核对线上清单"
online=$(curl -fsS -H 'Cache-Control: no-cache' https://enclavekb.cn/dicts/catalog.json \
  | python3 -c 'import json,sys; print(json.load(sys.stdin).get("updated"))')
gram_url=$(python3 -c 'import json,sys; print(json.load(open(sys.argv[1]))["grammar"]["urls"]["cn"])' "$DIR/catalog.json")
if ! check_cn "$gram_url" "$gram_size"; then
  echo "清单里整句模型的大陆地址打不开：$gram_url。马上查（大陆手机下载会失败）。" >&2
  exit 1
fi
if [ "$online" = "$updated" ]; then
  echo "发布好了：线上清单 updated = $online，整句模型 $gram_name"
else
  echo "线上清单的 updated 是 $online，本地是 $updated，对不上。看一下 nginx 缓存和上传。" >&2
  exit 1
fi
