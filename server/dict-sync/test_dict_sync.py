"""dict_sync.py 的离线测试：本机起一个网页服务当 GitHub，临时目录当网站。"""
import contextlib
import functools
import hashlib
import http.server
import io
import json
import shutil
import sys
import tarfile
import tempfile
import threading
import unittest
from pathlib import Path
from unittest import mock

sys.path.insert(0, str(Path(__file__).parent))
import dict_sync as ds


class Quiet(http.server.SimpleHTTPRequestHandler):
    """cut 里的文件：每次只发 3 个字节就断开，支持续传。"""
    cut, ranges = set(), []

    def log_message(self, *_):
        pass

    def do_GET(self):
        name = self.path.partition("?")[0].lstrip("/")
        if name not in self.cut:
            return super().do_GET()
        data = (Path(self.directory) / name).read_bytes()
        start = int((self.headers.get("Range") or "bytes=0-")[6:-1])
        self.ranges.append(start)
        self.send_response(206 if start else 200)
        if start:
            self.send_header("Content-Range", f"bytes {start}-{len(data) - 1}/{len(data)}")
        self.send_header("Content-Length", str(len(data) - start))
        self.end_headers()
        self.wfile.write(data[start:start + 3])


def make(folder, words, updated, grammar="g1", version=None):
    """words：词库名 → 内容。写出词库和清单。"""
    shutil.rmtree(folder, ignore_errors=True)
    entries = {"dicts": [], "builtinUpdates": []}
    for name, text in words.items():
        data = text.encode()
        path = folder / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(data)
        sha = hashlib.sha256(data).hexdigest()
        entries["builtinUpdates" if "/" in name else "dicts"].append(
            {"id": name, "version": version or updated[:10], "sha256": sha, "size": len(data), "url": f"{name}?v={sha[:8]}"})
    (folder / "LICENSE-baike.txt").write_text("CC BY-SA 4.0\n")
    (folder / "catalog.json").write_text(json.dumps(
        {"schema": 2, "updated": updated, "grammar": {"version": grammar}, **entries}))


OLD = {"ext_a.dict.yaml": "a1", "ext_b.dict.yaml": "b1", "builtin/ext_c.dict.yaml": "c1"}
NEW = {**OLD, "ext_a.dict.yaml": "a2", "ext_d.dict.yaml": "d1"}
T1, T2, T3 = (f"2026-12-2{n}T10:00:00+08:00" for n in (1, 2, 3))


class SyncTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        root = Path(temp.name)
        self.source, self.release, self.site, self.state = (root / n for n in ("source", "release", "site", "state"))
        self.state.mkdir()
        make(self.site, OLD, T1)
        self.publish(NEW, T2)
        handler = functools.partial(Quiet, directory=str(self.release))
        self.server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), handler)
        threading.Thread(target=self.server.serve_forever, daemon=True).start()
        self.addCleanup(self.server.server_close)
        self.addCleanup(self.server.shutdown)
        self.base = f"http://127.0.0.1:{self.server.server_port}/"
        for patch in (mock.patch.object(ds.time, "sleep"), mock.patch.dict("os.environ", {"no_proxy": "127.0.0.1"})):
            patch.start()
            self.addCleanup(patch.stop)

    def publish(self, words, updated, **kw):
        make(self.source, words, updated, **kw)
        shutil.rmtree(self.release, ignore_errors=True)
        with contextlib.redirect_stdout(io.StringIO()):
            ds.pack(self.source, self.release)

    def tree(self):
        return {str(p.relative_to(self.site)): p.read_bytes() for p in self.site.rglob("*") if p.is_file()}

    def run_sync(self, *extra):
        out = io.StringIO()
        with contextlib.redirect_stdout(out), contextlib.redirect_stderr(out):
            try:
                code = ds.main(["--base", self.base, "--site", str(self.site), "--state", str(self.state), *extra])
            except SystemExit as stop:
                code = stop.code
        return code, out.getvalue()

    def refused(self, reason, code=1):
        before = self.tree()
        got, out = self.run_sync()
        self.assertEqual(got, code, out)
        self.assertIn(reason, out)
        self.assertEqual(self.tree(), before)

    def test_update_backup_and_rerun(self):
        before = self.tree()
        self.assertEqual(self.run_sync("--check")[0], 0)
        self.assertEqual(self.tree(), before)
        self.assertEqual(self.run_sync()[0], 0)
        expected = {str(p.relative_to(self.release)): p.read_bytes() for p in self.release.rglob("*") if p.is_file()}
        expected.pop("SHA256SUMS")
        self.assertEqual(self.tree(), expected)
        backup, = (self.state / "dict-sync/backups").iterdir()
        self.assertEqual((backup / "catalog.json").read_bytes(), before["catalog.json"])
        self.assertEqual((backup / "ext_a.dict.yaml").read_bytes(), b"a1")
        self.assertFalse((self.state / "publish.lock").exists())
        self.assertIn("已经是最新", self.run_sync()[1])

    def test_never_goes_back(self):
        make(self.site, OLD, T3)
        self.refused("不比线上的")

    def test_damaged_file(self):
        (self.release / "ext_a.dict.yaml").write_text("xx")
        self.refused("sha256 不对")

    def test_missing_file_and_offline(self):
        (self.release / "ext_d.dict.yaml").unlink()
        self.refused("下载失败")
        self.server.shutdown()
        self.server.server_close()
        self.refused("下载失败")

    def test_mixed_release(self):
        # 词库和 SHA256SUMS 是新的，清单还是旧的。
        old = self.release / "catalog.json"
        data = json.loads(old.read_text())
        data["dicts"][0]["sha256"] = "0" * 64
        data["dicts"][0]["url"] = "ext_a.dict.yaml?v=00000000"
        old.write_text(json.dumps(data))
        sums = self.release / "SHA256SUMS"
        lines = [l for l in sums.read_text().splitlines() if not l.endswith("catalog.json")]
        sums.write_text("\n".join([*lines, f"{ds.digest(old.read_bytes())}  catalog.json"]) + "\n")
        self.refused("和清单写的")

    def test_unsafe_name(self):
        sums = self.release / "SHA256SUMS"
        sums.write_text(sums.read_text() + "0" * 64 + "  ../index.html\n")
        self.refused("不认识的一行")

    def test_grammar_version_and_shrink(self):
        self.publish(NEW, T2, grammar="g2")
        self.refused("整句模型")
        self.publish(NEW, T2, version=T1[:10])
        self.refused("却不比原来的")
        self.publish({"ext_a.dict.yaml": "a2"}, T2)
        self.refused("不像正常更新")

    def test_foreign_lock_waits_own_lock_recovers(self):
        lock = self.state / "publish.lock"
        lock.mkdir()
        (lock / "owner").write_text("me@mac pid 1 publish-dicts.sh\n")
        self.refused("有别的发布在跑", 75)
        self.assertTrue(lock.exists())
        (lock / "owner").write_text("enclave-dict-sync pid 1\n")
        self.assertEqual(self.run_sync()[0], 0)
        self.assertFalse(lock.exists())

    def test_write_error_rolls_back(self):
        real, failed = ds.write, []

        def flaky(path, data):
            if path == self.site / "catalog.json" and not failed:
                failed.append(1)
                raise OSError("磁盘满")
            real(path, data)

        with mock.patch.object(ds, "write", flaky):
            self.refused("磁盘满")
        self.assertFalse((self.state / "publish.lock").exists())

    def test_broken_connection_resumes(self):
        self.publish({**NEW, "ext_a.dict.yaml": "0123456789"}, T2)
        with mock.patch.object(Quiet, "cut", {"ext_a.dict.yaml"}), mock.patch.object(Quiet, "ranges", []):
            code, out = self.run_sync()
            self.assertEqual(Quiet.ranges, [0, 3, 6, 9])
        self.assertEqual(code, 0, out)
        self.assertEqual((self.site / "ext_a.dict.yaml").read_text(), "0123456789")

    def test_second_source(self):
        good, self.base = self.base, "http://127.0.0.1:1/"
        self.assertEqual(self.run_sync("--base", good)[0], 0)

    def bundle(self, *drop):
        """像 codeload 那样打包：最外面一层是仓库名。"""
        target = self.release / "release.tar.gz"
        with tarfile.open(target, "w:gz") as tar:
            for path in sorted(p for p in self.release.rglob("*") if p.is_file() and p != target):
                name = str(path.relative_to(self.release))
                if name not in drop:
                    tar.add(path, f"Enclave-QWERTY-dict-release/dicts/{name}")
        return target

    def run_tarball(self, *extra):
        with mock.patch.multiple(ds, API_BASE=self.base, RAW_BASE=self.base, CDN_BASE="http://127.0.0.1:1/"):
            base, self.base = self.base, None
            out = io.StringIO()
            with contextlib.redirect_stdout(out), contextlib.redirect_stderr(out):
                code = ds.main(["--tarball", base + "release.tar.gz", "--site", str(self.site),
                                "--state", str(self.state), *extra])
            self.base = base
        return code, out.getvalue()

    def test_tarball_checked_once_then_installed(self):
        target = self.bundle()
        before = self.tree()
        self.assertEqual(self.run_tarball("--check")[0], 0)
        self.assertEqual(self.tree(), before)
        target.unlink()  # 正式更新用检查时下好的那份
        code, out = self.run_tarball()
        self.assertEqual(code, 0, out)
        self.assertNotIn("下载词库压缩包", out)
        self.assertEqual(self.tree()["ext_a.dict.yaml"], b"a2")
        self.assertFalse((self.state / "dict-sync/release.tar.gz").exists())

    def test_tarball_damaged_or_incomplete(self):
        self.bundle("ext_d.dict.yaml")
        before = self.tree()
        code, out = self.run_tarball()
        self.assertEqual((code, self.tree()), (1, before), out)
        self.assertIn("对不上", out)

    def test_falls_back_to_single_files(self):
        target = self.bundle()
        target.write_bytes(target.read_bytes()[:100])
        code, out = self.run_tarball()
        self.assertEqual(code, 0, out)
        self.assertIn("改成逐个下载", out)
        self.assertEqual(self.tree()["ext_a.dict.yaml"], b"a2")

    def test_stalled_download_gives_up(self):
        with mock.patch.multiple(ds, STALL_SECONDS=0, STALL_BYTES=1 << 20):
            self.refused("下载失败")

    def test_resume_uses_cache(self):
        (self.release / "ext_d.dict.yaml").rename(self.release / "hold")
        self.refused("下载失败")
        (self.release / "hold").rename(self.release / "ext_d.dict.yaml")
        (self.release / "ext_a.dict.yaml").unlink()  # 上次已经下好，不用再下
        self.assertEqual(self.run_sync()[0], 0)

    def test_pack_requires_newer(self):
        make(self.source, OLD, T1)
        with self.assertRaises(ds.Stop):
            ds.pack(self.source, self.release)

    def test_same_day_versions(self):
        keys = [ds.version_key({"version": v}) for v in ("2026-12-16", "2026-12-16.2", "2026-12-16.10", "2026-12-17")]
        self.assertEqual(keys, sorted(keys))


if __name__ == "__main__":
    unittest.main()
