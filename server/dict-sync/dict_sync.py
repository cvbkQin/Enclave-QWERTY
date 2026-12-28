#!/usr/bin/env python3
"""从 GitHub 拉热门词库，装到 enclavekb.cn 的 /dicts/。在服务器上由 systemd 每天跑一次，只用标准库。

  sudo python3 dict_sync.py --check    只下载和核对，不改网站上的文件
  sudo python3 dict_sync.py            有新版就装
  python3 dict_sync.py pack <来源目录> <发布目录>   （在开发电脑上）整理出要推到发布分支的文件

发布分支的 dicts/ 里有 catalog.json、清单列出的词库、LICENSE-*.txt，和一份 SHA256SUMS（列出其余所有文件）。

规则：
- 全部文件下载完、SHA256SUMS 和 catalog.json 两边都对得上，才动网站目录；任何一步不对就停，网站保持原样。
- 只升不降：GitHub 的 updated 不比线上新就不装。整句模型一项必须和线上一样（换模型走 publish-dicts.sh）。
- 词库文件先换，catalog.json 最后换；换之前备份，中途出错放回去。
- 和 publish-dicts.sh 用同一把发布锁，不会同时改。
退出码：0 装好了或者不用装；1 停下了；75 有别的发布在跑，下次再试。
"""
import argparse
import datetime
import fcntl
import hashlib
import http.client
import io
import json
import os
import re
import shutil
import sys
import tarfile
import tempfile
import time
import urllib.error
import urllib.request
from pathlib import Path

# 平时下整个发布分支的压缩包：一次提交一个包，清单和词库一定是同一版。2026-12-28 在服务器上实测，
# codeload 约 60 KB/s 能下，raw.githubusercontent.com 连不上，cdn.jsdelivr.net 约 600 KB/s。
TARBALL = "https://codeload.github.com/cvbkQin/Enclave-QWERTY/tar.gz/dict-release"
# 压缩包下不来时逐个下。jsDelivr 不是 GitHub，只用来下词库文件：SHA256SUMS 只从 GitHub 拿，对不上就不用。
CDN_BASE = "https://cdn.jsdelivr.net/gh/cvbkQin/Enclave-QWERTY@dict-release/dicts/"
RAW_BASE = "https://raw.githubusercontent.com/cvbkQin/Enclave-QWERTY/dict-release/dicts/"
API_BASE = "https://api.github.com/repos/cvbkQin/Enclave-QWERTY/contents/dicts/"
SITE = "/var/www/enclavekb/dicts"
STATE = "/var/lib/enclavekb"
OWNER = "enclave-dict-sync"
NAME = re.compile(r"(builtin/)?ext_[a-z0-9_]+\.dict\.yaml|LICENSE-[A-Za-z0-9-]+\.txt|catalog\.json")
MAX_FILE = 20 * 1024 * 1024
MAX_TOTAL = 200 * 1024 * 1024
# 每隔这么多秒至少要下到这么多字节，不然当成卡住，断开重连。
STALL_SECONDS, STALL_BYTES = 30, 64 * 1024
TARBALL_ATTEMPTS = 4
TARBALL_REUSE = 3600
MAX_FILES = 500
KEEP_BACKUPS = 5
ATTEMPTS = 6


class Stop(Exception):
    pass


def digest(data):
    return hashlib.sha256(data).hexdigest()


def read(path):
    try:
        return Path(path).read_bytes()
    except FileNotFoundError:
        return None


def stamp(catalog):
    try:
        value = datetime.datetime.fromisoformat(catalog["updated"])
    except (KeyError, TypeError, ValueError):
        raise Stop("清单的 updated 不是时间") from None
    if value.tzinfo is None:
        raise Stop("清单的 updated 没有时区")
    return value


def parse_sums(data):
    sums = {}
    for line in data.decode("utf-8").splitlines():
        match = re.fullmatch(r"([0-9a-f]{64})  (\S+)", line)
        # 文件名会拼进网站目录的路径，只认固定的几种写法。
        if not match or not NAME.fullmatch(match[2]) or match[2] in sums:
            raise Stop(f"SHA256SUMS 有不认识的一行：{line[:120]!r}")
        sums[match[2]] = match[1]
    if "catalog.json" not in sums or len(sums) > MAX_FILES:
        raise Stop("SHA256SUMS 里没有 catalog.json，或者文件太多")
    return sums


def parse_catalog(data):
    try:
        catalog = json.loads(data)
        entries = catalog["dicts"] + catalog["builtinUpdates"]
        if catalog["schema"] != 2 or not catalog["dicts"] or not isinstance(catalog["grammar"], dict):
            raise ValueError
        files = {}
        for entry in entries:
            name = entry["url"].partition("?")[0]
            if entry["url"] != f"{name}?v={entry['sha256'][:8]}" or name in files:
                raise ValueError
            files[name] = (entry["sha256"], entry["size"])
    except (ValueError, KeyError, TypeError, AttributeError):
        raise Stop("catalog.json 的格式不对") from None
    stamp(catalog)
    return catalog, files


def version_key(entry):
    """版本号「2026-12-16.2」：日期，同一天第几次。"""
    match = re.fullmatch(r"(\d{4}-\d\d-\d\d)(?:\.(\d+))?", str(entry.get("version")))
    if not match:
        raise Stop(f"{entry.get('id')} 的版本号写得不对：{entry.get('version')}")
    return match[1], int(match[2] or 1)


def check_versions(new, old):
    """内容变了的词库，版本号必须更大：App 不装版本更旧的。撤词、回退也要用新版本号发。"""
    for key in ("dicts", "builtinUpdates"):
        before = {entry["id"]: entry for entry in old[key]}
        for entry in new[key]:
            last = before.get(entry["id"])
            if last and last["sha256"] != entry["sha256"] and version_key(entry) <= version_key(last):
                raise Stop(f"{entry['id']} 内容变了，版本号 {entry['version']} 却不比原来的 {last['version']} 新")


def verify(sums, catalog_files, sizes):
    """清单和 SHA256SUMS 说的是同一批文件。sizes：文件名 → 实际大小。"""
    listed = {n for n in sums if n.endswith(".dict.yaml")}
    if listed != set(catalog_files):
        raise Stop(f"清单和 SHA256SUMS 的词库不一样：{sorted(listed ^ set(catalog_files))[:5]}")
    for name, (sha, size) in catalog_files.items():
        if sums[name] != sha or sizes[name] != size:
            raise Stop(f"{name} 和清单写的 sha256 或大小不一样")


def receive(url, name, data=b"", headers=None):
    """下一次。返回（内容，断开的原因或 None）：断了也把已经下到的带回去。慢的时候报进度。"""
    headers = {"User-Agent": OWNER, "Cache-Control": "no-cache", **(headers or {})}
    if data:
        headers["Range"] = f"bytes={len(data)}-"
    try:
        with urllib.request.urlopen(urllib.request.Request(url, headers=headers), timeout=20) as response:
            if response.status != 206 or not (response.headers.get("Content-Range") or "").startswith(f"bytes {len(data)}-"):
                data = b""  # 不支持续传，从头来
            length = response.headers.get("Content-Length")
            expected = len(data) + int(length) if length else None
            mark, size = time.monotonic(), len(data)
            while chunk := response.read1(65536):
                data += chunk
                if len(data) > MAX_FILE:
                    raise Stop(f"文件太大：{name}")
                if time.monotonic() - mark >= STALL_SECONDS:
                    if len(data) - size < STALL_BYTES:
                        raise OSError("太慢，当成卡住")
                    print(f"  {name}：已下 {len(data) // 1024} KB", flush=True)
                    mark, size = time.monotonic(), len(data)
        if expected is not None and len(data) != expected:
            raise OSError("没下完")
        return data, None
    except (OSError, http.client.HTTPException, ValueError) as error:  # URLError、超时、断开都是 OSError
        return data, error


def fetch(bases, name, query=""):
    """几条线路轮着试，断了从断的地方接着下。内容对不对由调用的地方按 sha256 查。"""
    data, missing = b"", set()
    for attempt in range(ATTEMPTS):
        base = bases[attempt % len(bases)]
        if base in missing:
            continue
        api = base.startswith("https://api.github.com/")
        url = base + name + ("?ref=dict-release" if api else query)
        host = url.split("/")[2]
        data, error = receive(url, name, data, {"Accept": "application/vnd.github.raw+json"} if api else None)
        if error is None:
            return data
        code = error.code if isinstance(error, urllib.error.HTTPError) else None
        if code == 416:
            data = b""
        if code == 404:
            missing.add(base)
        print(f"  {name} 从 {host} 没下完（{error}），已有 {len(data) // 1024} KB", flush=True)
        if len(missing) == len(set(bases)):
            break
        time.sleep(min(2 * (attempt + 1), 15))
    raise Stop(f"下载失败：{name}")


def unpack(data):
    """压缩包里 dicts/ 下面的文件：文件名 → 内容。只在内存里读，不解到磁盘上。"""
    files, total = {}, 0
    with tarfile.open(fileobj=io.BytesIO(data), mode="r:gz") as tar:
        for member in tar:
            name = member.name.partition("/dicts/")[2]
            if not member.isfile() or not (NAME.fullmatch(name) or name == "SHA256SUMS"):
                continue
            total += member.size
            if member.size > MAX_FILE or total > MAX_TOTAL or len(files) > MAX_FILES:
                raise Stop("压缩包里的文件太大或者太多")
            files[name] = tar.extractfile(member).read()
    if "SHA256SUMS" not in files:
        raise Stop("压缩包里没有 SHA256SUMS")
    return files


def fetch_tarball(url, saved):
    """下不来返回 None，换逐个下。--check 下好的留着，一小时内正式更新时直接用。"""
    try:
        if time.time() - saved.stat().st_mtime < TARBALL_REUSE:
            return unpack(saved.read_bytes())
    except (OSError, EOFError, tarfile.TarError, Stop):
        pass
    for attempt in range(TARBALL_ATTEMPTS):
        print(f"从 GitHub 下载词库压缩包（约 6 MB，第 {attempt + 1} 次）", flush=True)
        data, error = receive(url, "压缩包")
        if error is None:
            try:
                files = unpack(data)
                write(saved, data)
                return files
            except (OSError, EOFError, tarfile.TarError) as broken:
                error = broken
        print(f"  没下完（{error}）", flush=True)
        time.sleep(2 * (attempt + 1))
    print("压缩包下不来，改成逐个下载", flush=True)
    return None


def write(path, data):
    """先写临时文件再改名：任何时候读到的都是完整文件。"""
    path.parent.mkdir(parents=True, exist_ok=True)
    fd, temp = tempfile.mkstemp(dir=path.parent, prefix=f".{path.name}.")
    try:
        with os.fdopen(fd, "wb") as file:
            file.write(data)
            file.flush()
            os.fsync(file.fileno())
        os.chmod(temp, 0o644)
        os.replace(temp, path)
    except BaseException:
        Path(temp).unlink(missing_ok=True)
        raise


class PublishLock:
    """publish-dicts.sh 的那把锁（mkdir）。本脚本自己由 flock 保证只跑一个，所以看到自己留下的旧锁可以接着用。"""

    def __init__(self, state):
        self.path = Path(state) / "publish.lock"

    def __enter__(self):
        try:
            self.path.mkdir()
        except FileExistsError:
            owner = (read(self.path / "owner") or b"").decode("utf-8", "replace").strip()
            if not owner.startswith(OWNER + " "):
                print(f"有别的发布在跑（{owner or '没记是谁'}），这次不装。锁：{self.path}", file=sys.stderr)
                raise SystemExit(75) from None
        (self.path / "owner").write_text(f"{OWNER} pid {os.getpid()} {time.strftime('%F %T')} dict_sync.py\n")
        return self

    def __exit__(self, *_):
        shutil.rmtree(self.path, ignore_errors=True)


def install(site, state, files):
    """files：文件名 → 内容，只含要换的。先备份，catalog.json 最后换，出错全部放回去。"""
    order = sorted(files, key=lambda n: (n == "catalog.json", n))
    backups = Path(state) / "dict-sync" / "backups"
    backup = backups / time.strftime("%Y%m%d-%H%M%S")
    backup.mkdir(parents=True)
    old = {name: read(site / name) for name in order}
    for name, data in old.items():
        if data is not None:
            write(backup / name, data)
    done = []
    try:
        for name in order:
            done.append(name)
            write(site / name, files[name])
        for name in order:
            if read(site / name) != files[name]:
                raise OSError(f"{name} 写进去以后不一样")
    except BaseException:
        # 清单先放回去，再放词库。
        for name in reversed(done):
            if old[name] is None:
                (site / name).unlink(missing_ok=True)
            else:
                write(site / name, old[name])
        raise
    for extra in sorted(backups.iterdir())[:-KEEP_BACKUPS]:
        shutil.rmtree(extra)
    return backup


def sync(site, state, check=False, tarball=None, sums_bases=(), file_bases=()):
    site, state = Path(site), Path(state)
    online_data = read(site / "catalog.json")
    if online_data is None:
        raise Stop(f"{site}/catalog.json 不在，先确认网站目录对不对")
    work = state / "dict-sync"
    cache = work / "cache"
    cache.mkdir(parents=True, exist_ok=True)
    with open(work / "run.lock", "w") as own:
        try:
            fcntl.flock(own, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except BlockingIOError:
            print("上一次还没跑完，这次不跑。", file=sys.stderr)
            raise SystemExit(75) from None

        saved = work / "release.tar.gz"
        bundle = fetch_tarball(tarball, saved) if tarball else None
        sums = parse_sums(bundle["SHA256SUMS"] if bundle else fetch(sums_bases, "SHA256SUMS"))

        def get(name):
            """线上的或上次下好的内容一样就不再下载：网络慢时下次能接着来。"""
            sha = sums[name]
            for path in (site / name, cache / sha):
                data = read(path)
                if data is not None and digest(data) == sha:
                    return data
            if bundle:
                data = bundle.get(name, b"")
                if digest(data) != sha:
                    raise Stop(f"压缩包里的 {name} 和 SHA256SUMS 对不上")
                return data
            # 一条线路给的内容不对（比如刚发布、缓存还没更新）就换下一条。
            for base in file_bases:
                try:
                    data = fetch([base], name, f"?v={sha[:8]}")
                except Stop:
                    continue
                if digest(data) == sha:
                    break
                print(f"  {name} 从 {base.split('/')[2]} 下到的 sha256 不对", flush=True)
            else:
                raise Stop(f"{name} 下载失败，或者 sha256 不对")
            write(cache / sha, data)
            return data

        new_data = get("catalog.json")
        catalog, catalog_files = parse_catalog(new_data)

        def compare(current):
            """线上清单是 current 时要不要装。"""
            online, _ = parse_catalog(current)
            if new_data != current and stamp(catalog) <= stamp(online):
                raise Stop(f"GitHub 的清单（{catalog['updated']}）不比线上的（{online['updated']}）新，没有换")
            if catalog["grammar"] != online["grammar"]:
                raise Stop("GitHub 清单的整句模型和线上的不一样，没有换")
            check_versions(catalog, online)
            if len(catalog["dicts"]) < len(online["dicts"]) * 0.8:
                raise Stop(f"词库从 {len(online['dicts'])} 个少到 {len(catalog['dicts'])} 个，不像正常更新，没有换")

        compare(online_data)
        files = {name: get(name) for name in sums}
        verify(sums, catalog_files, {name: len(data) for name, data in files.items()})
        changed = {name: data for name, data in files.items() if read(site / name) != data}
        if not changed:
            print(f"已经是最新：{catalog['updated']}，{len(catalog['dicts'])} 个词库")
        elif check:
            print(f"检查通过，没有改网站。要换 {len(changed)} 个文件：{'、'.join(sorted(changed))}")
            return
        else:
            with PublishLock(state):
                # 下载期间别人可能发布过：拿到锁以后按现在的线上清单再比一次。
                current = read(site / "catalog.json")
                if current != online_data:
                    raise Stop("下载期间线上清单变了，没有换，下次再试")
                backup = install(site, state, changed)
            print(f"换好了：{catalog['updated']}，换了 {len(changed)} 个文件：{'、'.join(sorted(changed))}")
            print(f"换之前的文件在 {backup}")
        shutil.rmtree(cache, ignore_errors=True)
        saved.unlink(missing_ok=True)


def pack(source, target):
    """整理发布目录：只放清单列出的词库和许可，写 SHA256SUMS。过敏感词表是 scripts/check-dicts.py 的事，先跑它。"""
    source, target = Path(source), Path(target)
    data = read(source / "catalog.json")
    if data is None:
        raise Stop(f"{source} 里没有 catalog.json")
    catalog, catalog_files = parse_catalog(data)
    previous = read(target / "catalog.json")
    if previous is not None and previous != data:
        published, _ = parse_catalog(previous)
        if stamp(catalog) <= stamp(published):
            raise Stop("清单的 updated 不比已经发布的新，服务器和 App 会不认")
        check_versions(catalog, published)
    names = ["catalog.json", *catalog_files, *(p.name for p in source.glob("LICENSE-*.txt"))]
    files = {name: read(source / name) for name in names}
    missing = [name for name, content in files.items() if content is None]
    if missing:
        raise Stop(f"清单列出的文件不在：{missing[:5]}")
    sums = "".join(f"{digest(files[name])}  {name}\n" for name in sorted(files)).encode()
    verify(parse_sums(sums), catalog_files, {name: len(content) for name, content in files.items()})
    if target.exists():
        shutil.rmtree(target)
    for name, content in files.items():
        write(target / name, content)
    write(target / "SHA256SUMS", sums)
    print(f"整理好了：{target}，{len(files)} 个文件，清单 {catalog['updated']}")


def main(argv):
    try:
        if argv[:1] == ["pack"]:
            if len(argv) != 3:
                raise Stop("用法：dict_sync.py pack <来源目录> <发布目录>")
            pack(argv[1], argv[2])
            return 0
        parser = argparse.ArgumentParser(description="从 GitHub 拉热门词库")
        parser.add_argument("--check", action="store_true", help="只下载和核对，不改网站")
        parser.add_argument("--base", action="append", help="不下压缩包，从这些地址逐个下")
        parser.add_argument("--tarball", default=TARBALL)
        parser.add_argument("--site", default=SITE)
        parser.add_argument("--state", default=STATE)
        args = parser.parse_args(argv)
        if args.base:
            sync(args.site, args.state, args.check, None, args.base, args.base)
        else:
            sync(args.site, args.state, args.check, args.tarball, [API_BASE, RAW_BASE], [CDN_BASE, API_BASE, RAW_BASE])
        return 0
    except (Stop, OSError) as error:
        print(f"停下了，线上词库没有变：{error}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
