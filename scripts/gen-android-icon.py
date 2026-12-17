#!/usr/bin/env python3
"""安卓 App 图标（07）：照 iOS 的 App/Assets.xcassets/AppIcon.appiconset/AppIcon.png 画成矢量图。

iOS 图标是一张 1024×1024 的位图，没有矢量原稿。这里的形状是从那张图量出来的（12-09）：
渐变底、八颗四角星、半透明的长条、一笔黄色波浪线（前半段 22 粗，后半段渐细到 14.5）。
和 iOS 原图逐像素比，平均每像素差不到 1（0–765 的色差和），肉眼看不出。

生成三个文件（都在 android/app/src/main/res/drawable/）：
  ic_launcher_background.xml  自适应图标的底（渐变）
  ic_launcher_foreground.xml  自适应图标的前景（星星、长条、波浪线），也当 Android 13 的单色主题图标
  app_icon.xml                App 里「关于」「欢迎」页顶上那个 72dp 的图标（和 iOS 的 AboutIcon 一样）

自适应图标是 108dp 见方，桌面只露出中间 72dp（再按各家的形状裁圆角或圆形）。
iOS 的 1024 画布对到这 72dp 上：viewport 1536 = 1024 × 108 / 72，前景整体右下挪 256。
所有星星离中心不超过 0.8 个半宽，落在 66dp 的安全圆里，圆形图标也裁不到。

用法：python3 scripts/gen-android-icon.py（改了下面的数再跑一次，提交生成的三个 xml）
"""
import math
import pathlib

RES = pathlib.Path(__file__).resolve().parent.parent / "android/app/src/main/res/drawable"

BG0, BG1 = "#4F46E5", "#7C3AED"   # 左上到右下的渐变
YELLOW = "#FDE68A"
# 四角星：(中心 x, 中心 y, 半径)；四条边是向里凹的三次曲线，两个控制点都在 (±0.22r, ±0.22r)。
STARS = [(512, 410, 200), (300, 230, 48), (790, 520, 30), (760, 300, 24),
         (690, 150, 14), (220, 470, 14), (410, 130, 10), (860, 410, 10)]
PILL = (212, 730, 320, 60)        # 左、上、宽、高，两头全圆
PILL_ALPHA = 0.42                 # 白色 42%
# 波浪线的中线（四段三次曲线）和粗细：前一半 22，后一半线性细到 14.5，两头圆头。
SQUIGGLE = [((590, 760), (591.4, 758.6), (614.0, 729.5), (634, 729.5)),
            ((634, 729.5), (663.0, 729.5), (691.5, 789.5), (722, 789.5)),
            ((722, 789.5), (740.5, 789.5), (758.0, 763.0), (775, 763)),
            ((775, 763), (793.5, 763.0), (808.9, 798.3), (810, 800))]
SQ_W0, SQ_W1, SQ_TAPER_FROM = 22.0, 14.5, 0.5


def num(v):
    return ("%.1f" % v).rstrip("0").rstrip(".")


def star_path(cx, cy, r):
    k = 0.22 * r
    p = lambda x, y: num(x) + "," + num(y)
    return (f"M{p(cx, cy - r)} C{p(cx + k, cy - k)} {p(cx + k, cy - k)} {p(cx + r, cy)} "
            f"C{p(cx + k, cy + k)} {p(cx + k, cy + k)} {p(cx, cy + r)} "
            f"C{p(cx - k, cy + k)} {p(cx - k, cy + k)} {p(cx - r, cy)} "
            f"C{p(cx - k, cy - k)} {p(cx - k, cy - k)} {p(cx, cy - r)} Z")


def pill_path():
    x, y, w, h = PILL
    r = h / 2
    return (f"M{num(x + r)},{num(y)} h{num(w - 2 * r)} a{num(r)},{num(r)} 0 0 1 0,{num(h)} "
            f"h-{num(w - 2 * r)} a{num(r)},{num(r)} 0 0 1 0,-{num(h)} Z")


def squiggle_path(n=140):
    """波浪线画成填充的轮廓（矢量图的描边只能一样粗，这里要渐细）。"""
    dense = []
    for a, b, c, e in SQUIGGLE:
        for i in range(400):
            t = i / 400
            dense.append(tuple((1 - t) ** 3 * a[j] + 3 * (1 - t) ** 2 * t * b[j] + 3 * (1 - t) * t ** 2 * c[j] + t ** 3 * e[j] for j in (0, 1)))
    dense.append(SQUIGGLE[-1][3])
    acc = [0.0]
    for p, q in zip(dense, dense[1:]):
        acc.append(acc[-1] + math.dist(p, q))
    total = acc[-1]

    def at(s):  # 按弧长取点
        lo, hi = 0, len(acc) - 1
        while hi - lo > 1:
            mid = (lo + hi) // 2
            (lo, hi) = (mid, hi) if acc[mid] <= s else (lo, mid)
        f = 0 if acc[hi] == acc[lo] else (s - acc[lo]) / (acc[hi] - acc[lo])
        return tuple(dense[lo][j] + (dense[hi][j] - dense[lo][j]) * f for j in (0, 1))

    pts = [at(total * i / (n - 1)) for i in range(n)]
    left, right, widths = [], [], []
    for i, p in enumerate(pts):
        a, b = pts[max(i - 1, 0)], pts[min(i + 1, n - 1)]
        tx, ty = b[0] - a[0], b[1] - a[1]
        ln = math.hypot(tx, ty)
        nx, ny = -ty / ln, tx / ln
        u = i / (n - 1)
        w = SQ_W0 if u < SQ_TAPER_FROM else SQ_W0 - (u - SQ_TAPER_FROM) / (1 - SQ_TAPER_FROM) * (SQ_W0 - SQ_W1)
        widths.append(w)
        left.append((p[0] + nx * w / 2, p[1] + ny * w / 2))
        right.append((p[0] - nx * w / 2, p[1] - ny * w / 2))
    p = lambda q: num(q[0]) + "," + num(q[1])
    d = "M" + p(left[0]) + "".join(" L" + p(q) for q in left[1:])
    r1 = num(widths[-1] / 2)
    d += f" A{r1},{r1} 0 0 0 {p(right[-1])}" + "".join(" L" + p(q) for q in right[-2::-1])
    r0 = num(widths[0] / 2)
    d += f" A{r0},{r0} 0 0 0 {p(left[0])} Z"
    return d


def shapes(indent):
    out = [f'{indent}<path android:fillColor="#FFFFFF" android:fillAlpha="{PILL_ALPHA}" android:pathData="{pill_path()}" />']
    out += [f'{indent}<path android:fillColor="{YELLOW}" android:pathData="{star_path(*s)}" />' for s in STARS]
    out.append(f'{indent}<path android:fillColor="{YELLOW}" android:pathData="{squiggle_path()}" />')
    return "\n".join(out)


HEAD = "<!-- scripts/gen-android-icon.py 生成，别手改：照 iOS AppIcon 画的飞地图标（07，12-09）。 -->\n"


def gradient(x0, y0, x1, y1):
    return (f'        <aapt:attr name="android:fillColor">\n'
            f'            <gradient android:type="linear" android:startX="{x0}" android:startY="{y0}" android:endX="{x1}" android:endY="{y1}"\n'
            f'                android:startColor="{BG0}" android:endColor="{BG1}" />\n'
            f'        </aapt:attr>\n')


def main():
    files = {
        "ic_launcher_background.xml": HEAD +
        '<vector xmlns:android="http://schemas.android.com/apk/res/android" xmlns:aapt="http://schemas.android.com/aapt"\n'
        '    android:width="108dp" android:height="108dp" android:viewportWidth="1536" android:viewportHeight="1536">\n'
        '    <path android:pathData="M0,0 H1536 V1536 H0 Z">\n' + gradient(256, 256, 1280, 1280) +
        '    </path>\n</vector>\n',
        "ic_launcher_foreground.xml": HEAD +
        '<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
        '    android:width="108dp" android:height="108dp" android:viewportWidth="1536" android:viewportHeight="1536">\n'
        '    <group android:translateX="256" android:translateY="256">\n' + shapes("        ") +
        '\n    </group>\n</vector>\n',
        "app_icon.xml": HEAD +
        '<vector xmlns:android="http://schemas.android.com/apk/res/android" xmlns:aapt="http://schemas.android.com/aapt"\n'
        '    android:width="72dp" android:height="72dp" android:viewportWidth="1024" android:viewportHeight="1024">\n'
        '    <path android:pathData="M0,0 H1024 V1024 H0 Z">\n' + gradient(0, 0, 1024, 1024) +
        '    </path>\n' + shapes("    ") + '\n</vector>\n',
    }
    for name, text in files.items():
        (RES / name).write_text(text, encoding="utf-8")
        print("写好", RES / name)


if __name__ == "__main__":
    main()
