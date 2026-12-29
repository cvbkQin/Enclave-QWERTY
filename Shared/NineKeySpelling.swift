import Foundation

/// 九宫格组字时输入框里显示、回车上屏的拼写，和系统九宫格一样只有按了的键（按一下 4 是 g，不是 gao）。
/// 原来输入框里显示 g，回车（「确认」）、切中英、收起键盘时上屏的却是首选的整拼：划 GHI 选 G 再确认，上屏成「gao」（bug #60）。
/// 纯函数，单元测试用（NineKeySpellingTests）；键盘的标记文字（KeyboardModel.nineKeyTypedSpelling）和引擎的上屏（RimeEngine.commitComposition）都用它。
enum NineKeySpelling {
    /// 九宫格的拼写（首选词的整拼，比如按了 4 是「gao」）截成真正按了的键：每个数字键配一个字母，补全出来的字母不要。
    /// 分段选过的字（汉字）原样留着，它们用掉的键从 from（最后一个分段的结束位置）往后算；选过的拼音、划出来的字母（raw 里的字母）照抄。
    static func typed(composition: String, raw: String, from: Int) -> String {
        let keys = Array(raw.lowercased())
        var p = min(max(from, 0), keys.count)
        var out = ""
        func digit(of letter: Character) -> Character? {
            switch letter {
            case "a"..."c": return "2"
            case "d"..."f": return "3"
            case "g"..."i": return "4"
            case "j"..."l": return "5"
            case "m"..."o": return "6"
            case "p"..."s": return "7"
            case "t"..."v": return "8"
            case "w"..."z": return "9"
            default: return nil
            }
        }
        for c in composition {
            if c.isASCII, c.isLetter {
                let lower = Character(c.lowercased())
                guard p < keys.count else { continue }
                if keys[p] == "'" { p += 1 }
                guard p < keys.count else { continue }
                if keys[p] == lower || (keys[p].isNumber && digit(of: lower) == keys[p]) {
                    out.append(c)
                    p += 1
                }
                // 不对上就是补全出来的字母：不写，等下一个音节。
            } else if c == " " || c == "'" {
                if p < keys.count, keys[p] == "'" { p += 1 }
                if p < keys.count, let last = out.last, last != " ", last != "'" { out.append(c) }
            } else {
                out.append(c)
            }
        }
        // 对不上的键（拼写和按键不一致，不该出现）：别把按了的吞掉，退回原来的拼写。
        let typedLetters = keys[min(max(from, 0), keys.count)...].filter { $0 != "'" }.count
        let shownLetters = out.filter { $0.isASCII && $0.isLetter }.count
        return shownLetters == typedLetters ? out.trimmingCharacters(in: .whitespaces) : composition
    }

    /// 回车上屏的样子：显示的拼写去掉音节间的空格和分隔符（ni hao → nihao）。
    static func committed(composition: String, raw: String, from: Int) -> String {
        typed(composition: composition, raw: raw, from: from).filter { $0 != " " && $0 != "'" }
    }
}
