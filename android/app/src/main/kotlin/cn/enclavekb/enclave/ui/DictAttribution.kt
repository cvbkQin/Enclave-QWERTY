package cn.enclavekb.enclave.ui

import cn.enclavekb.enclave.ai.L
import cn.enclavekb.enclave.dicts.GrammarDownloader
import cn.enclavekb.enclave.dicts.License

/** 993 App/ExtDictViews.swift 的来源、署名与改动说明，沿用安卓现有地区判定。 */
internal fun attribution(id: String, license: License, game: Boolean): String = when (license) {
    License.OWN -> if (game) L("飞地输入法整理，只收录名称文字，不含游戏 logo 或图片。", "Compiled by Enclave. Names only, no game logos or images.", "Enclave が編集。名前の文字だけで、ゲームのロゴや画像は含みません。")
        else L("飞地输入法自己整理。", "Compiled by Enclave.", "Enclave が編集。")
    License.THUOCL -> L("来自 THUOCL 清华大学开放中文词库（github.com/thunlp/THUOCL），飞地输入法转换为 Rime 格式。\n\nCopyright (c) 2018 THUNLP。以 MIT 许可发布。",
          "From THUOCL, the Tsinghua Open Chinese Lexicon (github.com/thunlp/THUOCL), converted to Rime format by Enclave.\n\nCopyright (c) 2018 THUNLP. Released under the MIT License.",
          "THUOCL 清華大学オープン中国語辞書（github.com/thunlp/THUOCL）から、Enclave が Rime 形式に変換しました。\n\nCopyright (c) 2018 THUNLP。MIT ライセンスで公開。")
    License.WIKI -> if (GrammarDownloader.isMainland()) L("词条来自中文百科各位贡献者，由 fcitx5-pinyin-zhwiki 项目（github.com/felixonmars/fcitx5-pinyin-zhwiki）整理，按 CC BY-SA 4.0 使用，本词库也按 CC BY-SA 4.0 发布。飞地输入法转换为 Rime 格式并做了筛选。",
                "Entries by encyclopedia contributors, compiled by fcitx5-pinyin-zhwiki (github.com/felixonmars/fcitx5-pinyin-zhwiki), used under CC BY-SA 4.0; this dictionary is also released under CC BY-SA 4.0. Converted to Rime format and filtered by Enclave.",
                "百科事典の寄稿者による項目を fcitx5-pinyin-zhwiki（github.com/felixonmars/fcitx5-pinyin-zhwiki）がまとめたもので、CC BY-SA 4.0 のもとで使用し、この辞書も CC BY-SA 4.0 で公開しています。Enclave が Rime 形式に変換して絞り込みました。") else L("词条来自维基百科贡献者（Wikipedia contributors），由 fcitx5-pinyin-zhwiki 项目（github.com/felixonmars/fcitx5-pinyin-zhwiki）整理，按 CC BY-SA 4.0 使用，本词库也按 CC BY-SA 4.0 发布。飞地输入法转换为 Rime 格式并做了筛选。",
                "Entries by Wikipedia contributors, compiled by fcitx5-pinyin-zhwiki (github.com/felixonmars/fcitx5-pinyin-zhwiki), used under CC BY-SA 4.0; this dictionary is also released under CC BY-SA 4.0. Converted to Rime format and filtered by Enclave.",
                "ウィキペディアの寄稿者（Wikipedia contributors）による項目を fcitx5-pinyin-zhwiki（github.com/felixonmars/fcitx5-pinyin-zhwiki）がまとめたもので、CC BY-SA 4.0 のもとで使用し、この辞書も CC BY-SA 4.0 で公開しています。Enclave が Rime 形式に変換して絞り込みました。")
    License.WIKIDATA -> L("景点、机场、地标、餐厅、名人、化学品、品牌、产品和游戏名词库：词条名称来自 Wikidata（wikidata.org），按 CC0 1.0 公有领域贡献使用。拼音标注、筛选和整理由飞地输入法完成。",
          "Places, airports, landmarks, restaurants, people, chemicals, brands, products and game titles dictionaries: entry names from Wikidata (wikidata.org), used under CC0 1.0. Pinyin, filtering and curation by Enclave.",
          "観光地・空港・ランドマーク・レストラン・人名・化学品・ブランド・製品・ゲームタイトル辞書：項目名は Wikidata（wikidata.org）から CC0 1.0 のもとで使用しています。ピンインの付与、選別、整理は Enclave が行っています。")
    License.OSM -> L("海外餐厅词库：词条名称来自 OpenStreetMap，© OpenStreetMap contributors，按开放数据库许可（ODbL 1.0）使用，本词库也按 ODbL 1.0 发布。只取了名称，拼音标注、筛选和整理由飞地输入法完成。",
          "Restaurants abroad dictionary: entry names from OpenStreetMap, © OpenStreetMap contributors, used under the Open Database License (ODbL 1.0); this dictionary is also released under ODbL 1.0. Names only; pinyin, filtering and curation by Enclave.",
          "海外のレストラン辞書：項目名は OpenStreetMap（© OpenStreetMap contributors）から Open Database License（ODbL 1.0）のもとで使用し、この辞書も ODbL 1.0 で公開しています。名称のみを使い、ピンインの付与、選別、整理は Enclave が行っています。")
    License.GOV -> {
        val source = when {
            id.startsWith("gongye") -> L("名称整理自国家统计局《统计用产品分类目录》（2010）。", "Names compiled from the National Bureau of Statistics' Statistical Classification of Products (2010). ", "名称は中国国家統計局『統計用製品分類目録』（2010）から整理しました。")
            id == "yaoxie" -> L("名称整理自国家医保药品目录（2025）、医疗器械分类目录（2017）。", "Names compiled from the National Reimbursement Drug List (2025) and the Medical Device Classification Catalogue (2017). ", "名称は『国家医療保険医薬品目録』（2025）、『医療機器分類目録』（2017）から整理しました。")
            else -> null
        }
        if (source == null) L("工业品、药品与器械词库：词条名称整理自国家统计局《统计用产品分类目录》、《国家基本医疗保险、工伤保险和生育保险药品目录》、国家药品监督管理局《医疗器械分类目录》等公开发布的政府文件。只取了名称，拼音标注、筛选和整理由飞地输入法完成。本词库与上述机关无关，词条不代表其官方解释。",
          "Industrial products and drugs & devices dictionaries: entry names compiled from publicly released Chinese government catalogs, including the National Bureau of Statistics' Statistical Classification of Products, the National Reimbursement Drug List and the NMPA Medical Device Classification Catalogue. Names only; pinyin, filtering and curation by Enclave. Not affiliated with or endorsed by these agencies.",
          "工業製品・医薬品と医療機器辞書：項目名は、中国国家統計局『統計用製品分類目録』、『国家医療保険医薬品目録』、国家薬品監督管理局『医療機器分類目録』など、公開された中国政府の文書から整理しました。名称のみを使い、ピンインの付与、選別、整理は Enclave が行っています。これらの機関とは関係がなく、公式の解釈を示すものではありません。")
        else source + L("只取了名称，拼音标注、筛选和整理由飞地输入法完成。本词库与上述机关无关，词条不代表其官方解释。",
                          "Names only; pinyin, filtering and curation by Enclave. Not affiliated with or endorsed by these agencies.",
                          "名称のみを使い、ピンインの付与、選別、整理は Enclave が行っています。これらの機関とは関係がなく、公式の解釈を示すものではありません。")
    }
}

internal fun licenseUrl(license: License): String? = when (license) {
    License.THUOCL -> "https://github.com/thunlp/THUOCL/blob/master/LICENSE"
    License.WIKI -> "https://creativecommons.org/licenses/by-sa/4.0/"
    License.WIKIDATA -> "https://creativecommons.org/publicdomain/zero/1.0/"
    License.OSM -> "https://www.openstreetmap.org/copyright"
    else -> null
}
