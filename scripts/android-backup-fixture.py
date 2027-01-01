#!/usr/bin/env python3
"""安卓备份互通测试（07-6）用：按 iOS 的写法做一份 .enclave，检查安卓导出的 .enclave 在 iOS 那边读不读得了。

iOS 的写法见 App/Backup/Backup.swift、BackupArchive.swift、BackupCrypto.swift：
zip（原样存、文件名 UTF-8）里放 manifest.json 和各项 JSON（JSONEncoder，prettyPrinted + sortedKeys，日期是 Unix 秒），
Key 用 PBKDF2-HMAC-SHA256 派生密钥、AES-GCM 加密，存 CryptoKit 的 combined 格式（nonce + 密文 + tag）。

用法：
  python3 scripts/android-backup-fixture.py make <输出.enclave>         # 生成 iOS 样式的测试文件（密码 飞地 2026）
  python3 scripts/android-backup-fixture.py check <安卓导出.enclave> [密码]  # 按 iOS 的解码规则检查
需要 cryptography 包。
"""
import base64
import hashlib
import io
import json
import os
import struct
import sys
import uuid
import zipfile
import zlib

from cryptography.hazmat.primitives.ciphers.aead import AESGCM

PASSWORD = "飞地 2026"
ITERATIONS = 1000  # 测试用小一点；正式导出是 310,000


def swift_json(obj):
    # Swift 的 prettyPrinted 用 " : "，缩进两个空格。
    return json.dumps(obj, ensure_ascii=False, sort_keys=True, indent=2, separators=(",", " : ")).encode()


def write_zip(files):
    """和 BackupArchive.write 一样：原样存，通用标志 0x0800。"""
    out = io.BytesIO()
    central = io.BytesIO()
    time, date = 0, (2026 - 1980) << 9 | 12 << 5 | 7
    for name, data in files:
        raw = name.encode()
        crc = zlib.crc32(data) & 0xFFFFFFFF
        offset = out.tell()
        out.write(struct.pack("<IHHHHHIIIHH", 0x04034B50, 20, 0x0800, 0, time, date, crc, len(data), len(data), len(raw), 0))
        out.write(raw)
        out.write(data)
        central.write(struct.pack("<IHHHHHHIIIHHHHHII", 0x02014B50, 20, 20, 0x0800, 0, time, date, crc,
                                  len(data), len(data), len(raw), 0, 0, 0, 0, 0, offset))
        central.write(raw)
    c = central.getvalue()
    start = out.tell()
    out.write(c)
    out.write(struct.pack("<IHHHHIIH", 0x06054B50, 0, 0, len(files), len(files), len(c), start, 0))
    return out.getvalue()


def seal(plain, password, iterations):
    salt = os.urandom(16)
    key = hashlib.pbkdf2_hmac("sha256", password.encode(), salt, iterations, 32)
    nonce = os.urandom(12)
    return nonce + AESGCM(key).encrypt(nonce, plain, None), salt


def make(path):
    polish = [{"id": str(uuid.uuid4()).upper(), "name": "润色", "prompt": ""},
              {"id": str(uuid.uuid4()).upper(), "name": "撒娇", "prompt": "风格：撒娇。"}]
    answer = [{"id": str(uuid.uuid4()).upper(), "name": "简短", "prompt": "一句话回答。"}]
    settings = {
        "settings": {
            "baseURL": "https://api.deepseek.com/v1", "model": "deepseek-flash", "temperature": 0.3, "maxTokens": 1024,
            "inputLanguage": "chinese", "keyboardLayout": "nineKey", "pinyinDisplay": "side", "keyboardGlass": True,
            "traditionalOutput": True, "keyHaptics": False, "keySound": True, "autoCapitalize": True,
            "fuzzyPinyin": ["zh", "nl"], "doublePinyin": "flypy", "doublePinyinHintMode": "fixed",
            "doublePinyinMixFull": False, "quickPunctSide": "left", "nineKeySide": "right", "padLetterHints": True,
            "appearance": "dark", "pinnedStyleIDs": [polish[1]["id"]], "helpAuto": True,
            "polishEnabled": True, "answerEnabled": True, "separateAnswer": False,
        },
        "defaults": {"prediction.enabled": False, "appLanguage": "ja", "history.retentionDays": 7, "grammar.enabled": True},
        "savedAPIs": [{"id": str(uuid.uuid4()).upper(), "name": "我的 DeepSeek", "baseURL": "https://api.deepseek.com/v1", "model": "deepseek-flash"}],
    }
    styles = {"polish": {"list": polish, "selectedID": polish[1]["id"]}, "answer": {"list": answer}}
    words = {
        "words": [
            {"id": str(uuid.uuid4()).upper(), "text": "飞地输入法", "pinyin": "fei di shu ru fa", "shortcut": "fd", "source": "manual"},
            {"id": str(uuid.uuid4()).upper(), "text": "张三", "pinyin": "zhang san", "shortcut": "", "source": "contact"},
        ],
        "keyboardTexts": ["我在开会，稍后回复", "收到"],
        "keyboardPhrases": [{"title": "开会", "text": "我在开会，稍后回复", "shortcut": "kh"}, {"title": "", "text": "收到", "shortcut": ""}],
    }
    keys = {"apiKey": "sk-test-polish", "apiKey.answer": "sk-test-answer"}
    sealed, salt = seal(json.dumps(keys).encode(), PASSWORD, ITERATIONS)
    manifest = {
        "format": 1, "app": "0.98_1", "device": "iPhone", "exportedAt": 1796600000.25,
        "counts": {"settings": 1, "polishStyles": 2, "answerStyles": 1, "commonWords": 2, "learnedWords": 1, "history": 0},
        "items": ["settings", "styles", "commonWords", "learnedWords"],
        "keys": {"count": 2, "salt": base64.b64encode(salt).decode(), "iterations": ITERATIONS},
    }
    files = [
        ("manifest.json", swift_json(manifest)),
        ("settings.json", swift_json(settings)),
        ("styles.json", swift_json(styles)),
        ("common-words.json", swift_json(words)),
        ("learned-words.txt", "# Rime user dictionary\n#@/db_name\tenclave.userdb\nni hao \t你好\tc=3 d=1 t=1\n".encode()),
        ("keys.enc", sealed),
    ]
    with open(path, "wb") as f:
        f.write(write_zip(files))
    print(f"写好了 {path}")


def fail(msg):
    print(f"不通过：{msg}")
    sys.exit(1)


UUID_KEYS = {"id", "selectedID", "selectedStyleID", "selectedAnswerStyleID"}


def check_uuid(value, where):
    try:
        uuid.UUID(value)
    except Exception:
        fail(f"{where} 不是 UUID：{value!r}")


def check(path, password=None):
    """按 iOS 的 Codable 规则检查：哪些键必须有、类型对不对（iOS 解不出来就整份恢复失败）。"""
    data = open(path, "rb").read()
    with zipfile.ZipFile(io.BytesIO(data)) as z:
        for info in z.infolist():
            if info.compress_type not in (0, 8):
                fail(f"{info.filename} 压缩方式 {info.compress_type} iOS 读不了")
            if not info.flag_bits & 0x0800 and any(ord(ch) > 127 for ch in info.filename):
                fail(f"{info.filename} 文件名没标 UTF-8")
        files = {i.filename: z.read(i) for i in z.infolist()}
    m = json.loads(files["manifest.json"])
    for key, typ in [("format", int), ("app", str), ("device", str), ("exportedAt", (int, float)), ("counts", dict), ("items", list)]:
        if not isinstance(m.get(key), typ):
            fail(f"manifest.{key} 缺少或类型不对")
    if m["format"] > 1:
        fail("format 比 iOS 认得的新")
    for item in m["items"]:
        name = {"settings": "settings.json", "styles": "styles.json", "commonWords": "common-words.json",
                "learnedWords": "learned-words.txt", "history": "ai-history.json"}.get(item)
        if name is None:
            fail(f"iOS 不认识的项目 {item}")
        if name not in files:
            fail(f"manifest 写了 {item}，包里没有 {name}")
    if "settings.json" in files:
        s = json.loads(files["settings.json"])
        if not isinstance(s.get("settings"), dict) or not isinstance(s.get("defaults"), dict):
            fail("settings.json 要有 settings 和 defaults 两个对象")
        for key in ("styles", "selectedStyleID", "answerStyles", "selectedAnswerStyleID"):
            if key in s["settings"]:
                fail(f"settings.json 里不该有风格的 {key}（风格单独一项）")
        st = s["settings"]
        for key in ("keyHaptics", "keySound", "autoCapitalize", "polishAnimation"):
            if key in st and not isinstance(st[key], bool):
                fail(f"settings.{key} 要是布尔（iOS 用 try 解，类型错会整份失败）")
        if "savedAPIs" in s and not isinstance(s["savedAPIs"], list):
            fail("savedAPIs 要是数组")
    if "styles.json" in files:
        st = json.loads(files["styles.json"])
        for part in ("polish", "answer"):
            obj = st.get(part)
            if not isinstance(obj, dict) or not isinstance(obj.get("list"), list):
                fail(f"styles.{part}.list 缺少")
            for style in obj["list"]:
                for k in ("id", "name", "prompt"):
                    if not isinstance(style.get(k), str):
                        fail(f"风格缺 {k}")
                check_uuid(style["id"], "风格 id")
            if "selectedID" in obj:
                check_uuid(obj["selectedID"], "selectedID")
    if "common-words.json" in files:
        w = json.loads(files["common-words.json"])
        if not isinstance(w.get("words"), list) or not isinstance(w.get("keyboardTexts"), list):
            fail("common-words.json 要有 words 和 keyboardTexts")
        for word in w["words"]:
            for k in ("id", "text", "pinyin", "shortcut", "source"):
                if not isinstance(word.get(k), str):
                    fail(f"常用词缺 {k}（iOS 的 CommonWord 每个键都要有）")
            check_uuid(word["id"], "常用词 id")
            if word["source"] not in ("manual", "imported", "textReplacement", "contact"):
                fail(f"常用词来源 {word['source']} iOS 不认识")
        for phrase in w.get("keyboardPhrases", []):
            if not isinstance(phrase.get("text"), str):
                fail("常用语缺 text")
    if "ai-history.json" in files:
        h = json.loads(files["ai-history.json"])
        if not isinstance(h, list):
            fail("ai-history.json 要是数组")
        for entry in h:
            for k, typ in (("id", str), ("kind", str), ("date", (int, float)), ("original", str), ("context", str), ("versions", list)):
                if not isinstance(entry.get(k), typ):
                    fail(f"AI 历史缺 {k}（iOS 的 AIHistoryEntry 每个键都要有）")
            if entry["kind"] not in ("polish", "answer", "reply"):
                fail(f"AI 历史类型 {entry['kind']} iOS 不认识")
            for v in entry["versions"]:
                if not isinstance(v.get("text"), str) or not isinstance(v.get("edited"), bool):
                    fail("AI 历史的每一版要有 text 和 edited")
                if any(value is None for value in v.values()):
                    fail("AI 历史里不该写 null")
    if "keys.enc" in files:
        k = m.get("keys")
        if not k:
            fail("有 keys.enc 但 manifest 没有 keys")
        if password is None:
            fail("有 Key，要给密码才能检查")
        salt = base64.b64decode(k["salt"])
        key = hashlib.pbkdf2_hmac("sha256", password.encode(), salt, k["iterations"], 32)
        blob = files["keys.enc"]
        try:
            plain = AESGCM(key).decrypt(blob[:12], blob[12:], None)
        except Exception:
            fail("Key 解不开（密码、盐、次数或格式不对）")
        if not isinstance(json.loads(plain), dict):
            fail("Key 解出来不是对象")
    print(f"通过：{path}（{', '.join(sorted(files))}）")


if __name__ == "__main__":
    if len(sys.argv) >= 3 and sys.argv[1] == "make":
        make(sys.argv[2])
    elif len(sys.argv) >= 3 and sys.argv[1] == "check":
        check(sys.argv[2], sys.argv[3] if len(sys.argv) > 3 else None)
    else:
        print(__doc__)
        sys.exit(2)
