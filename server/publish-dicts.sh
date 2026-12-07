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
#      下的还是旧文件（R3）。旧文件被清单指过以后留 14 天（服务器上 /var/lib/enclavekb/grammar-referenced 记着，换清单之前写好），再删。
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
# 服务器上的发布锁（#158 复审 c）：两个人同时发布时，一边的清理可能删掉另一边正在上传的临时文件；后开始的那个照抄的还是
# 换模型之前的线上清单，会把前一个刚换上的模型撤回去。所以在第 0 步拉线上清单之前就拿锁（mkdir 是原子的），退出时放掉；
# 拿不到就停（#160 复审 1）。锁里记着本机的 用户@主机、进程号和时间，放锁时只删自己写的那把（#160 复审 3）。
# 上次发布被强行打断留下的锁要手动删。--dry-run 不碰服务器，不拿锁。
LOCK=/var/lib/enclavekb/publish.lock
lock_owner="$(id -un)@$(hostname) pid $$ $(date '+%F %T')"
locked=0
lock_confirmed=0
# 放锁：sudo 本身出错（11）、锁不是这次拿的（10）、连不上（255）分开说。不加 BatchMode：用密码登录的人前面每一步都输了
# 密码，放锁也要能输；连不上最多等 10 秒，连上以后断了 10 秒左右也会放弃，不卡住退出（#160 再看 a、b、d，#161 复审 1）。
release_lock() {
  [ "$locked" = 1 ] || return 0
  local rc=0
  ssh -o ConnectTimeout=10 -o ServerAliveInterval=5 -o ServerAliveCountMax=2 "$host" "sudo true || exit 11
    sudo test -d $LOCK || exit 0
    owner=\$(sudo cat $LOCK/owner 2>/dev/null)
    [ \"\$owner\" = '$lock_owner' ] || { printf '%s' \"\$owner\"; exit 10; }
    sudo rm -rf $LOCK" > "$tmp/lock-owner" 2> "$tmp/lock-err" || rc=$?
  [ "$rc" = 0 ] && return 0
  [ -s "$tmp/lock-err" ] && sed 's/^/  ssh：/' "$tmp/lock-err" >&2
  if [ "$rc" = 10 ] && [ ! -s "$tmp/lock-owner" ]; then
    # 锁目录建好、owner 还没写进去时连接断了（#161 复审 5）：多半是这次拿到一半的锁。
    echo "服务器上的发布锁 $LOCK 里没记是谁的，多半是这次拿到一半的。确认没有别的发布在跑以后删：ssh $host sudo rm -rf $LOCK" >&2
  elif [ "$rc" = 10 ]; then
    echo "服务器上的发布锁 $LOCK 现在是「$(cat "$tmp/lock-owner")」的，不是这次拿的，没动它。" >&2
  elif [ "$lock_confirmed" = 0 ]; then
    # 拿锁那一步就出错了：多半根本没拿到，锁可能是别人的（#161 复审 2）。
    echo "拿锁那一步没确认，放锁也没成（退出码 $rc）。服务器上可能留下了这次拿到一半的锁：先看是谁的" >&2
    echo "  ssh $host sudo cat $LOCK/owner" >&2
    echo "是「$lock_owner」（这次的）才删：ssh $host sudo rm -rf $LOCK" >&2
  else
    echo "没放掉服务器上这次拿的发布锁 $LOCK（连不上或者 sudo 出错，退出码 $rc），下次发布会被它挡住。" >&2
    echo "连得上以后看一眼 owner 还是「$lock_owner」，是就删：ssh $host sudo rm -rf $LOCK" >&2
  fi
}
trap 'release_lock; restore_local_grammar; rm -rf "$tmp"' EXIT

if [ "$dry_run" = 0 ]; then
  echo "== 拿服务器上的发布锁"
  # 先当作拿到了：远端 mkdir 成功以后连接才断的话，退出时也会去放（只删自己写的那把，不是自己的不动，#160 复审 2）。
  # mkdir 失败时锁又不在了（别人刚好放锁），再试一次（#161 复审 6）。
  locked=1
  rc=0
  ssh "$host" "sudo mkdir -p $(dirname $LOCK) || exit 11
    take() { sudo mkdir $LOCK 2>/dev/null && return 0; sudo test -d $LOCK && exit 10; return 1; }
    take || take || exit 11
    echo '$lock_owner' | sudo tee $LOCK/owner > /dev/null || { sudo rm -rf $LOCK; exit 11; }" || rc=$?
  if [ "$rc" = 10 ]; then
    locked=0
    owner=$(ssh "$host" "sudo cat $LOCK/owner 2>/dev/null" || true)
    # 锁看起来是本机、本用户、进程已经不在的那次发布留下的（比如上次断网退出时没放掉）（#160 再看 a）。两台电脑的
    # 用户名、主机名可能一样（都叫 localhost），所以还是要确认没有别的发布在跑（#161 复审 3）。
    me="$(id -un)@$(hostname) pid "
    pid=${owner#"$me"}; pid=${pid%% *}
    if [ "${owner#"$me"}" != "$owner" ] && [ -n "$pid" ] && ! kill -0 "$pid" 2>/dev/null; then
      echo "服务器上的发布锁 $LOCK 看起来是这台电脑上一次发布留下的（$owner，那个进程已经不在了）。" >&2
      echo "确认别的电脑上没有发布在跑（主机名、用户名可能一样）以后删：ssh $host sudo rm -rf $LOCK" >&2
      exit 1
    fi
    if [ -z "$owner" ]; then
      echo "服务器上的发布锁 $LOCK 里没记是谁的（拿到一半就断了的锁，或者有人刚拿到还没写）。等一会儿再发；" >&2
    else
      echo "服务器上有别的发布在跑（锁 $LOCK：$owner）。等它跑完再发；" >&2
    fi
    echo "确定没有别的发布、是上次被强行打断或者断网留下的，先手动删：ssh $host sudo rm -rf $LOCK" >&2
    exit 1
  elif [ "$rc" != 0 ]; then
    echo "拿发布锁时 ssh 出错（连不上、sudo 要密码、磁盘满等，退出码 $rc），什么都没动。锁如果是这次拿到一半留下的，退出时会去放。" >&2
    exit 1
  fi
  lock_confirmed=1
fi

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
# global 线路也指到我们放模型的地方时，只能是同一个文件：清理旧模型只按大陆地址的文件名记引用（四审 6）。
# 「我们放模型的地方」：和大陆地址同一个主机、同一个目录（cn 挪到 CDN 的任意路径也算），或者本服务器（enclavekb.cn、
# 大陆地址的主机）的 /grammar/ 下（cn 挪到 CDN、global 还指着源站）。主机不管 http/https、www、端口、结尾的点；
# 路径先规范化（//、/./、/../），再比（#158 复审 a、b）。带不带 --grammar 都查：不带时照抄线上的 global，
# 每次发布也都清理旧模型（#160 再看 e）。
import posixpath
from urllib.parse import urlsplit, unquote
def host(url):
    h = (urlsplit(url).hostname or "").lower().rstrip(".")
    return h[4:] if h.startswith("www.") else h
def path(url):
    return posixpath.normpath("/" + unquote(urlsplit(url).path).lstrip("/"))
cn, glob = g["urls"]["cn"], g["urls"].get("global", "")
# 带 --grammar 换模型时：global 在我们这里（和大陆地址同一个目录，或者本服务器 /grammar/ 这一层），就必须是大陆那个文件。
# global 线路下完不校验 sha256，指着别的文件（比如不带 sha 的、过渡时那个旧模型）手机会装上旧模型、却记成新版本（#161 再看 1）。
# 不带 --grammar 时照抄线上的 global，手机拿到的东西不变，只怕清理把它删掉：只拦清理真会删的名字
# （wanxiang-lts-zh-hans.*.gram；不带 sha 的、别的名字都不删，#161 复审 4）。
if glob:
    from fnmatch import fnmatchcase
    glob_dir, glob_name = posixpath.split(path(glob))
    same_dir = host(glob) == host(cn) and glob_dir == posixpath.dirname(path(cn))
    our_grammar = host(glob) in {"enclavekb.cn", host(cn)} and glob_dir == "/grammar"
    cleaned = fnmatchcase(glob_name, "wanxiang-lts-zh-hans.*.gram")
    if (same_dir or our_grammar) and (sys.argv[3] or cleaned) and glob_name != name:
        sys.exit("global 线路指到我们放模型的 %s，和大陆线路的 %s 不是同一个文件（%s）" % (glob, name,
                 "下载的人会装上那个文件、却记成这次的版本" if sys.argv[3] else "清理旧模型时会把它删掉"))
print(name, g["sha256"], g["urls"]["cn"], g["size"])' "$DIR/catalog.json" "$tmp/online.json" "$grammar") || { echo "没有上传。" >&2; exit 1; }

updated=$(python3 -c 'import json,sys; print(json.load(open(sys.argv[1]))["updated"])' "$DIR/catalog.json")
if [ "$dry_run" = 1 ]; then
  echo "--dry-run：检查通过，没有上传（清单 $updated，整句模型 $gram_name；本地清单的整句模型一项没改）。"
  exit 0
fi

echo "== 3. 上传：先整句模型"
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
    # 中途出错（sha 不对、断线）时 trap 删掉网站目录里的临时文件，不留 391 MB 的公开文件（四审 5）。
    scp "$grammar" "$host:enclave-grammar.gram.new"
    if ! ssh "$host" "set -e
      sudo mkdir -p $REMOTE_ROOT/grammar
      cd $REMOTE_ROOT/grammar
      trap 'sudo rm -f .$gram_name.tmp' EXIT
      sudo mv -f ~/enclave-grammar.gram.new .$gram_name.tmp
      sudo chown root:root .$gram_name.tmp
      sudo chmod 644 .$gram_name.tmp
      [ \"\$(sha256sum .$gram_name.tmp | cut -d' ' -f1)\" = $gram_sha ] || exit 3
      sudo mv -f .$gram_name.tmp $gram_name"; then
      echo "整句模型传上去以后 sha256 对不上（或者服务器上出错），删掉了；词库和清单都没动。再传一次。" >&2
      exit 1
    fi
  fi
fi
# 动词库文件之前就核对清单里真正写的大陆地址（可能是 CDN）打得开、大小对（三审 2、四审 2）：只依赖模型，模型传完就能查。
if ! check_cn "$gram_cn" "$gram_size"; then
  echo "新清单里整句模型的大陆地址打不开、或者大小不是 $gram_size：$gram_cn。词库和线上清单都没有动。" >&2
  exit 1
fi

# 换清单之前先记引用（四审 1）：服务器上的 $REFERENCED（网站目录外）记着每个按 sha 命名的文件最后一次被线上清单指着的时间。
# 这次的和换清单前线上那个记成现在（先写临时文件再 mv）。这一步没成功就不换清单；换清单以后那一步只删文件、不再改这两条记录，
# 所以换完清单断线、重跑同一条命令时，被换下的那个也已经记成现在了。
# 第一次还没有记录时：已有的按 sha 命名的文件都记成现在（不知道哪份清单还在用它们，14 天后再按规则删）。
# 记录用 sudo 读写；读不了就停，不当成「没有记录」（四审 3、4）。
echo "== 记下线上清单指着的模型"
ssh "$host" "set -e
  now=\$(date +%s)
  sudo mkdir -p \$(dirname $REFERENCED)
  if sudo test -e $REFERENCED; then
    old=\$(sudo cat $REFERENCED)
  else
    old=\$(cd $REMOTE_ROOT/grammar 2>/dev/null && for f in wanxiang-lts-zh-hans.*.gram; do [ -e \"\$f\" ] && echo \"\$f \$now\"; done; true)
  fi
  { printf '%s\n' \"\$old\" | awk -v a='$gram_name' -v b='$online_gram' 'NF == 2 && \$1 != a && \$1 != b'
    echo '$gram_name' \$now
    [ '$online_gram' = '$gram_name' ] || echo '$online_gram' \$now
  } | sudo tee $REFERENCED.tmp > /dev/null
  sudo mv -f $REFERENCED.tmp $REFERENCED"

echo "== 词库文件"
ssh "$host" "mkdir -p ~/$STAGING"
rsync -av --delete --exclude catalog.json "$DIR/" "$host:$STAGING/"
ssh "$host" "set -e
  sudo mkdir -p $REMOTE_ROOT/dicts/builtin
  cd ~/$STAGING
  for f in \$(find . -type f); do sudo install -m 644 \"\$f\" \"$REMOTE_ROOT/dicts/\$f\"; done"
echo "== 清单"
scp "$DIR/catalog.json" "$host:enclave-catalog.json.new"
ssh "$host" "set -e
  sudo install -m 644 ~/enclave-catalog.json.new $REMOTE_ROOT/dicts/.catalog.json.tmp
  sudo mv -f $REMOTE_ROOT/dicts/.catalog.json.tmp $REMOTE_ROOT/dicts/catalog.json
  rm -f ~/enclave-catalog.json.new"
# 清单换好以后删旧模型（三审 1）：14 天内被线上清单指过的都留着（拿着那几份清单的手机还在下、或者暂停着），别的删掉，
# 从没被指过的（比如上次传完、写引用记录之前就失败了）也删；写完引用记录、换清单之前失败的，记录里有它，留 14 天。这次的和被换下的那个上面已经记成现在。同一个模型再发一次、连着换两次模型，
# 上一个都还留着。不带 sha 的 wanxiang-lts-zh-hans.gram 不动（见文件头）。上传中断留下的临时文件，10 分钟没动过的都删（四审 5、复审小问题 3）；有发布锁挡着，不会是另一个正在跑的发布的（#158 复审 c）；10 分钟是给 Ctrl-C 以后服务器上还在跑的那条命令留的（#160 再看 h）。
ssh "$host" "set -e
  cd $REMOTE_ROOT/grammar
  keep=\$((\$(date +%s) - $KEEP_DAYS * 86400))
  rec=\$(sudo cat $REFERENCED)
  for f in wanxiang-lts-zh-hans.*.gram; do
    [ -e \"\$f\" ] || continue
    case \"\$f\" in '$gram_name'|'$online_gram') continue ;; esac
    at=\$(printf '%s\n' \"\$rec\" | awk -v f=\"\$f\" '\$1 == f { t = \$2 } END { print t }')
    if [ -z \"\$at\" ] || [ \"\$at\" -lt \$keep ]; then sudo rm -f -- \"\$f\"; echo \"删掉旧模型：\$f\"; fi
  done
  sudo find . -maxdepth 1 -name '.wanxiang-lts-zh-hans.*.gram.tmp' -mmin +10 -print -delete
  printf '%s\n' \"\$rec\" | awk 'NF == 2 { if (system(\"test -e \" \$1) == 0) print }' | sudo tee $REFERENCED.tmp > /dev/null
  sudo mv -f $REFERENCED.tmp $REFERENCED"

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
