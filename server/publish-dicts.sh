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
# 不带 --grammar 时 global 线路的检查在第 0 步做；带 --grammar 时在第 2 步按新清单做（见 GRAMMAR_PY）。
# 退出码：0 发布好了（或 --dry-run 通过）；64 参数不对（不用 2：rsync、bash 语法错也会返回 2，#270 复审 P4）；120 发布做完了、这次拿的发布锁却没放掉（不用 3：rsync 自己会返回 3，
# 0.99 复审 N8）；别的非 0 是停下了、什么都没改或没传完（1，或者出错那条命令自己的退出码），锁没放掉时照样打出提示。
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
    -*) echo "不认识的选项：$1" >&2; exit 64 ;;
    *) host=$1; shift ;;
  esac
done

if [ -z "$blocklist" ] || [ ! -f "$blocklist" ]; then
  echo "要给 --blocklist（项目文件 compliance/blocklist/敏感词表.txt）。没过敏感词表不能发布。" >&2
  exit 64
fi
if [ -z "$host" ] && [ "$dry_run" = 0 ]; then
  echo "要给 ssh 主机（比如 ubuntu@enclavekb.cn），或者加 --dry-run 只检查。" >&2
  exit 64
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
# 用户@主机 只留字母数字和 @._: -：引号之类会弄断服务器上的命令，留下没有 owner 的锁（#161 小问题 2）。
me="$(printf '%s@%s' "$(id -un)" "$(hostname)" | tr -cd 'A-Za-z0-9@._: -') pid "
# 最后记上脚本名：判断旧锁时看那个进程是不是它（改了名的副本也认得出，0.99 复审 N7）。
script_name=$(basename "$0" | tr -cd 'A-Za-z0-9._-')
lock_owner="$me$$ $(date '+%F %T') $script_name"
# 服务器上跑的每一步都带这个记号（见 remote）。Ctrl-C、关终端时本机的 ssh 断了，服务器上那条命令没有终端、收不到 HUP，
# 可能还在跑：放锁前先等它跑完，不然别人能在它跑完之前拿到锁（#161 小问题 14）。
STEP=enclave-publish-step
# pgrep 用 [e]nclave-publish-step：放锁那条命令自己的命令行里没有连着的记号，不会找到自己。
STEP_RE="[${STEP:0:1}]${STEP:1}"
# 最后一行 exit \$?：带出那条命令自己的成败（不带 set -e 的命令失败时也不当成功，0.99 复审 N3），又不让 bash 把最后
# 一条命令直接 exec 掉（那样命令行里就没有记号了）。
remote() {
  ssh "$host" ": $STEP
$1
exit \$?"
}
locked=0
lock_confirmed=0
# 放锁：sudo 本身出错（11）、锁不是这次拿的（10）、这次被打断的命令 30 秒还没跑完（13）、锁已经不在了（14）、连不上或断了
# （255）分开说。锁不在了：没确认拿到的（拿锁那一步就没建成）不用说；确认拿到的是中途被人删了（0.99 复审 N5）。
# 读 owner 和看锁在不在之间锁被放掉，也按「不在了」算，不报空 owner（N10）。
# 不加 BatchMode：用密码登录的人前面每一步都输了密码，放锁也要能输；连不上最多等 10 秒，连上以后断了 10 秒左右也会放弃，
# 不卡住退出（#160 再看 a、b、d，#161 复审 1）。这次确认拿到的锁没放掉时返回 1（#161 小问题 15）。
release_lock() {
  [ "$locked" = 1 ] || return 0
  local rc=0 who
  ssh -o ConnectTimeout=10 -o ServerAliveInterval=5 -o ServerAliveCountMax=2 "$host" "sudo true || exit 11
    owner=\$(sudo cat $LOCK/owner 2>/dev/null)
    sudo test -d $LOCK || exit 14
    [ \"\$owner\" = '$lock_owner' ] || { printf '%s' \"\$owner\"; exit 10; }
    for i in \$(seq 30); do pgrep -u \"\$(id -un)\" -f '$STEP_RE' > /dev/null || break; sleep 1; done
    pgrep -u \"\$(id -un)\" -f '$STEP_RE' > /dev/null && exit 13
    sudo rm -rf $LOCK" > "$tmp/lock-owner" 2> "$tmp/lock-err" || rc=$?
  [ "$rc" = 0 ] && return 0
  [ "$rc" = 14 ] && [ "$lock_confirmed" = 0 ] && return 0
  [ -s "$tmp/lock-err" ] && sed 's/^/  ssh：/' "$tmp/lock-err" >&2
  if [ "$rc" = 14 ]; then
    echo "这次拿的发布锁 $LOCK 中途被删掉了（现在没有锁）。这次发布期间可能有别人也在发布：核对一下线上清单。" >&2
  elif [ "$rc" = 10 ]; then
    if [ -s "$tmp/lock-owner" ]; then
      who="现在是「$(cat "$tmp/lock-owner")」的"
    elif [ "$lock_confirmed" = 0 ]; then
      # 锁目录建好、owner 还没写进去时连接断了（#161 复审 5）：这次的 owner 没确认写进去，多半是这次拿到一半的（#161 小问题 3）。
      echo "服务器上的发布锁 $LOCK 里没记是谁的，多半是这次拿到一半的。它不会自己消失，确认没有别的发布在跑以后删：ssh $host sudo rm -rf $LOCK" >&2
      return 0
    else
      who="里没记是谁的（别人刚拿到、还没写进去，或者别人拿到一半断了留下的；后一种不会自己消失，确认没有别的发布在跑以后删：ssh $host sudo rm -rf $LOCK）"
    fi
    if [ "$lock_confirmed" = 1 ]; then
      echo "这次拿的发布锁 $LOCK 中途被删掉了，锁$who，没动它。这次发布期间可能有别人也在发布：核对一下线上清单。" >&2
    else
      echo "服务器上的发布锁 $LOCK $who，不是这次拿的，没动它。" >&2
    fi
  elif [ "$lock_confirmed" = 0 ]; then
    # 拿锁那一步就出错了：多半根本没拿到，锁可能是别人的（#161 复审 2）。
    echo "拿锁那一步没确认，放锁也没成（退出码 $rc）。服务器上可能留下了这次拿到一半的锁：先看是谁的" >&2
    echo "  ssh $host sudo cat $LOCK/owner" >&2
    echo "是「$lock_owner」（这次的）才删：ssh $host sudo rm -rf $LOCK" >&2
  elif [ "$rc" = 13 ]; then
    echo "服务器上这次发布被打断的命令 30 秒了还没跑完，没放发布锁 $LOCK。等它跑完（ssh $host \"pgrep -af '$STEP_RE'\" 什么都不列）再删：ssh $host sudo rm -rf $LOCK" >&2
  elif [ "$rc" = 255 ]; then
    # 远端的 rm 可能已经做了、回来的路上断的（#161 小问题 5）。
    echo "放锁时连接断了（退出码 255），不确定服务器上这次拿的发布锁 $LOCK 放没放掉。连得上以后先看还在不在、是谁的：" >&2
    echo "  ssh $host sudo cat $LOCK/owner" >&2
    echo "还是「$lock_owner」（这次的）就删：ssh $host sudo rm -rf $LOCK" >&2
  else
    echo "没放掉服务器上这次拿的发布锁 $LOCK（sudo 出错，退出码 $rc），下次发布会被它挡住。" >&2
    echo "看一眼 owner 还是「$lock_owner」，是就删：ssh $host sudo rm -rf $LOCK" >&2
  fi
  [ "$lock_confirmed" = 0 ]
}
on_exit() {
  local status=$?
  # 放锁这一路什么都不能把它打断（#270 复审 P1、P2）：关了终端、`| tee` 时 Ctrl-C 把 tee 也杀了，往 stderr 写会出错，
  # set -e 下这里会直接退出、锁留在服务器上；再按 Ctrl-C、关终端、kill 也不打断（ssh 继承忽略）。
  set +e
  trap '' INT HUP TERM PIPE
  # 被打断（Ctrl-C、关终端、kill）或者连接断了：服务器上的命令可能还在跑，放锁前要等它（最多 30 秒），先说一声，
  # 别让人以为卡住了（0.99 复审 N6）。本地检查没通过这类停下不说（服务器上没东西在跑，#270 复审 P8）。
  if [ "$locked" = 1 ]; then
    case "$status" in 129|130|143|255) echo "放服务器上的发布锁（这次在服务器上的命令要是还在跑，先等它跑完，最多 30 秒）……" >&2 || true ;; esac
  fi
  # 发布成功了、这次确认拿到的锁却没放掉：退出码 120，别当成一切正常（#161 小问题 15，N8）。
  if ! release_lock && [ "$status" = 0 ]; then status=120; fi
  restore_local_grammar
  rm -rf "$tmp"
  exit "$status"
}
trap on_exit EXIT
# Ctrl-C、关终端、kill：照常走 on_exit 放锁。
trap 'exit 130' INT
trap 'exit 129' HUP
trap 'exit 143' TERM

if [ "$dry_run" = 0 ]; then
  echo "== 拿服务器上的发布锁"
  # 先当作拿到了：远端 mkdir 成功以后连接才断的话，退出时也会去放（只删自己写的那把，不是自己的不动，#160 复审 2）。
  # mkdir 失败时锁又不在了（别人刚好放锁），再试一次（#161 复审 6）。
  # 远端第一行先回一句 connected：没收到就是根本没连上（登录失败、连不上），锁没动，退出时不再去放（#161 小问题 4）。
  # 12：锁没建（sudo 出错、建上层目录失败、两次都没建成、写 owner 失败后删掉了），退出时也不去放。
  # 10：别人的锁，顺便把 owner 打出来，不再连第二次去读（第二次连不上会当成「没有 owner」，#161 小问题 6、9）。
  # 先读 owner 再看锁还在不在：读的时候锁刚好被放掉，就再拿一次，不报空 owner（0.99 复审 N10）。
  locked=1
  rc=0
  ssh "$host" "echo connected
    sudo mkdir -p $(dirname $LOCK) || exit 12
    take() {
      sudo mkdir $LOCK 2>/dev/null && return 0
      o=\$(sudo cat $LOCK/owner 2>/dev/null)
      sudo test -d $LOCK || return 1
      printf 'owner:%s\n' \"\$o\"
      exit 10
    }
    take || take || exit 12
    echo '$lock_owner' | sudo tee $LOCK/owner > /dev/null || { sudo rm -rf $LOCK && exit 12; exit 11; }" > "$tmp/take" || rc=$?
  if [ "$rc" = 10 ]; then
    locked=0
    owner=$(sed -n 's/^owner://p' "$tmp/take")
    # 锁看起来是本机、本用户、进程已经不在的那次发布留下的（比如上次断网退出时没放掉）（#160 再看 a）。进程号可能被别的
    # 程序复用了，所以还要看它是不是锁里记的那个脚本（#161 小问题 13）；老格式的锁没记脚本名（最后一项是时间），
    # 按 publish-dicts.sh 看（N7）。ps 看到的命令行按记名字时同样的规则过滤再比：名字带空格的副本（Finder 复制出来的
    # 「publish-dicts copy.sh」）记下的名字没有空格（#270 复审 P3）。两台电脑的用户名、主机名可能一样（都叫 localhost），所以还是要确认没有别的发布在跑（#161 复审 3）。
    pid=${owner#"$me"}; pid=${pid%% *}
    owner_script=${owner##* }
    case "$owner_script" in *:*|"") owner_script=publish-dicts.sh ;; esac
    if [ "${owner#"$me"}" != "$owner" ] && [ -n "$pid" ] \
       && ! { kill -0 "$pid" 2>/dev/null && ps -p "$pid" -o command= 2>/dev/null | tr -cd 'A-Za-z0-9._-' | grep -qF -- "$owner_script"; }; then
      echo "服务器上的发布锁 $LOCK 看起来是这台电脑上一次发布留下的（$owner，那个发布已经不在跑了）。" >&2
      echo "确认别的电脑上没有发布在跑（主机名、用户名可能一样）以后删：ssh $host sudo rm -rf $LOCK" >&2
      exit 1
    fi
    if [ -z "$owner" ]; then
      echo "服务器上的发布锁 $LOCK 里没记是谁的：可能有人刚拿到、还没写进去（过几秒再发就能看到是谁），" >&2
      echo "也可能是上次拿到一半就断了留下的，这种不会自己消失。" >&2
    else
      echo "服务器上有别的发布在跑（锁 $LOCK：$owner）。等它跑完再发；" >&2
    fi
    echo "确定没有别的发布、是上次被强行打断或者断网留下的，先手动删：ssh $host sudo rm -rf $LOCK" >&2
    exit 1
  elif [ "$rc" = 12 ]; then
    locked=0
    echo "拿发布锁时服务器上出错（sudo 要密码、磁盘满等，退出码 12），锁没建，什么都没动。" >&2
    exit 1
  elif [ "$rc" = 255 ] && ! grep -qx connected "$tmp/take"; then
    locked=0
    echo "连不上服务器或者登录失败（退出码 255），什么都没动。" >&2
    exit 1
  elif [ "$rc" != 0 ]; then
    echo "拿发布锁时 ssh 出错（连接断了、sudo 出错等，退出码 $rc），什么都没动。锁如果是这次拿到一半留下的，退出时会去放。" >&2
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

# 整句模型地址的检查，第 0 步和第 2 步共用。
GRAMMAR_PY='
import posixpath, re, sys
from fnmatch import fnmatchcase
from urllib.parse import urlsplit, unquote

def parts(url):
    """主机（不管 http/https、www、端口、结尾的点）和规范化的路径（先 URL 解码，再去掉 //、/./、/../，#158 复审 a、b）。"""
    try:
        u = urlsplit(url)
        h = (u.hostname or "").lower().rstrip(".")
    except ValueError as e:
        # 比如 http://[::1/x：说哪个地址不对，不打 Python 报错栈（#161 小问题 12）。
        sys.exit("地址写得不对：%s（%s）" % (url, e))
    return (h[4:] if h.startswith("www.") else h), posixpath.normpath("/" + unquote(u.path).lstrip("/"))

def file_name(cn):
    """大陆地址的文件名：按解码以后的路径取，和 global 那边一样算（%2E 这类转义不会把同一个文件判成两个，#161 小问题 11）。
    要放进服务器上的命令，只许字母数字和 ._-。"""
    name = posixpath.basename(parts(cn)[1])
    if not re.fullmatch(r"[A-Za-z0-9._-]+", name):
        sys.exit("大陆地址的文件名 %r 里有字母数字和 ._- 以外的字符：%s" % (name, cn))
    return name

def global_problem(cn, glob, strict):
    """global 线路也指到我们放模型的地方时，只能是大陆那个文件：清理旧模型只按大陆地址的文件名记引用（四审 6）。
    「我们放模型的地方」：和大陆地址同一个主机、同一个目录（cn 挪到 CDN 的任意路径也算），或者本服务器（enclavekb.cn、
    大陆地址的主机）的 /grammar/ 下（cn 挪到 CDN、global 还指着源站）。
    strict（带 --grammar 换模型）：global 线路下完不校验 sha256，指着别的文件（比如不带 sha 的、过渡时那个旧模型）手机会
    装上它、却记成新版本（#161 再看 1）；/grammar/ 下面的子目录也算（#161 小问题 8）。
    不带 --grammar：照抄线上的 global，手机拿到的东西不变，只怕清理把它删掉，只拦清理真会删的（/grammar/ 这一层的
    wanxiang-lts-zh-hans.*.gram；不带 sha 的、别的名字都不删，#161 复审 4）。"""
    if not glob:
        return None
    cn_host, cn_path = parts(cn)
    g_host, g_path = parts(glob)
    g_dir, g_name = posixpath.split(g_path)
    name = posixpath.basename(cn_path)
    ours = g_host in {"enclavekb.cn", cn_host}
    same_dir = g_host == cn_host and g_dir == posixpath.dirname(cn_path)
    in_grammar = ours and g_dir == "/grammar"
    if strict:
        under_grammar = ours and (g_dir + "/").startswith("/grammar/")
        if (same_dir or under_grammar) and not ((same_dir or in_grammar) and g_name == name):
            return "global 线路指到我们放模型的 %s，和大陆线路的 %s 不是同一个文件（下载的人会装上那个文件、却记成这次的版本）" % (glob, name)
    elif (same_dir or in_grammar) and fnmatchcase(g_name, "wanxiang-lts-zh-hans.*.gram") and g_name != name:
        return "线上清单的 global 线路指到我们放模型的 %s，和大陆线路的 %s 不是同一个文件，清理旧模型时会把它删掉" % (glob, name)
    return None
'

echo "== 0. 拉线上清单（整句模型一项以它为准）"
if ! curl -fsS -H 'Cache-Control: no-cache' -o "$tmp/online.json" https://enclavekb.cn/dicts/catalog.json; then
  echo "拉不到线上清单，什么都没改。看一下 https://enclavekb.cn/dicts/catalog.json。" >&2
  exit 1
fi
# 不带 --grammar 时照抄线上的整句模型一项，global 检查就在这里做，不等重建完词库（#161 小问题 7）。
if ! python3 -c "$GRAMMAR_PY"'
import json
try:
    g = json.load(open(sys.argv[1]))["grammar"]
    cn, size, sha = g["urls"]["cn"], g["size"], g["sha256"]
except Exception:
    sys.exit("线上清单里没有整句模型一项（或者格式不对）。看一下 https://enclavekb.cn/dicts/catalog.json。")
name = file_name(cn)
if not sys.argv[2]:
    problem = global_problem(cn, g["urls"].get("global", ""), False)
    if problem:
        sys.exit(problem + "。\n用线上那个模型文件重发一次，把 global 改成 GitHub 上游地址或者大陆线路那个文件："
                 "--grammar <同一个模型> --grammar-global-url <新地址>")
print(name, cn, size, sha)' "$tmp/online.json" "$grammar" > "$tmp/online-grammar"; then
  echo "什么都没改。" >&2
  exit 1
fi
read -r online_gram online_cn online_size online_sha < "$tmp/online-grammar"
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
# 清单里的整句模型：带 --grammar 时文件名必须是按 sha 起的，global 照严格的规则查；不带时必须和线上的一模一样（复审 2），
# global 第 0 步已经查过。
read -r gram_name gram_sha gram_cn gram_size < <(python3 -c "$GRAMMAR_PY"'
import json
g = json.load(open(sys.argv[1]))["grammar"]
online = json.load(open(sys.argv[2]))["grammar"]
name = file_name(g["urls"]["cn"])
if sys.argv[3]:
    if name != "wanxiang-lts-zh-hans.%s.gram" % g["sha256"][:8]:
        sys.exit("清单里整句模型的文件名 %s 和 sha256 %s… 对不上" % (name, g["sha256"][:8]))
    problem = global_problem(g["urls"]["cn"], g["urls"].get("global", ""), True)
    if problem:
        sys.exit(problem)
elif g != online:
    sys.exit("没给 --grammar，清单里的整句模型却和线上的不一样")
print(name, g["sha256"], g["urls"]["cn"], g["size"])' "$DIR/catalog.json" "$tmp/online.json" "$grammar") || { echo "没有上传。" >&2; exit 1; }

updated=$(python3 -c 'import json,sys; print(json.load(open(sys.argv[1]))["updated"])' "$DIR/catalog.json")
if [ "$dry_run" = 1 ]; then
  echo "--dry-run：检查通过，没有上传（清单 $updated，整句模型 $gram_name；本地清单的整句模型一项没改）。"
  exit 0
fi

echo "== 3. 上传：先整句模型"
if [ -n "$grammar" ] && [ "$online_gram" = "wanxiang-lts-zh-hans.gram" ]; then
  # 过渡这次：不带 sha 的文件以后永远不变，拿着过渡前清单的手机校验的是线上清单的 sha256，先核对它就是那个文件（三审 3）。
  if [ "$(remote "sha256sum $REMOTE_ROOT/grammar/wanxiang-lts-zh-hans.gram 2>/dev/null | cut -d' ' -f1")" != "$online_sha" ]; then
    echo "服务器上不带 sha 的 wanxiang-lts-zh-hans.gram 和线上清单的 sha256（${online_sha:0:8}…）对不上，拿着线上清单的手机现在就校验不过。" >&2
    echo "先把对的模型放成这个文件（sha256 要等于线上清单的），再发。什么都没改。" >&2
    exit 1
  fi
fi
if [ -n "$grammar" ]; then
  echo "== 整句模型：$gram_name"
  # 服务器上已经有这个文件、sha256 也对（比如同一个模型再发一次）就不再传 391 MB。
  if [ "$(remote "sha256sum $REMOTE_ROOT/grammar/$gram_name 2>/dev/null | cut -d' ' -f1")" = "$gram_sha" ]; then
    echo "服务器上已经有这个模型，不再上传。"
  else
    # 不放进 ~/$STAGING：那里每次 rsync --delete 会被清掉。传上去以后 mv 过去（不再复制一份）；改名前在服务器上核对 sha256。
    # 中途出错（sha 不对、断线）时 trap 删掉网站目录里的临时文件，不留 391 MB 的公开文件（四审 5）。
    scp "$grammar" "$host:enclave-grammar.gram.new"
    if ! remote "set -e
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
remote "set -e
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
remote "mkdir -p ~/$STAGING"
rsync -av --delete --exclude catalog.json "$DIR/" "$host:$STAGING/"
remote "set -e
  sudo mkdir -p $REMOTE_ROOT/dicts/builtin
  cd ~/$STAGING
  for f in \$(find . -type f); do sudo install -m 644 \"\$f\" \"$REMOTE_ROOT/dicts/\$f\"; done"
echo "== 清单"
scp "$DIR/catalog.json" "$host:enclave-catalog.json.new"
remote "set -e
  sudo install -m 644 ~/enclave-catalog.json.new $REMOTE_ROOT/dicts/.catalog.json.tmp
  sudo mv -f $REMOTE_ROOT/dicts/.catalog.json.tmp $REMOTE_ROOT/dicts/catalog.json
  rm -f ~/enclave-catalog.json.new"
# 清单换好以后删旧模型（三审 1）：14 天内被线上清单指过的都留着（拿着那几份清单的手机还在下、或者暂停着），别的删掉，
# 从没被指过的（比如上次传完、写引用记录之前就失败了）也删；写完引用记录、换清单之前失败的，记录里有它，留 14 天。这次的和被换下的那个上面已经记成现在。同一个模型再发一次、连着换两次模型，
# 上一个都还留着。不带 sha 的 wanxiang-lts-zh-hans.gram 不动（见文件头）。上传中断留下的临时文件，10 分钟没动过的都删（四审 5、复审小问题 3）；有发布锁挡着，不会是另一个正在跑的发布的（#158 复审 c）；10 分钟是给 Ctrl-C 以后服务器上还在跑的那条命令留的（#160 再看 h）。
remote "set -e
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
