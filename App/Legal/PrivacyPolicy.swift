import Foundation

/// 隐私政策全文（P07），中英日三份；中文是中国大陆备案版（beian/隐私政策-中国大陆版.md）。网页 docs/privacy.html 和 PRIVACY.md 由 scripts/gen-privacy.py 从这里生成，改完运行一次。
/// 开发者名称和联系邮箱在 LegalInfo 里改。
enum PrivacyPolicy {
    static let effectiveDate = DateComponents(calendar: .current, year: 2026, month: 12, day: 28).date ?? Date()

    static func text(_ language: AppLanguage) -> String {
        let raw: String
        switch language {
        case .en: raw = en
        case .ja: raw = ja
        case .zh, .system: raw = zh
        }
        // 没有 iCloud 同步能力的包里，去掉只说同步的那几段、换成不带同步的说法（PolicyFilter）。网页版跟着 Base.xcconfig 的 ICLOUD_SYNC 默认值。
        return PolicyFilter.apply(raw, iCloudSync: ICloudSync.isAvailable).replacingOccurrences(of: "{developer}", with: language == .en || language == .ja ? LegalInfo.developer : LegalInfo.developerZh)
            .replacingOccurrences(of: "{email}", with: LegalInfo.email)
    }

    private static let zh = """
## 引言

飞地输入法（英文名 Enclave，以下简称“本应用”）是由个人开发者{developer}（以下简称“我们”）开发和提供的中文输入法应用，包含 App 主程序及其附带的键盘扩展。

我们深知个人信息对您的重要性，并依照《中华人民共和国个人信息保护法》等法律法规处理与您相关的信息。本政策说明本应用如何处理信息、您享有哪些权利以及如何联系我们。请您在使用本应用前仔细阅读，特别是以**加粗**方式标示的内容。

首次打开本应用时，我们会通过弹窗向您展示本政策的要点，您点击“同意”后才会启用 AI 相关功能。您不同意的，仍可使用拼音、英文等基础输入功能。

## 一、核心原则

1. **本应用不设账号体系。您的 AI 请求由设备直接发送给您选择的服务商，无第三方中转；我们不收集、不上传您的输入内容。我们的服务器仅用于接收您主动提交的反馈（见第二条第（七）项）和提供词库文件的下载与更新。**
2. 打字、候选词计算和输入习惯学习全部在您的设备本地完成。[[icloud]]如您开启 iCloud 同步，学到的词等数据会以端到端加密的方式存入您自己的 iCloud 账户，我们和 Apple 都无法读取（见第三条“iCloud 同步”）。[[/icloud]]
3. 只有在您主动使用 AI 功能时，相关文字才会发送到**您自己填写**的模型服务接口，且不经过我们。

## 二、各项功能如何处理信息

### （一）文字输入

拼音输入、候选词计算、联想预测和输入习惯学习均在您的设备本地完成，不通过网络传输任何内容。[[icloud]]键盘本身不连接 iCloud。[[/icloud]]

本应用会从文件服务器获取以下文件，请求中不包含您的输入内容：

1. **热门词库：** 在“键盘 › 词库 › 热门词库”中下载的在线词库（如百科、医学词库）有两条下载线路：我们位于中国大陆的服务器 enclavekb.cn，和 GitHub（由美国 GitHub, Inc. 运营）。App Store 地区为中国大陆的，默认先用 enclavekb.cn；其他地区默认先用 GitHub。**如果先用的线路没有响应、返回错误（包括限制访问频率）、下载中断、文件校验不通过，或词库版本较旧，本应用会自动改用另一条线路，不再另行询问；之后会先用上次成功的线路。因此，无论您在哪个地区，本应用都可能连接其中任何一条线路，您连接的服务器会看到您的 IP 地址。**“**自动更新词库**”**默认开启**：开启时，您打开热门词库页时本应用会从上述线路获取词库清单，用于显示可下载的词库和更新；本应用还会约每 7 天（在您打开 App 时，或在系统允许的后台刷新时）从上述线路获取一次词库清单，如您已下载的词库或 App 自带的词库（如游戏、网络流行语、成语）有新版本，会自动下载并替换，低数据模式下不自动下载。您可以在热门词库页关闭“自动更新词库”，关闭后打开热门词库页也不获取清单，只在您点击“检查更新”、下载词库或从“中国大陆”线路下载整句模型（见下一项）时才会连接上述线路：检查更新和下载词库时同样可能连接其中任何一条，下载整句模型时只连接 enclavekb.cn。更新需要您手动点击。
2. **整句模型：** 拼音设置中的“整句模型”只在您点击“下载”“更新”“继续下载”或“重试”时下载，下载中断后会自动重试。下载线路可以选择“非中国大陆”（GitHub）或“中国大陆”（我们的服务器 enclavekb.cn），默认按 App Store 地区选择；整句模型只从您选择的线路下载，不会自动换到另一条。选择“中国大陆”线路时，每次开始或重新开始下载前，本应用还会先从 enclavekb.cn 获取一次词库清单，用于确认整句模型的文件地址和校验值，这与“自动更新词库”是否开启无关，请求中不包含您的输入内容；选择“非中国大陆”线路时不会获取。整句模型有新版本时只提示，不会自动下载。

连接我们的服务器时，服务器会依法记录访问日志（IP 地址、时间、请求地址、设备标识），保存 6 个月后删除。

连接 GitHub 时，您的设备会直接向 GitHub 发送请求，GitHub 会收到您的 IP 地址、访问时间、请求的文件，以及系统自动附带的 App 版本、系统版本和语言等信息。这些信息由 GitHub 在美国等地按其隐私声明处理和保存（https://docs.github.com/en/site-policy/privacy-policies/github-general-privacy-statement），您可以按该声明中的方式向 GitHub 行使权利。我们看不到这些访问记录，最多只能看到文件被下载的总次数。

您从文件导入的词库（细胞词库 .scel、Rime 词库 .dict.yaml）在您的设备本地读取和转换，不会上传。

### （二）AI 润色（按您选的风格改写，例如润色、正式、翻译）

**仅在您主动点击润色时**（键盘 AI 栏上的“润色”键或固定在 AI 栏上的风格键、识意框回车后出现的“润色”，或在回答卡上对某一版结果点“润色”），本应用会将以下信息直接发送至您为润色配置的模型服务接口（即主接口）：

1. 要润色的文字：当前输入框中的文字，如您已选中部分文字则仅为所选部分；在回答卡上对某一版结果（例如帮回写的回复）再润色时，为那一版结果（如已放进输入框并修改过，则为修改后的文字）；
2. 您在识意框中写的要求（如有）；
3. 您所选润色风格的说明文字。

您在识意框中写了内容后点“问答”时，如键盘判断这是对输入框文字的修改要求，也会按本项发送至润色接口。

上述信息由您选择的模型服务提供方依据其服务条款和隐私政策处理，不经过我们的服务器，我们无法访问。**在首次发送前，以及您更换接口地址后，本应用会展示信息将发送到的地址，并单独征得您的同意，未经同意不会发送任何内容。**

**AI 生成内容提示：** AI 功能返回的文字由您配置的大模型生成，本应用会在界面上以“AI 生成”“AI改写”“AI问答”等标签提示。生成内容可能不准确，请您自行核对后使用。我们不会在您的正文中插入任何标记。

本应用预设的模型服务仅为方便填写，您可以自由选择其他服务。我们建议您选择依法完成备案的模型服务。

**AI 帮回：** 帮回是润色的一种：用您当前的润色风格，为您复制的别人的一句话写一条回复。**仅在您点击帮回时**（润色风格下拉框最上面的“帮回”、刚复制内容时在问答键右边弹出的“帮回”键、输入框为空时换成帮回图标的润色键，或剪贴板记录长按菜单里的“帮回这条”），本应用才读取系统剪贴板（读取时系统会显示“粘贴自…”的提示；从剪贴板记录发起时，使用本机已保存的那条记录），并将以下信息直接发送至您为润色配置的模型服务接口（即上述主接口），生成一条回复：1. 您复制的那段文字；2. 当前润色风格的说明文字；3. 您在识意框中写的要求（如有）；4. 当前输入框中的文字（如有；如您已选中部分文字，则仅为所选部分），作为您想表达的意思。发送前同样适用润色接口地址的发送同意。帮回不使用联网搜索。在您点击之前，键盘只通过系统提供的变更标记和内容类型（例如是否为链接或纯数字），判断是否有可以帮回的新复制内容，不为帮回读取内容（如您开启了下文第三条的“自动保存复制的内容”，新复制的文字会被读取并存入剪贴板记录，但在您点击帮回之前不会发送给任何模型服务）。判断到有时：如开启“复制后弹出帮回键”，问答键右边弹出“帮回”键；如关闭，则只把润色键的图标换成帮回图标，输入框为空时点击润色键即为帮回。无论开关如何，您都可以从润色风格下拉框或剪贴板记录中点击帮回。“复制后弹出帮回键”默认开启，可以在 App 的“接口和提示词 › 接口”的“润色”一栏中关闭，也可以用润色风格下拉框中“帮回”一行的图钉切换；关闭润色时，帮回也一并不可用。读取到的文字会存入剪贴板记录，生成的回复和润色、问答一起存入 AI 历史记录，都只保存在本机。别人发给您的消息里可能含有对方的个人信息，请只对您有权处理的内容使用帮回。

### （三）识意问答与联网（联网仅在问答接口为千问、Kimi、智谱或腾讯混元时可用）

**仅在您主动在键盘里提问时**，本应用会将您输入的问题，以及输入框中的文字（如有，选中时仅为选中部分），直接发送至您为识意问答配置的模型服务接口。您可以在“接口”页的“问答”中单独设置识意问答使用的接口（服务商、地址、模型和 API 密钥均由您填写），未单独设置时使用上述主接口。问答接口地址同样会在首次发送前单独征得您的同意。

“识意问答联网”分为“开”“每次询问”“禁止”三档，中国大陆默认“禁止”，其他地区默认“开”，您可以随时在“问答”页更改。中国大陆地区预设的问答服务商均为已完成生成式人工智能服务备案的境内服务商。联网只在识意问答时使用，改写不调用联网搜索。是否需要联网由模型根据问题先行判断；需要联网时，选“开”且已同意过该服务商的会直接联网，选“每次询问”或首次使用该服务商时会先在回答框中征得您的同意，选“禁止”时不会联网，仅提示您可前往开启。各服务商的方式和发送内容如下：

1. **Kimi（北京月之暗面科技有限公司）：** 模型判断需要最新信息时，键盘使用**您自己填写的 Kimi API 密钥**，将**您输入的问题本身**（原文，不包含输入框中的其他文字、通讯录或其他个人信息）直接发送至 Kimi 的联网搜索接口，再把搜索结果连同问题发给模型生成回答。
2. **通义千问（阿里云）、智谱 GLM（北京智谱华章科技股份有限公司）、腾讯混元（深圳市腾讯计算机系统有限公司，经腾讯云 TokenHub）：** 联网由服务商自带的搜索功能完成。键盘另发一次开启联网的问答请求，其中**仅包含您输入的问题本身**（不包含输入框中的其他文字、通讯录或其他个人信息），由服务商根据问题生成搜索词、检索公开网页信息并生成回答。

以上请求均使用**您自己填写的 API 密钥**直接发送给对应服务商，不经过我们的服务器。征得同意时，键盘会提示内容将发送给哪家服务商及收费方式。

联网搜索按次计费，费用由对应服务商从**您在该服务商的账户**扣除（Kimi、智谱目前约每次 0.01 元，千问按阿里云百炼的价格，腾讯混元按腾讯云 TokenHub 的价格，均以官方价格为准），我们不收取任何费用。

选择“禁止”或在回答框中拒绝联网时，问题只发送给模型本身，不会联网搜索。回答同样以“AI问答”标签提示，内容可能不准确或过时，请您自行核对。

### （四）试用与购买

本应用提供 14 天免费试用（App Store 中的 0 元商品“14 天试用”，您点击“开始 14 天免费试用”后才开始计算）；未开始试用或试用结束后，AI 功能每天可免费使用一定次数，也可通过 App Store 一次性购买解锁。付款由 Apple 处理，我们不会获得您的付款信息。本应用通过 Apple 提供的接口读取您在本应用中的试用和购买记录，用于计算试用期和确认是否已购买。

### （五）通讯录（可选）

仅在您开启“使用通讯录里的名字”后，键盘通过系统接口读取联系人姓名作为候选词，不读取电话号码等其他信息，也不会上传。您可以随时关闭该开关或在系统设置中撤回通讯录权限。

### （六）使用统计

为了在 App 中向您展示使用情况，本应用按天记录 AI 的使用次数、耗时和所用风格，联想词的显示和选用次数等打字计数，以及您保存的常用词各自被选用的次数（按词记录，会记下对应的常用词本身）；另外，润色和问答各保存最近 20 次请求的记录（包括“测试连接”和提示词的“AI 优化”，满了删除最早的）：请求时间、耗时、联网搜索耗时、成功与否、失败类型（如超时、网络错误、余额不足，只记类型代码）、风格名和模型名。这些记录不包含您发送的文字、得到的回答和服务商返回的错误内容。这些记录**只保存在您的设备上，按天的计数保留 30 天，不上传、不同步**；除您自己保存的常用词外，不包含您输入的任何内容。您可以在“设置 › 隐私”中点“清除使用统计”删除。

### （七）反馈

**仅在您在“反馈问题”页面主动填写并点击提交时**，本应用会通过加密连接（HTTPS）将以下信息发送至我们位于中国大陆的服务器（enclavekb.cn）：您填写的反馈内容和反馈类型；您选填的联系方式（用于回复您）；您选择附上的截图（最多 3 张）；App 版本、设备型号、系统版本、界面语言和 App Store 地区；以及在您选择附上时，本机的诊断记录（闪退、卡顿记录，不含您输入的文字）。

服务器收到后立即通过邮件服务（腾讯 QQ 邮箱）转发给我们，**服务器上不保存反馈内容**。为防止滥用，服务器会按 IP 地址限制提交频率，计数仅保存在内存中，24 小时内清除。反馈邮件保存在我们的邮箱中，仅用于处理您的问题和改进本应用，处理完毕后最长保存 12 个月；您可以随时发邮件至 {email} 要求删除。**您的反馈信息将传输至中国境外，由我们使用的 Google 邮箱（Google LLC，美国）接收处理**；提交前本应用会以单独勾选的方式征得您的同意，您不勾选的，无法提交反馈。不提交反馈不影响您使用本应用的任何功能。

## 三、在设备本地存储的信息

[[icloud]]以下信息保存在您的设备上；除您开启下文“iCloud 同步”的情形外，不会离开您的设备：[[/icloud]][[no-icloud]]以下信息仅保存在您的设备上：[[/no-icloud]]

1. 您填写的模型服务 API 密钥（包括主接口、问答接口及您保存的接口方案），保存在系统钥匙串中；[[icloud]]如您开启“同步接口 Key”，还会经 iCloud 钥匙串同步到您登录同一 Apple 账户的其他设备；[[/icloud]]
2. AI 历史记录（润色、问答和帮回），包括原文与生成结果；
3. 剪贴板记录：您在键盘中点开剪贴板时读取到的文字，以及您开启“自动保存复制的内容”后键盘读取到的文字，默认最多 20 条（可设为 10、20、50 或 100 条）；
4. 拼音输入学习记录；
5. 您的提示词、常用词、键盘、接口及语言设置；
6. 试用开始日期、购买状态、当日 AI 使用次数和使用统计（见第二条第（六）项）；
7. 您同意本政策的版本和时间；
8. 帮回进行中的状态：为了在键盘收起再弹出后，仍能接着判断您在帮回后打的字，本应用会在本机供 App 和键盘共用的存储区（App Group）中暂存本次帮回的状态，包括开始时间、对应的 AI 历史记录编号、帮回结果的版本序号、系统给输入框的随机编号、剪贴板变更计数、是否已离开帮回等状态标记，以及输入框中光标前后文字的单向摘要（用一个只保存在本机钥匙串、不随 iCloud 钥匙串同步的随机密钥计算，没有这个密钥无法由摘要推出文字）。这些状态不包含文字本身：您打的字在键盘运行时只保存在内存中，键盘收起即清除；点击帮回时作为“您想表达的意思”发送的文字，会和生成的回复一起存入 AI 历史记录（见第 2 项）。这些状态不上传、不经 iCloud 同步、不进入本应用的备份文件；离开帮回（例如粘贴、换输入框、发送后输入框被清空）时删除摘要，本次帮回结束、开始新一次帮回、清除 AI 历史记录、撤回对本政策的同意或选择“仅使用基础功能”时整条删除，密钥也一并删除。iOS 卸载 App 时不会删除钥匙串中的内容，因此卸载后这把密钥可能留在本机钥匙串中，本应用重新安装后第一次打开时会将其删除；它只是一个随机数，不含个人信息，没有对应的状态记录时也对不上任何内容。

AI 历史记录仅保存在本机，不会上传。您可以在“历史”页右上角的 ⋯ 菜单中关闭记录、设置保留时长或清空历史；在“设置 › 隐私”中可以清除 AI 历史记录和拼音输入学习记录。

默认情况下，本应用**只在您使用键盘上的剪贴板（点开剪贴板面板，或点击其中的“点一下粘贴”）或点击“帮回”时**读取系统剪贴板：点开剪贴板面板时，如有新复制的文字，会读取并存为剪贴板记录的第一条，不会自动粘贴，您点击该条才会输入；剪贴板一栏收起时不读取。读取时系统会显示“飞地输入法粘贴自…”的提示。

如您在 App 的“键盘”页开启“**自动保存复制的内容**”（**默认关闭**），在键盘显示于屏幕上期间，每当发现有新复制的文字，键盘就会读取并存入剪贴板记录；此时即使您没有点击，系统也会显示上述提示。键盘收起时本应用无法运行，不会读取剪贴板，因此键盘收起期间复制的多段文字只能存下最后一段。第一次开启时，App 会先说明上述做法，经您确认后才开启。关闭该开关后，恢复为上一段的默认方式。

无论是否开启，本应用都不会在后台读取或监听剪贴板，也不会上传剪贴板内容；判断剪贴板是否有新内容时只查看系统提供的变更标记和内容类型，不读取内容。系统标记为隐藏的内容（例如密码管理器复制的密码）和纯数字（例如短信验证码、手机号）不会被自动读取或存入记录，只在您点击“点一下粘贴”时读取并输入，也不保存。剪贴板记录仅保存在本机，默认最多 20 条（可在 App 的“键盘”页设为 10、20、50 或 100 条，超过上限时删除最早的一条），超过 24 小时自动删除，不会上传；您可以在剪贴板面板中删除单条记录，在 App 的“键盘”页清除全部剪贴板记录，或关闭“剪贴板记录”开关（关闭时已有记录一并删除，自动保存也随之停止）。

**卸载本应用后，上述信息将从设备上删除**（购买记录由 App Store 保存，重新安装后可恢复）。但 iOS 卸载 App 时不会删除钥匙串中的内容：您填写的 API 密钥会留在本机钥匙串中，重新安装后可能被本应用重新读取并继续使用；如需删除，请在卸载前在 App 中删除这些密钥或接口方案。第 8 项所用的密钥见该项。如您开启了 iOS 的 iCloud 云备份或电脑备份，保存在设备上的上述信息可能会随整机备份一起保存；整机备份由 Apple 和您的设备处理，我们接触不到。[[icloud]]已同步到 iCloud 的数据不会随卸载删除，删除方法见下文“iCloud 同步”。[[/icloud]]

**备份与恢复：** 在“设置 › 同步 › 同步与备份”中，您可以把数据导出为备份文件，或从备份文件恢复。备份文件存放的位置由您在系统文件选择器中选择，例如本机或 iCloud 云盘，由您自行保管和删除。备份文件默认包含您的设置（包括您保存的接口方案，不含密钥）、常用词、提示词和拼音学习记录；AI 历史记录默认不包含，可以勾选。备份文件**默认不包含 API 密钥**；如您主动勾选，密钥会用您设置的密码加密（PBKDF2 + AES-GCM）后写入备份文件，我们不保存这个密码，也无法帮您找回。剪贴板记录、购买状态和试用信息从不包含在备份文件中：购买可在新设备上通过“恢复购买”找回，试用期不会因恢复备份而重置或延长。导出和恢复都在您的设备上完成，**我们的服务器接触不到您的备份**。[[icloud]]

**iCloud 同步（默认关闭）：** 在“设置 › 同步 › 同步与备份”中开启“iCloud 同步”后，App 主程序会把以下数据同步到**您自己的 iCloud 账户**（Apple 的 CloudKit 私有数据库），供您登录同一 Apple 账户的其他设备合并使用：

1. 拼音输入学习记录（学到的词）；
2. 常用词和键盘常用语；
3. 润色风格和问答风格，以及润色、问答的开关、联网倾向、固定在 AI 栏上的风格，以及帮回的“复制后弹出帮回键”开关；如您另外开启“同步接口 Key”，还包括您保存的接口方案（服务商、地址、模型等）。

以下数据**不同步**：API 密钥和接口方案（除非您另行开启下文的“同步接口 Key”）、AI 历史记录、剪贴板记录、英文输入学习记录和纠错记录、键盘布局和双拼、模糊音、声音振动、外观等键盘设置、通讯录姓名、购买和试用信息、您对本政策和各接口地址的同意记录、使用统计和诊断记录。

您在一台设备上删除或修改的常用词和键盘常用语，原来的那一条会以删除记录的形式（包含原文）在 iCloud 中保留 180 天，以便其他设备同步删除，之后不再保留。

同步的内容存放在 CloudKit 的加密字段中，**端到端加密**，加密密钥保存在您的 iCloud 钥匙串中，**我们和 Apple 都无法读取**。为区分您的各台设备，iCloud 中还会保存每台设备的设备名称（默认取系统提供的名称，可在同步设置中修改）、型号（iPhone 或 iPad）、App 版本和同步状态，这些以及上述删除记录、下文的 Key 指纹也都存放在加密字段中；不加密的只有随机生成、不含个人信息的记录编号，以及 iCloud 存储所需的记录类型、大小和创建、修改时间。如您的 iCloud 账户无法使用加密字段，同步会停止，不会以不加密的方式上传。我们的服务器不参与同步，接触不到同步的数据。

同步只在 App 主程序中进行：打开 App 时、在 App 中修改润色或问答风格、AI 接口、接口方案或 API 密钥约 3 秒后、点击“立即同步”时、收到 iCloud 的变更通知时，以及系统分配的后台时间（通常在设备充电时）。键盘不连接 iCloud。

**同步接口 Key（默认关闭）：** 开启 iCloud 同步后，您可以另行开启此项，每台设备分别决定。开启后，您保存的接口方案也会随上述加密字段同步，API 密钥则通过 Apple 的 iCloud 钥匙串同步到您的其他设备，端到端加密，我们和 Apple 都无法读取。为判断各台设备的接口方案是否配着同一个 Key，iCloud 中会随接口方案保存每个 Key 的指纹：由 Key 经 SHA-256 单向计算得到的 16 位十六进制字符，无法反推出 Key。开启期间，在一台设备上删除接口方案或密钥，其他设备上对应的密钥也会被删除。关闭此项时，本机保留密钥；您可以选择同时从 iCloud 钥匙串中删除，这样其他设备上的密钥也会删除。此项需要您在 iOS 设置中打开 iCloud 钥匙串（“密码”同步）才能生效。

**清除与关闭：** 开启 iCloud 同步时，在“设置 › 隐私”中清除拼音输入学习记录，会清除您所有设备上的学习记录：当前设备立即清除，其他设备在下次同步时清除，它们存放在 iCloud 中的副本也随之替换为清除后的内容。长期未同步的旧设备，其在 iCloud 中的旧副本不会再合并到其他设备，但会一直保留，直至您在同步设置的“设备”中删除该设备。在键盘上删除某个学到的词，只对当前设备生效。在同步设置中，您可以删除不再使用的旧设备的数据。关闭 iCloud 同步时，本应用会询问是否同时删除 iCloud 中本应用的数据。您也可以随时在 iOS“设置 › Apple 账户 › iCloud › 管理账户储存空间”中查看和删除本应用的 iCloud 数据。退出或更换 Apple 账户时，同步自动暂停，不会把本机数据合并到另一个账户。

使用中国大陆 Apple 账户时，iCloud 服务由云上贵州大数据产业发展有限公司运营，数据存储在中国境内。[[/icloud]]

## 四、权限说明

**允许完全访问（键盘）：** 用于联网调用您配置的模型接口、按键振动、与 App 同步设置。不开启时，拼音和英文输入正常，AI 功能不可用。

**通讯录（可选）：** 用于读取联系人姓名作为候选词。不开启时，候选词中不出现联系人姓名。

**剪贴板：** 键盘读取剪贴板需要开启“允许完全访问”。默认只在您点开剪贴板或点击“帮回”时读取；您开启“自动保存复制的内容”（默认关闭）后，键盘显示时发现新复制的文字也会读取并保存在本机（见第三条）。

[[icloud]]**后台 App 刷新：** 开启 iCloud 同步后，App 主程序会利用系统的后台刷新在后台同步。您可以在 iOS“设置 › 通用 › 后台 App 刷新”中关闭；关闭后，或设备处于低电量模式时，基本只在您打开本应用时同步。

[[/icloud]]本应用不申请定位、相机、麦克风、相册等权限。

## 五、第三方服务

1. 本应用**未集成任何第三方统计、广告、推送或崩溃报告 SDK**。本应用使用的开源输入引擎 Rime 在本地运行，不联网。
2. AI 功能所使用的模型服务由您自行选择和配置，您与该服务提供方之间的数据处理关系受其服务条款和隐私政策约束。
3. 如您开启识意问答联网，联网搜索由您选择的问答服务商（千问、Kimi、智谱或腾讯混元）完成，适用该服务商的服务条款和隐私政策。
4. 购买由 Apple 的 App Store 处理，适用 Apple 的隐私政策。
5. 您提交的反馈通过腾讯 QQ 邮箱的发信服务转发给我们，适用腾讯的隐私政策。
6. 热门词库和整句模型可能从 GitHub（GitHub, Inc.，美国）下载，适用 GitHub 的隐私声明（见第二条第（一）项）。
[[icloud]]7. 如您开启 iCloud 同步，或把备份文件存到 iCloud 云盘，相关数据存储在您自己的 iCloud 账户中，适用 Apple 的隐私政策；使用中国大陆 Apple 账户的，iCloud 由云上贵州大数据产业发展有限公司运营，适用《iCloud（云上贵州运营）条款与条件》。iCloud 同步的内容端到端加密，Apple 和云上贵州均无法读取。[[/icloud]][[no-icloud]]7. 如您把备份文件存到 iCloud 云盘，相关数据存储在您自己的 iCloud 账户中，适用 Apple 的隐私政策；使用中国大陆 Apple 账户的，iCloud 由云上贵州大数据产业发展有限公司运营，适用《iCloud（云上贵州运营）条款与条件》。[[/no-icloud]]

## 六、您的权利

1. **查阅和删除：** [[icloud]]您的信息保存在您的设备上；开启 iCloud 同步时，也保存在您自己的 iCloud 中。[[/icloud]][[no-icloud]]您的信息都保存在您的设备上。[[/no-icloud]]您可以在本应用内查看 AI 历史记录、剪贴板记录和设置，并随时在“设置 › 隐私”中清除；在 App 的“键盘”页可以关闭“剪贴板记录”（已有记录一并删除）或清除剪贴板记录；[[icloud]]可以关闭 iCloud 同步并删除 iCloud 中的数据；[[/icloud]]或卸载本应用删除设备上的信息（钥匙串中的内容除外，见第三条）。
2. **撤回同意：** 您可以在“设置 › 隐私”中撤回对本政策的同意，撤回后本应用回到基础输入功能模式。您也可以仅撤回本机全部 AI 接口的发送授权，这不影响您对本政策的同意或词库更新与下载。此后，当您主动使用 AI 时，本应用会在首次向各实际使用的地址发送前分别征得您的同意。撤回同意不影响撤回前基于您的同意已进行的处理。
3. **关闭权限：** 您可以随时在系统设置中关闭“允许完全访问”或通讯录权限。
4. **联系我们：** 对以上权利的行使有任何问题，可通过第九条的方式联系我们。

由于我们不持有您的任何个人信息，无法也无需为您提供账号注销服务。

## 七、未成年人保护

本应用不面向 14 周岁以下的未成年人。若您是 14 周岁以下的未成年人，请在监护人的陪同和同意下使用本应用。

## 八、本政策的更新

我们可能适时修订本政策，修订后的政策将在本应用内发布，并更新版本号和生效日期。**如修订涉及信息处理方式的重大变更，我们将在您下次打开本应用时以弹窗方式通知您并重新征求您的同意。**

## 九、联系我们

开发者：{developer}（个人开发者）
电子邮箱：{email}
ICP 备案号：皖ICP备2026038401号-1A

我们将在收到您的反馈后 15 个工作日内答复。如您对我们的答复不满意，可以向网信、工信等有关主管部门投诉或举报。

## 十、欧洲经济区、英国和瑞士用户的补充说明

如您位于欧洲经济区（EEA）、英国或瑞士，除上文外，以下说明也适用于您（依据欧盟《通用数据保护条例》（GDPR）、英国 GDPR 和瑞士《联邦数据保护法》）。

1. **控制者：** 我们处理的个人信息由本应用开发者{developer}（个人开发者，位于中国）负责，联系邮箱见第九条。我们没有在欧盟、英国或瑞士指定代表，您可以直接通过邮件联系我们。
2. **我们实际处理的信息和法律依据：** 本应用的大部分数据只保存在您的设备上或您自己的 iCloud 中，我们接触不到（见第三条）。AI 请求由您直接发送给您选择的服务商，我们收不到，该服务商自行负责其处理。我们自己处理的只有：
   - **您提交的反馈**（反馈内容、联系方式、截图、设备信息和诊断记录）：依据是您的同意（GDPR 第 6(1)(a) 条，您选择提交并勾选同意），以及我们回复您、改进本应用的正当利益（第 6(1)(f) 条）。
   - **从我们的服务器获取词库清单、下载或自动更新词库、下载整句模型时，服务器的访问日志**（IP 地址、时间、请求地址、设备标识，保存 6 个月。“自动更新词库”默认开启：您同意本政策后会先检查一次，之后开启时约每 7 天、以及您打开热门词库页时获取词库清单；连接哪条线路见第二条第（一）项），以及**反馈接口的频率限制计数**（只在内存中，24 小时内清除）：依据是保障服务安全、防止滥用和依法留存日志的正当利益（第 6(1)(f) 条）。
   - **从 GitHub 获取词库清单、词库或整句模型**时，请求由您的设备直接发给 GitHub，GitHub 自行负责其处理，我们收不到您的 IP 地址。由本应用发起这类连接，依据是稳定提供词库下载和更新的正当利益（第 6(1)(f) 条）。
   - **试用和购买**由 Apple 处理，Apple 是这部分信息的控制者，我们只在您的设备上读取购买状态。
3. **处理地点：** 我们（开发者）和我们的服务器（enclavekb.cn）都在中国大陆，反馈邮件由 Google 邮箱（Google LLC，美国）接收。反馈和我们服务器的访问日志由您的设备直接发送给我们，在中国大陆和美国处理；连接 GitHub 时，信息由您的设备直接发送给 GitHub，在美国等地处理。欧盟委员会没有认定中国对个人信息的保护水平足够，您的信息在那里可能得不到与欧洲同等的保护。提交反馈前，本应用会单独征得您的同意。App Store 地区不是中国大陆的，热门词库默认先用 GitHub，但 GitHub 没有响应、返回错误（包括限制访问频率）、下载中断、文件校验不通过或词库版本较旧时，会自动改用我们位于中国大陆的服务器，之后也可能先用它。**因此，只要“自动更新词库”开着，或您点击“检查更新”、下载在线词库，就不能保证不连接中国大陆的服务器。** 如您不希望信息发往中国大陆，可以：不提交反馈；关闭“自动更新词库”，并且不点击“检查更新”、不下载在线词库；下载整句模型时选择“非中国大陆”线路。同意本政策后本应用会先检查一次词库更新，这次检查也可能连接我们的服务器；如您希望完全不连接我们的服务器，可以在首次说明页选择“仅使用基础功能”，并且不提交反馈，拼音输入照常可用，但 AI 功能不可用。您也可以随时发邮件反对上述处理（GDPR 第 21 条）。Google LLC 参加了欧盟-美国数据隐私框架；GitHub 在其隐私声明中表示遵守该框架及其英国扩展和瑞士-美国数据隐私框架。
4. **您的权利：** 您有权访问、更正、删除您的个人信息，限制或反对处理，获取可携带的副本，并可随时撤回同意（不影响撤回前处理的合法性）。请发邮件至第九条的地址，我们会在一个月内答复。您也可以向您所在地的数据保护监管机构投诉；在英国是信息专员办公室（ICO），在瑞士是联邦数据保护和信息专员（FDPIC）。
5. **保存期限：** 反馈邮件在问题处理完毕后最长保存 12 个月；访问日志保存 6 个月；频率限制计数 24 小时内清除。
6. **自动化决策：** 我们不进行对您产生法律效力或类似重大影响的自动化决策或画像。
7. **儿童：** 如您未达到所在国家规定的可以自行同意的年龄（13 至 16 岁，因国家而异），请在父母或监护人同意后再提交反馈。
"""

    private static let en = """
## Introduction

Enclave (the "App") is provided by {developer} ("we", "us"). This Privacy Policy explains how information is handled when you use the App and its keyboard extension, and describes your rights.

## 1. Information We Collect

The App has no user accounts. Your AI requests go straight from your device to the provider you chose, with no third-party relay, and we never collect or upload what you type. Our own server is used only to receive feedback you choose to send (see "Feedback" below) and to offer dictionary downloads and updates.[[icloud]] If you turn on iCloud Sync, data such as your learned words is stored, end-to-end encrypted, in your own iCloud account. Neither we nor Apple can read it (see "iCloud Sync" in section 3).[[/icloud]]

## 2. How Each Feature Handles Information

### Typing

Pinyin input, candidate generation and input learning are performed entirely on your device. No content is transmitted over the network.[[icloud]] The keyboard itself never connects to iCloud.[[/icloud]]

The App fetches the following files from file servers. The requests contain nothing you type.

1. **Popular dictionaries.** Online dictionaries you download under Keyboard › Dictionaries › Popular dictionaries (such as the encyclopedia or medical dictionary) have two download sources: our server enclavekb.cn in mainland China, and GitHub (operated by GitHub, Inc. in the United States). If your App Store region is mainland China, the App tries enclavekb.cn first; in all other regions it tries GitHub first. **If the first source does not respond, returns an error (including rate limiting), the download is interrupted, a file fails its integrity check or the dictionary version there is older, the App switches to the other source automatically without asking again. From then on it tries the source that last worked first. This means that, whatever your region, the App may connect to either source, and the server it connects to can see your IP address.** "**Auto-Update Dictionaries**" is **on by default**: while it is on, the App fetches the dictionary list from these sources when you open the Popular dictionaries page, to show what can be downloaded or updated; and about every 7 days (when you open the App, or during background refresh when the system allows it) the App fetches the dictionary list from these sources, and if a dictionary you downloaded or one built into the App (such as games, internet slang or idioms) has a new version, it downloads and replaces it automatically. It does not download automatically in Low Data Mode. You can turn off "Auto-Update Dictionaries" on the Popular dictionaries page; the App then does not fetch the list when you open that page, and connects to these sources only when you tap "Check Now", download a dictionary, or download the sentence model from the "Mainland China" source (see the next item). Checking for updates and downloading dictionaries may still connect to either source; downloading the sentence model from that source connects only to enclavekb.cn. You then update by hand.
2. **Sentence model.** The sentence model in the Pinyin settings is downloaded only when you tap Download, Update, Resume or Retry; if a download is interrupted, the App retries it automatically. You can choose the download source "Outside Mainland China" (GitHub) or "Mainland China" (our server enclavekb.cn); the default follows your App Store region. The sentence model is downloaded only from the source you choose, and the App never switches it to the other source automatically. With "Mainland China", each time a download starts or restarts, the App first fetches the dictionary list from enclavekb.cn once to get the sentence model's file address and checksum. This happens whether or not "Auto-Update Dictionaries" is on, and the request contains nothing you type. With "Outside Mainland China", the App does not fetch the list. When a new version of the sentence model is available, the App only tells you and does not download it automatically.

When the App connects to our server, the server keeps access logs (IP address, time, requested address, device identifier) for 6 months as required by law, then deletes them.

When the App connects to GitHub, your device sends the request directly to GitHub. GitHub receives your IP address, the time, the file requested, and information the system adds automatically, such as the App version, OS version and language. GitHub processes and keeps this information in the United States and other countries under its privacy statement (https://docs.github.com/en/site-policy/privacy-policies/github-general-privacy-statement), and you can exercise your rights with GitHub as described there. We cannot see these access records; at most, we can see the total number of times a file has been downloaded.

Dictionaries you import from a file (.scel cell dictionaries or Rime .dict.yaml files) are read and converted on your device and never uploaded.

### AI Polish

Only when you tap to polish (the Polish key or a style pinned to the AI bar, Polish after pressing Return in the intent box, or Polish on a result in the answer card), the App sends the following directly to the model service API you configured for Polish (the main API):

- the text to polish: the text in the current input field, or only the selected portion if text is selected; when you polish a result again in the answer card (such as a Help Reply reply), that result (or your edited version, if you already put it in the field and changed it);
- any instructions you wrote in the intent box;
- the description of the polish style you chose.

If you write something in the intent box and tap Ask, and the keyboard judges it to be an instruction for changing your text, it is also sent to the Polish API as described here.

This information is processed by the model service provider you have chosen, under that provider's privacy policy. It does not pass through our servers, and we have no access to it.

Before the first transmission, and whenever you change the endpoint address, the App shows you where the text will be sent and asks for your separate consent. Nothing is sent without your consent.

**AI-generated content:** Text returned by AI features is generated by the model you configured, and the App labels it on screen with tags such as "AI-generated", "AI edit" and "AI Q&A". It may be inaccurate, so please check it before use. We never insert any marker into your text.

**AI Help Reply.** Help Reply is a kind of Polish: it writes one reply, in your current polish style, to a message you copied from someone else. **Only when you tap Help Reply** (Help Reply at the top of the polish style menu, the Help Reply key that pops up next to the Ask key after you copy something, the Polish key when it shows the Help Reply icon and the input field is empty, or "Help Reply to This" in the long-press menu of a clipboard item), the App reads the system clipboard (the system shows its "pasted from" banner when it does; when you start from a clipboard item, the item already saved on your device is used) and sends the following directly to the model service API you configured for Polish (the main API above): the text you copied; the description of your current polish style; any instructions you wrote in the intent box; and the text in the current input field, if any (only the selected portion if text is selected), as what you want to say. The consent you gave for the Polish API address applies. Help Reply never uses web search. Before you tap, the keyboard only uses the change marker and content type the system provides (for example whether it is a link or just a number) to tell whether there is something new to reply to, and does not read the contents for Help Reply (if you turn on "Auto-Save Copied Text" described in section 3, newly copied text is read and saved to your clipboard history, but it is not sent to any model service until you tap Help Reply). When there is: with "Show Help Reply key after copying" on, a Help Reply key pops up next to the Ask key; with it off, only the Polish key's icon changes to the Help Reply icon, and tapping Polish with an empty input field starts Help Reply. Either way, you can tap Help Reply from the polish style menu or your clipboard history. "Show Help Reply key after copying" is on by default. You can turn it off in the Polish section under API & Prompts › API in the App, or with the pin on the Help Reply row of the polish style menu. When Polish is turned off, Help Reply is unavailable too. The text read is saved to your clipboard history, and the reply is saved to your AI history along with Polish and Ask, all only on your device. Messages from other people may contain their personal information, so please use Help Reply only on content you are entitled to process.

### Ask Answers and Web Search (web search only with a Qwen, Kimi, Zhipu or Tencent Hunyuan answers API)

**Only when you actively ask a question in the keyboard**, the App sends your question, plus the text in the input field if any (just the selection, if there is one), directly to the model service API you configured for Ask answers. On the API page, under Answers, you can set a separate API for Ask answers (you enter the provider, URL, model and API key); if you don't, the main API above is used. Before the first transmission to an answers API address, the App also asks for your separate consent.

Web search in Ask has three settings: On, Ask each time and Off. It is Off by default in mainland China and On in other regions, and you can change it at any time on the Answers page. In mainland China, the preset answer providers are all domestic providers that have completed generative AI service filing. Web search is used only for answers; rewrites never call web search. The model first decides from the question whether it needs the web. If it does: with On, and once you have agreed for that provider, it searches; with Ask each time, or the first time you use a provider, the keyboard asks for your consent in the answer box first; with Off, nothing is searched and the keyboard only tells you where to turn it on. How each provider searches and what is sent:

1. **Kimi (Beijing Moonshot AI Technology Co., Ltd.):** When the model needs current information, the keyboard uses **the Kimi API key you entered** to send **only your question itself**, as typed (no other text in the input field, no contacts or other personal information), directly to Kimi's web search API, then sends the results with the question to the model to produce an answer.
2. **Qwen (Alibaba Cloud), Zhipu GLM (Beijing Zhipu Huazhang Technology Co., Ltd.) and Tencent Hunyuan (Shenzhen Tencent Computer Systems Co., Ltd., via Tencent Cloud TokenHub):** Search is built into the provider's service. The keyboard sends a separate answer request with search turned on that contains **only your question itself** (no other text in the input field, no contacts or other personal information). The provider generates search terms from the question, searches public web pages and produces an answer.

All of these requests go directly to the provider using **the API key you entered** and do not pass through our servers. When asking for consent, the keyboard tells you which provider will receive the content and how it is billed.

Each search is billed by the provider to **your account with that provider** (Kimi and Zhipu currently about ¥0.01 per search, Qwen per Alibaba Cloud Model Studio pricing, Tencent Hunyuan per Tencent Cloud TokenHub pricing; see each provider's official pricing). We charge nothing.

When web search is Off, or you decline it in the answer box, your question goes only to the model. Answers are labeled "AI Q&A" and may be inaccurate or out of date, so please check them yourself.

### Free Trial and Purchase

The App offers a 14-day free trial (a free item, "14-day Trial", on the App Store; it starts only when you tap "Start 14-day free trial"). Before you start the trial, or after it ends, AI features can be used a limited number of times per day for free, or unlocked with a one-time purchase on the App Store. Payment is handled by Apple, and we never receive your payment details. The App uses Apple's interfaces to read your trial and purchase records for the App, to calculate the trial and confirm the purchase. Daily usage counts are stored only on your device.

### Usage Statistics

To show you how you use the App, the App records daily counts of AI use (with how long it took and which style was used), typing counts such as how often suggestions are shown and picked, and how many times each of your saved words was picked (counted per word, so the saved word itself is stored). It also keeps a record of the last 20 Polish requests and the last 20 Ask requests (including connection tests and "Improve with AI" for prompts; the oldest is removed when full): when each was made, how long it took, web search time, whether it succeeded, the type of failure (such as timeout, network error or insufficient balance, stored only as a code), and the style and model names. These records contain neither the text you sent, nor the answers, nor the error messages returned by the provider. These records **stay only on your device: daily counts are kept for 30 days, and nothing is uploaded or synced**. Apart from your own saved words, they contain nothing you type. You can delete them under Settings › Privacy › "Clear Usage Stats".

### Feedback

**Only when you fill in and submit the form on the Send Feedback page**, the App sends the following over an encrypted connection (HTTPS) to our server in mainland China (enclavekb.cn): your feedback and its category; the contact details you choose to add, so we can reply; any screenshots you choose to attach (up to 3); the App version, device model, OS version, interface language and App Store region; and, if you choose to attach them, the diagnostic records on your device (crash and hang records, which never include what you type).

The server forwards it to us by email right away (sent through Tencent QQ Mail) and **does not store your feedback**. To prevent abuse, the server limits how often each IP address can submit; these counts are kept only in memory and cleared within 24 hours. The feedback email stays in our mailbox, is used only to handle your request and improve the App, and is kept for at most 12 months after your request is handled. You can ask us to delete it at any time by writing to {email}. Your feedback is received and handled in our Google mailbox (Google LLC, United States), outside mainland China. Before you submit, the App asks you to tick a separate consent box; you cannot submit feedback without it. You can use every feature of the App without sending feedback.

## 3. Information Stored on Your Device

[[icloud]]The following is stored on your device and never leaves it, except as described under "iCloud Sync" below if you turn it on:[[/icloud]][[no-icloud]]The following is stored only on your device:[[/no-icloud]]

- the model service API keys you entered (for the main API, the answers API and any API setups you saved), in the system Keychain;[[icloud]] if you turn on "Sync API Keys", they are also synced through iCloud Keychain to your other devices signed in to the same Apple Account;[[/icloud]]
- your AI history (Polish, Ask and Help Reply), including the original text and the results;
- your clipboard history: text read when you open the clipboard in the keyboard, and text the keyboard reads after you turn on "Auto-Save Copied Text", up to 20 items by default (you can set 10, 20, 50 or 100);
- your pinyin input learning data;
- your style, keyboard, endpoint and language settings;
- the trial start date, purchase status, today's AI usage count and usage statistics (see "Usage Statistics" above);
- the state of a Help Reply in progress: so that the keyboard can keep working out what you type after Help Reply even after it is hidden and shown again, the App keeps the state of the current Help Reply in storage on your device shared by the App and the keyboard (an App Group): when it started, the matching AI history entry number, the version number of the Help Reply result, the random identifier the system gives the text field, the clipboard change count, status flags such as whether you have left Help Reply, and a one-way digest of the text around the cursor in the text field (computed with a random key kept only in this device's Keychain and not synced through iCloud Keychain; without that key the text cannot be worked out from the digest). This state does not contain the text itself: what you type is kept only in the keyboard's memory while it is running and cleared when the keyboard is hidden; the text sent as "what you want to say" when you tap Help Reply is saved in your AI history together with the reply. This state is never uploaded, synced through iCloud or included in the App's backup files. The digest is deleted when you leave Help Reply (for example by pasting, switching text fields, or when the text field is cleared after sending), and the whole entry is deleted when that Help Reply ends, when you start a new one, when you clear your AI history, when you withdraw your consent to this Privacy Policy, or when you choose "Basic Features Only", and the key is deleted with it. iOS does not delete Keychain items when an app is deleted, so the key may remain in this device's Keychain after you delete the App; the App deletes it the first time it is opened after being reinstalled. The key is only a random number, contains no personal information, and matches nothing without the state entry.

Your AI history stays on your device and is never uploaded. From the ⋯ menu at the top right of the History tab you can turn history off, choose how long it is kept, or clear it; under Settings › Privacy you can clear the AI history and the input learning data.

By default, the App reads the system clipboard **only when you use the clipboard in the keyboard (opening the clipboard panel, or tapping "Tap to paste" in it) or tap Help Reply**. When you open the clipboard panel and there is newly copied text, it is read and saved as the first item of your clipboard history; it is not pasted until you tap it. Nothing is read while the clipboard column is collapsed. The system shows a "pasted from" banner for the App whenever the clipboard is read.

If you turn on "**Auto-Save Copied Text**" on the App's Keyboard page (**off by default**), then while the keyboard is on screen, the keyboard reads any newly copied text and saves it to your clipboard history, and the system shows the banner even though you did not tap anything. The App cannot run while the keyboard is hidden and does not read the clipboard then, so if you copy several things while the keyboard is hidden, only the last one can be saved. The first time you turn it on, the App explains this and turns it on only after you confirm. When you turn the switch off, the default behavior above applies again.

Either way, the App never reads or monitors the clipboard in the background and never uploads clipboard contents. To tell whether there is something new, it only checks the change marker and content type the system provides, without reading the contents. Content the system marks as concealed (such as a password copied from a password manager) and text that is only digits (such as a verification code or phone number) is never read or saved automatically; it is read only when you tap "Tap to paste", and then it is entered but not saved. Clipboard history stays on your device only, is limited to 20 items by default (you can set 10, 20, 50 or 100 on the App's Keyboard page; when the limit is reached, the oldest item is deleted), is deleted automatically after 24 hours, and is never uploaded. You can delete single items in the clipboard panel, clear all of them on the App's Keyboard page, or turn off Clipboard History there (which also deletes existing items and stops auto-saving).

Deleting the App removes this information from your device (your purchase is kept by the App Store and can be restored after reinstalling). However, iOS does not delete Keychain items when an app is deleted: the API keys you entered stay in this device's Keychain and may be read and used again by the App if you reinstall it. To delete them, delete the keys or API setups in the App before deleting the App. For the key used for Help Reply, see that item above. If you use iCloud Backup or back up your device to a computer, the information above may be included in that device backup; device backups are handled by Apple and your device, and we have no access to them.[[icloud]] Data already synced to iCloud is not deleted with the App; see "iCloud Sync" below for how to delete it.[[/icloud]]

**Backup and restore.** In Settings › Sync › Sync & Backup you can export your data to a backup file or restore from one. You choose where the file is saved in the system file picker, for example on your device or in iCloud Drive, and you keep and delete it yourself. By default the file includes your settings (including saved endpoint configurations, without keys), custom words, prompts and pinyin learning data. AI history is left out by default, and you can choose to include it. The file **leaves out your API keys by default**. If you choose to include them, they are encrypted with a password you set (PBKDF2 + AES-GCM) before being written to the file. We never store this password and cannot recover it for you. Clipboard history, purchase status and trial information are never included: you can get your purchase back on a new device with Restore Purchases, and restoring a backup does not reset or extend the trial. Export and restore happen on your device, and **our server cannot access your backups**.[[icloud]]

**iCloud Sync (off by default).** When you turn on iCloud Sync in Settings › Sync › Sync & Backup, the App syncs the following to **your own iCloud account** (Apple's CloudKit private database), so your other devices signed in to the same Apple Account can merge it:

- your pinyin input learning data (learned words);
- your custom words and keyboard phrases;
- your Polish and Ask styles, together with the Polish and Ask on/off switches, the web search preference, the styles pinned to the AI bar, and the Help Reply "Show Help Reply key after copying" switch; and, if you also turn on "Sync API Keys", your saved API setups (provider, address, model and so on).

The following is **never synced**: API keys and API setups (unless you separately turn on "Sync API Keys", below), AI history, clipboard history, English learning and autocorrect data, keyboard settings such as layout, Double Pinyin, fuzzy Pinyin, sounds, haptics and appearance, contact names, purchase and trial information, your consent records for this policy and for each API address, usage statistics and diagnostic records.

When you delete or edit a custom word or keyboard phrase on one device, a deletion record of the old entry (including its text) is kept in iCloud for 180 days so your other devices delete it too, and is then dropped.

Synced content is stored in CloudKit encrypted fields and is **end-to-end encrypted**, with keys kept in your iCloud Keychain. **Neither we nor Apple can read it.** To tell your devices apart, iCloud also stores each device's name (the name the system provides by default, which you can change in the sync settings), model (iPhone or iPad), App version and sync status, also in encrypted fields, as are the deletion records above and the key fingerprints below. The only unencrypted items are randomly generated record IDs that contain no personal information, and what iCloud needs for storage: record type, size, and creation and modification times. If encrypted fields are not available for your iCloud account, syncing stops; data is never uploaded unencrypted. Our server takes no part in syncing and has no access to synced data.

Syncing happens only in the App itself: when you open it, about 3 seconds after you change Polish or Ask styles, the AI endpoint, API setups or API keys in the App, when you tap Sync Now, when iCloud reports a change, and in background time the system allows (usually while your device is charging). The keyboard never connects to iCloud.

**Sync API Keys (off by default).** Once iCloud Sync is on, you can turn this on separately on each device. Your saved API setups then sync in the encrypted fields above, and your API keys sync to your other devices through Apple's iCloud Keychain, end-to-end encrypted; neither we nor Apple can read them. To tell whether your devices' API setups use the same key, each setup is stored with a fingerprint of its key: 16 hexadecimal characters computed one-way from the key with SHA-256, from which the key cannot be recovered. While it is on, deleting an API setup or key on one device also deletes the matching key on your other devices. When you turn it off, this device keeps its keys; you can choose to also delete them from iCloud Keychain, which removes them from your other devices too. This only works if iCloud Keychain (Passwords sync) is turned on in iOS Settings.

**Clearing and turning off.** While iCloud Sync is on, clearing the pinyin learning data in Settings › Privacy clears it on all your devices: this device right away, and each other device the next time it syncs, when its copy in iCloud is also replaced with the cleared data. An old device that no longer syncs keeps its old copy in iCloud; that copy is no longer merged into your other devices, but it stays until you delete the device under Devices in the sync settings. Deleting a single learned word from the keyboard affects only that device. In the sync settings you can delete the data of old devices you no longer use. When you turn off iCloud Sync, the App asks whether to also delete its data in iCloud. You can also view and delete the App's iCloud data at any time in iOS Settings › Apple Account › iCloud › Manage Account Storage. If you sign out of or switch Apple Accounts, syncing pauses and this device's data is never merged into the other account.

For Apple Accounts in mainland China, iCloud is operated by Guizhou-Cloud Big Data Industry Co., Ltd. (GCBD), and the data is stored in mainland China.[[/icloud]]

## 4. Permissions

**Allow Full Access.** The keyboard extension uses this permission only to connect to the model service endpoint, provide haptic feedback and sync settings with the App. Without it, Chinese and English typing work normally; only AI Polish is unavailable.

**Contacts (optional).** Only if you turn on "Use names from Contacts", the keyboard reads contact names through the system interface to offer them as candidates. It does not read phone numbers or other details, and nothing is uploaded.

**Clipboard.** Reading the clipboard from the keyboard requires Allow Full Access. By default it happens only when you open the clipboard or tap Help Reply; if you turn on "Auto-Save Copied Text" (off by default), the keyboard also reads newly copied text while it is on screen and saves it on your device (see section 3).

[[icloud]]**Background App Refresh.** With iCloud Sync on, the App uses the system's background refresh to sync in the background. You can turn this off in iOS Settings › General › Background App Refresh; the App then syncs essentially only when you open it, as it also does in Low Power Mode.

[[/icloud]]
## 5. Third-Party Services

The App contains no third-party analytics, advertising or crash-reporting SDKs. The model service used for AI Polish is chosen and configured by you. Its terms of service and privacy policy govern how it processes your data. If you use web search in Ask, the search is done by the answer provider you chose (Qwen, Kimi, Zhipu or Tencent Hunyuan) under that provider's terms of service and privacy policy. Purchases are processed by Apple's App Store under Apple's privacy policy. Feedback you send is forwarded to us through Tencent QQ Mail under Tencent's privacy policy. Popular dictionaries and the sentence model may be downloaded from GitHub (GitHub, Inc., United States) under GitHub's privacy statement (see "Typing" in section 2).[[icloud]] If you turn on iCloud Sync or save a backup file to iCloud Drive, that data is stored in your own iCloud account under Apple's privacy policy; for Apple Accounts in mainland China, iCloud is operated by GCBD under the iCloud (operated by GCBD) Terms and Conditions. Content synced by iCloud Sync is end-to-end encrypted, and neither Apple nor GCBD can read it.[[/icloud]][[no-icloud]] If you save a backup file to iCloud Drive, that data is stored in your own iCloud account under Apple's privacy policy; for Apple Accounts in mainland China, iCloud is operated by GCBD under the iCloud (operated by GCBD) Terms and Conditions.[[/no-icloud]]

## 6. Your Rights

- **Withdraw consent:** In Settings › Privacy, you can withdraw consent to this policy and return to basic typing. You can also revoke sending permissions for all AI endpoints on this device without affecting your consent to this policy or dictionary updates and downloads. When you choose to use AI again, the app will ask for permission before it first sends a request to each address you use. Withdrawal does not affect earlier processing based on your consent.
- **Delete data:** clear the locally stored AI history, clipboard history and input learning data at any time; on the App's Keyboard page, turn off Clipboard History (existing items are deleted too) or clear it;[[icloud]] turn off iCloud Sync and delete the App's data in iCloud;[[/icloud]] or delete the App to remove your information from your device (except Keychain items; see section 3).
- **Disable permissions:** turn off Allow Full Access in the system Settings at any time.

## 7. Children

The App is not directed at children under 13. Minors should use the App under the guidance of a parent or guardian.

## 8. Changes to This Policy

We may update this Privacy Policy from time to time. Updates will be published in the App with a revised effective date. We will notify you prominently in the App of any material change to how information is handled.

## 9. Contact Us

Email: {email}
ICP filing: 皖ICP备2026038401号-1A

We will respond within 15 business days.

## 10. Additional Information for Users in the EEA, the UK and Switzerland

If you are in the European Economic Area (EEA), the United Kingdom or Switzerland, the following also applies to you under the EU General Data Protection Regulation (GDPR), the UK GDPR and the Swiss Federal Act on Data Protection.

1. **Controller:** The personal data we process is the responsibility of the App's developer, {developer} (an individual developer based in China); see "Contact Us" for the email address. We have not appointed a representative in the EU, the UK or Switzerland; you can contact us directly by email.
2. **What we actually process, and the legal bases:** Most of the App's data stays on your device or in your own iCloud, and we have no access to it (see section 3). AI requests go directly from your device to the provider you chose; we never receive them, and that provider is responsible for its own processing. The only personal data we process ourselves is:
   - **Feedback you submit** (your message, contact details, screenshots, device information and diagnostic records): based on your consent (Art. 6(1)(a) GDPR; you choose to submit and tick the consent box) and our legitimate interest in replying to you and improving the App (Art. 6(1)(f)).
   - **Server access logs** when the App fetches the dictionary list, downloads or auto-updates dictionaries, or downloads the sentence model from our server (IP address, time, requested address, device identifier; kept for 6 months. "Auto-Update Dictionaries" is on by default: the App checks once after you agree to this Privacy Policy, then, while it is on, fetches the dictionary list about every 7 days and when you open the Popular dictionaries page; see "Typing" in section 2 for which source it connects to), and the **rate-limit counts** for the feedback service (kept only in memory and cleared within 24 hours): based on our legitimate interest in keeping the service secure, preventing abuse and keeping logs as required by law (Art. 6(1)(f)).
   - **When the App gets the dictionary list, dictionaries or the sentence model from GitHub**, your device sends the request directly to GitHub, GitHub is responsible for its own processing, and we do not receive your IP address. The App makes these connections based on our legitimate interest in providing dictionary downloads and updates reliably (Art. 6(1)(f)).
   - **Trial and purchase** are handled by Apple, which is the controller for that data; the App only reads your purchase status on your device.
3. **Where data is processed:** We (the developer) and our server (enclavekb.cn) are in mainland China, and feedback emails are received in our Google mailbox (Google LLC, United States). Feedback and our server's access logs come directly from your device to us and are processed in mainland China and the United States. When the App connects to GitHub, the data goes directly from your device to GitHub and is processed in the United States and other countries. The European Commission has not found that China provides an adequate level of data protection, so your data may not be protected there to the same standard as in Europe. Before you submit feedback, the App asks for your separate consent. If your App Store region is not mainland China, popular dictionaries come from GitHub first by default, but if GitHub does not respond, returns an error (including rate limiting), the download is interrupted, a file fails its integrity check or the dictionary version there is older, the App automatically switches to our server in mainland China and may try it first from then on. **So while "Auto-Update Dictionaries" is on, or when you tap "Check Now" or download an online dictionary, we cannot guarantee that the App will not connect to a server in mainland China.** If you do not want data sent to mainland China, you can: not send feedback; turn off "Auto-Update Dictionaries" and not tap "Check Now" or download online dictionaries; and choose the "Outside Mainland China" source for the sentence model. The App checks for dictionary updates once after you agree to this Privacy Policy, and this check may also connect to our server; if you want no connection to our server at all, choose "Basic Features Only" on the first-launch screen and do not send feedback: Pinyin typing works as usual, but AI features are not available. You can also object to this processing at any time by email (Art. 21 GDPR). Google LLC participates in the EU-U.S. Data Privacy Framework. GitHub states in its privacy statement that it complies with that framework, its UK Extension and the Swiss-U.S. Data Privacy Framework.
4. **Your rights:** You have the right to access, correct or delete your personal data, to restrict or object to its processing, to receive a portable copy, and to withdraw your consent at any time (this does not affect processing before you withdrew). Email us at the address under "Contact Us"; we will reply within one month. You can also complain to the data protection authority where you live; in the UK this is the Information Commissioner's Office (ICO), and in Switzerland the Federal Data Protection and Information Commissioner (FDPIC).
5. **Retention:** Feedback emails are kept for at most 12 months after your request is handled; access logs for 6 months; rate-limit counts are cleared within 24 hours.
6. **Automated decisions:** We do not make automated decisions or profiles that have legal or similarly significant effects on you.
7. **Children:** If you are under the age at which you can consent on your own in your country (between 13 and 16, depending on the country), please get a parent's or guardian's consent before sending feedback.
"""

    private static let ja = """
## はじめに

Enclave（以下「本アプリ」）は {developer}（以下「当方」）が提供します。本ポリシーは、本アプリおよび付属のキーボード拡張をご利用いただく際の情報の取り扱いと、お客様の権利について説明するものです。

## 1. 収集する情報

本アプリにはアカウント機能がありません。AI へのリクエストは端末から選択したサービスへ直接送信され、第三者の中継はありません。入力内容を当方が収集・送信することはありません。当方のサーバーは、お客様が送信したフィードバックの受け取り（下記「フィードバック」）と辞書ファイルの配布・更新にのみ使います。[[icloud]]iCloud 同期をオンにした場合、学習した語句などのデータはエンドツーエンドで暗号化され、お客様ご自身の iCloud アカウントに保存されます。当方も Apple も読み取ることはできません（第 3 節「iCloud 同期」を参照）。[[/icloud]]

## 2. 機能ごとの情報の取り扱い

### 文字入力

ピンイン入力、候補の生成、入力の学習はすべてお客様の端末上で行われ、内容がネットワークで送信されることはありません。[[icloud]]キーボード自体が iCloud に接続することはありません。[[/icloud]]

本アプリは次のファイルをファイルサーバーから取得します。リクエストに入力内容は含まれません。

1. **人気の辞書：** 「キーボード › 辞書 › 人気の辞書」でダウンロードするオンライン辞書（百科辞書、医学辞書など）のダウンロード元は 2 つあります。中国本土にある当方のサーバー enclavekb.cn と、GitHub（米国の GitHub, Inc. が運営）です。App Store の地域が中国本土の場合は enclavekb.cn、それ以外の地域では GitHub を先に使います。**先に使ったダウンロード元が応答しない、エラー（アクセス回数の制限を含む）を返す、ダウンロードが中断する、ファイルの検証に失敗する、または辞書の版が古い場合、本アプリはあらためて確認することなく自動でもう一方に切り替え、以後は前回成功したほうを先に使います。そのため、どの地域でも本アプリはいずれのダウンロード元にも接続する可能性があり、接続先のサーバーにはお客様の IP アドレスが伝わります。**「**辞書を自動更新**」は**初期設定でオン**です。オンの間は、人気の辞書のページを開いたとき、ダウンロードできる辞書や更新を表示するため、上記のダウンロード元から辞書の一覧を取得します。また約 7 日ごとに（アプリを開いたとき、またはシステムが許可するバックグラウンド更新のときに）上記のダウンロード元から辞書の一覧を取得し、ダウンロード済みの辞書やアプリに内蔵の辞書（ゲーム、ネット流行語、成語など）に新しい版があれば、自動でダウンロードして置き換えます。低データモードでは自動ダウンロードしません。「辞書を自動更新」は人気の辞書のページでオフにでき、オフにすると、そのページを開いても一覧を取得せず、上記のダウンロード元に接続するのは「今すぐ確認」をタップしたとき、辞書をダウンロードするとき、または「中国本土」から文章モデルをダウンロードするとき（次の項目を参照）だけになり、更新は手動になります。更新の確認と辞書のダウンロードでは、この場合もいずれのダウンロード元にも接続する可能性があり、「中国本土」から文章モデルをダウンロードする場合は enclavekb.cn にのみ接続します。
2. **文章モデル：** ピンイン設定の「文章モデル」は、「ダウンロード」「更新」「再開」「再試行」をタップしたときだけダウンロードし、ダウンロードが中断した場合は自動で再試行します。ダウンロード元は「中国本土以外」（GitHub）と「中国本土」（当方のサーバー enclavekb.cn）から選べ、初期設定は App Store の地域に従います。文章モデルは選んだダウンロード元からのみダウンロードし、自動でもう一方に切り替わることはありません。「中国本土」を選んだ場合は、ダウンロードを開始または再開する前に毎回、文章モデルのファイルの場所とチェックサムを確認するため、enclavekb.cn から辞書の一覧を 1 回取得します。これは「辞書を自動更新」のオン・オフに関係なく行われ、リクエストに入力内容は含まれません。「中国本土以外」を選んだ場合は取得しません。新しい版がある場合はお知らせするだけで、自動ではダウンロードしません。

当方のサーバーに接続した場合、サーバーは法令に基づきアクセスログ（IP アドレス、日時、リクエスト先、端末識別情報）を 6 か月保存した後に削除します。

GitHub に接続した場合、リクエストはお客様の端末から GitHub へ直接送信され、GitHub は IP アドレス、日時、リクエストしたファイル、およびシステムが自動で付加するアプリのバージョン、OS のバージョン、言語などの情報を受け取ります。これらの情報は、GitHub がそのプライバシーステートメント（https://docs.github.com/en/site-policy/privacy-policies/github-general-privacy-statement）に従って米国などで処理・保存し、お客様は同ステートメントに記載の方法で GitHub に対して権利を行使できます。当方はこれらのアクセス記録を見ることができず、確認できるのは最大でもファイルがダウンロードされた合計回数だけです。

ファイルから読み込んだ辞書（セル辞書 .scel、Rime 辞書 .dict.yaml）は端末内で読み込み・変換され、アップロードされることはありません。

### AI 機能

お客様が整える操作をしたときに限り（AI バーの「整える」キーや固定したスタイルのキー、意図入力欄で改行したあとの「整える」、回答カード上の結果に対する「整える」）、本アプリは次の情報を、「整える」用に設定したモデルサービスの API（メインの API）に直接送信します。

- 整える文章：現在の入力欄の文章（一部を選択している場合は選択部分のみ）。回答カード上の結果（返信アシストが書いた返信など）をもう一度整える場合は、その結果（入力欄に入れて手直しした場合は手直し後の文章）
- 意図入力欄に書いた指示（あれば）
- 選んだスタイルの説明文

意図入力欄に書いてから「質問」をタップした場合でも、キーボードがそれを文章の書き換えの指示と判断したときは、ここで説明したとおり「整える」用の API に送信します。

これらの情報は、お客様が選択したモデルサービスの提供者が、その提供者のプライバシーポリシーに従って処理します。当方のサーバーを経由することはなく、当方が内容にアクセスすることはできません。

初回の送信前、および API の URL を変更したときは、送信先を表示したうえで個別に同意をいただきます。同意なく内容を送信することはありません。

**AI 生成コンテンツの表示：** AI 機能が返す文章は、お客様が設定したモデルが生成したもので、本アプリは画面上で「AI 生成」「AI書換」「AI回答」などのラベルで表示します。不正確な場合があるため、ご自身で確認してからお使いください。お客様の文章に目印を入れることはありません。

**AI 返信アシスト：** 返信アシストは「整える」の一種で、コピーした相手のメッセージへの返信を、現在の整えるスタイルで 1 つ作ります。**返信アシストをタップしたときだけ**（スタイルのメニューの一番上の「返信アシスト」、コピー直後に「質問」キーの右に出てくる「返信アシスト」キー、入力欄が空のときに返信アシストのアイコンに変わる「整える」キー、クリップボード履歴の長押しメニューの「この内容に返信」）、本アプリはシステムのクリップボードを読み取り（読み取る際はシステムが「ペースト元」のバナーを表示します。クリップボード履歴から始めた場合は、端末内に保存済みの履歴を使います）、次の情報を「整える」用に設定したモデルサービスの API（上記のメインの API）に直接送信して、返信を 1 つ作ります：コピーした文章、現在の整えるスタイルの説明文、意図入力欄に書いた指示（あれば）、現在の入力欄の文章（あれば。一部を選択している場合は選択部分のみ。伝えたい内容として）。「整える」用 API の URL について同意いただいた内容が適用されます。返信アシストではウェブ検索を使いません。タップするまで、キーボードはシステムが提供する変更の目印と内容の種類（リンクや数字だけかどうかなど）だけで返信できる新しいコピーがあるかを判断し、返信アシストのために内容を読み取ることはありません（第 3 節の「コピーした内容を自動保存」をオンにしている場合、新しくコピーした文字は読み取られてクリップボード履歴に保存されますが、返信アシストをタップするまでモデルサービスに送信されることはありません）。新しいコピーがある場合、「コピー後に返信アシストキーを表示」がオンなら「質問」キーの右に「返信アシスト」キーが出てきます。オフなら「整える」キーのアイコンだけが返信アシストのアイコンに変わり、入力欄が空のときに「整える」をタップすると返信アシストになります。どちらの場合も、スタイルのメニューやクリップボード履歴からタップして返信アシストを使えます。「コピー後に返信アシストキーを表示」は初期設定でオンで、アプリの「API とプロンプト › API」の「整える」欄でオフにできるほか、スタイルのメニューの「返信アシスト」の行のピンでも切り替えられます。「整える」をオフにすると、返信アシストも使えなくなります。読み取った文章はクリップボード履歴に、作った返信は整える・質問と同じ AI の履歴に保存され、どれも端末内にのみ保存されます。他の人から届いたメッセージにはその人の個人情報が含まれることがあるため、返信アシストはお客様が扱う権限のある内容にのみお使いください。

### 質問への回答とウェブ検索（ウェブ検索は回答用 API が Qwen・Kimi・Zhipu・Tencent Hunyuan のときのみ）

**お客様がキーボードで自分から質問したときだけ**、入力した質問と、あれば入力欄の文章（選択している場合はその部分だけ）を、質問への回答用に設定したモデルサービスの API に直接送信します。API ページの「回答」で回答用の API を別に設定できます（サービス、URL、モデル、API キーはお客様が入力します）。設定しない場合は上記のメインの API を使います。回答用 API の URL にも、初回の送信前に個別に同意をいただきます。

「質問でウェブ検索」には「オン」「毎回確認」「オフ」の 3 段階があり、中国大陸では初期設定で「オフ」、その他の地域では「オン」です。「回答」ページでいつでも変更できます。中国大陸でプリセットしている回答用サービスは、すべて生成 AI サービスの届出を済ませた国内のサービスです。検索するのは回答のときだけで、書き換えではウェブ検索を使いません。検索が必要かどうかは、まず質問をもとにモデルが判断します。必要な場合、「オン」でそのサービスに同意済みなら検索し、「毎回確認」またはそのサービスを初めて使うときは回答欄で先に同意を求め、「オフ」では検索せず、オンにできる場所をお知らせするだけです。サービスごとの方法と送信内容は次のとおりです。

1. **Kimi（北京月之暗面科技有限公司）：** 最新の情報が必要とモデルが判断したとき、キーボードが**お客様が入力した Kimi の API キー**を使い、**入力した質問そのもの**（原文のみ。入力欄のほかの文章、連絡先、その他の個人情報は含みません）を Kimi のウェブ検索 API へ直接送り、検索結果を質問とともにモデルに送って回答を作ります。
2. **Qwen（Alibaba Cloud）・Zhipu GLM（北京智譜華章科技股份有限公司）・Tencent Hunyuan（深圳市腾讯计算机系统有限公司、Tencent Cloud TokenHub 経由）：** 検索はサービス側の機能で行います。キーボードは検索をオンにした回答リクエストを別に送り、その中身は**入力した質問そのものだけ**です（入力欄のほかの文章、連絡先、その他の個人情報は含みません）。サービス側が質問から検索語を作り、公開されているウェブページを検索して回答を作ります。

いずれも**お客様が入力した API キー**で各サービスに直接送信し、当方のサーバーは経由しません。同意を求める際は、送信先のサービスと課金方法をキーボードで示します。

検索は 1 回ごとに各サービスが**お客様のそのサービスのアカウント**に課金します（Kimi・Zhipu は現在 1 回約 0.01 元、Qwen は Alibaba Cloud Model Studio の料金、Tencent Hunyuan は Tencent Cloud TokenHub の料金。各サービスの公式料金をご確認ください）。当方が料金を受け取ることはありません。

「オフ」のとき、または回答欄で検索を断ったときは、質問はモデルにのみ送られます。回答には「AI回答」と表示され、不正確または古い可能性があるため、ご自身でご確認ください。

### 無料体験と購入

本アプリには 14 日間の無料体験があります（App Store の 0 円の項目「14 日間無料体験」で、「14 日間の無料体験を始める」をタップしたときに始まります）。体験を始める前や終了後も、AI 機能は 1 日に一定回数まで無料で使えます。App Store での買い切り購入で回数制限がなくなります。支払いは Apple が処理し、当方がお支払い情報を受け取ることはありません。無料体験の期間計算と購入の確認のため、本アプリは Apple の仕組みを通じて本アプリでの無料体験と購入の履歴を読み取ります。1 日の使用回数はお客様の端末にのみ記録されます。

### 利用統計

アプリ内で利用状況を表示するため、本アプリは AI の使用回数（所要時間と使ったスタイルを含む）、候補の表示・選択回数などの入力の回数、保存した単語ごとの選択回数（単語ごとに記録するため、その単語自体も記録されます）を日ごとに記録し、整えると質問それぞれの直近 20 回のリクエスト（「接続テスト」やプロンプトの「AI で改善」を含み、いっぱいになると最も古いものを削除）について、日時、所要時間、ウェブ検索の所要時間、成否、失敗の種類（タイムアウト、ネットワークエラー、残高不足など。種類のコードのみ）、スタイル名、モデル名も保存します。送った文章、得られた回答、サービスが返したエラーの内容は含みません。これらは**端末内にのみ保存し、日ごとの回数は 30 日間保持し、送信も同期もしません**。お客様が保存した単語を除き、入力した内容は含みません。「設定 › プライバシー」の「利用統計を消去」で削除できます。

### フィードバック

**「フィードバック」画面でお客様が入力して送信した場合に限り**、本アプリは暗号化された通信（HTTPS）で、中国本土にある当方のサーバー（enclavekb.cn）へ次の情報を送信します：フィードバックの内容と種類、返信用に任意で入力された連絡先、添付を選んだスクリーンショット（最大 3 枚）、アプリのバージョン・端末の機種・OS のバージョン・表示言語・App Store の地域、および添付を選んだ場合は端末内の診断記録（クラッシュやフリーズの記録で、入力した文字は含みません）。

サーバーは受け取った内容をすぐにメール（Tencent QQ メール経由）で当方へ転送し、**フィードバックの内容をサーバーに保存しません**。不正利用を防ぐため、IP アドレスごとに送信回数を制限しますが、この記録はメモリ上にのみ保持し、24 時間以内に消去します。フィードバックのメールは当方のメールボックスに保管され、お問い合わせへの対応と本アプリの改善にのみ使い、対応完了後最長 12 か月で削除します。削除のご依頼は {email} までいつでもどうぞ。フィードバックは当方が使用する Google のメールボックス（Google LLC、米国）で受信・処理され、中国本土の外へ移転されます。送信前に別途同意のチェックをお願いしており、チェックしないと送信できません。フィードバックを送らなくても、本アプリのすべての機能をご利用いただけます。

## 3. 端末に保存される情報

[[icloud]]次の情報はお客様の端末に保存され、下記の「iCloud 同期」をオンにした場合を除き、端末の外に出ることはありません。[[/icloud]][[no-icloud]]次の情報はお客様の端末にのみ保存されます。[[/no-icloud]]

- お客様が入力したモデルサービスの API キー（メインの API、回答用 API、保存した API の設定を含む。システムのキーチェーンに保存[[icloud]]。「API キーを同期」をオンにした場合は、同じ Apple アカウントでサインインしているほかの端末にも iCloud キーチェーンで同期[[/icloud]]）
- AI の履歴（整える・質問・返信アシスト。元の文章と結果）
- クリップボード履歴（キーボードでクリップボードを開いたときに読み取った文字と、「コピーした内容を自動保存」をオンにした後にキーボードが読み取った文字。初期設定で最大 20 件。10・20・50・100 件から選べます）
- ピンイン入力の学習データ
- 文体、キーボード、API、言語の設定
- 無料体験の開始日、購入状況、当日の AI 使用回数、利用統計（上記「利用統計」を参照）
- 返信アシスト中の状態（キーボードを閉じて再び開いた後も、返信アシストの後に入力した文字を引き続き判断できるよう、アプリとキーボードが共用する端末内の保存領域（App Group）に、その返信アシストの状態を一時的に保存します。内容は、開始時刻、対応する AI 履歴の番号、返信アシストの結果の版番号、システムが入力欄に付けるランダムな識別子、クリップボードの変更回数、返信アシストを離れたかどうかなどの状態の印、入力欄のカーソル前後の文字から一方向に計算した要約値です（要約値は、この端末のキーチェーンにのみ保存され iCloud キーチェーンで同期されないランダムな鍵で計算するため、その鍵がなければ要約値から文字を割り出すことはできません）。この状態に文字そのものは含まれません。入力した文字はキーボードの実行中にメモリ上でのみ保持し、キーボードを閉じると消去します。返信アシストをタップしたときに「伝えたい内容」として送った文字は、作成された返信と一緒に AI の履歴に保存されます。この状態は送信せず、iCloud で同期せず、本アプリのバックアップファイルにも含めません。返信アシストを離れたとき（貼り付けた、入力欄を切り替えた、送信後に入力欄が空になったなど）に要約値を削除し、その返信アシストが終わったとき、新しい返信アシストを始めたとき、AI の履歴を消去したとき、本ポリシーへの同意を撤回したとき、または「基本機能のみ使う」を選んだときに全体を削除し、鍵も一緒に削除します。iOS はアプリを削除してもキーチェーンの内容を削除しないため、アプリの削除後もこの鍵が端末のキーチェーンに残ることがあり、再インストール後に初めて開いたときに本アプリが削除します。鍵はランダムな数値にすぎず、個人情報は含まず、対応する状態の記録がなければ何とも一致しません）

AI の履歴は端末内にのみ保存され、送信されることはありません。「履歴」タブ右上の ⋯ メニューで、記録をオフにする、保存期間を選ぶ、履歴を消去することができます。AI の履歴と入力の学習データは「設定 › プライバシー」でも消去できます。

初期設定では、本アプリは**キーボードのクリップボードを使うとき（クリップボードパネルを開いたとき、またはその中の「タップで貼り付け」をタップしたとき）、または「返信アシスト」をタップしたときにのみ**システムのクリップボードを読み取ります。クリップボードパネルを開いたときに新しくコピーした文字があれば、読み取ってクリップボード履歴の先頭に保存します。自動では入力されず、その項目をタップしたときに入力されます。クリップボードの欄を閉じているときは読み取りません。読み取る際はシステムが「ペースト元」のバナーを表示します。

本アプリの「キーボード」ページで「**コピーした内容を自動保存**」をオンにすると（**初期設定はオフ**）、キーボードが画面に表示されている間、新しくコピーした文字を見つけるたびにキーボードが読み取ってクリップボード履歴に保存します。このとき、お客様が何もタップしていなくてもシステムはバナーを表示します。キーボードが閉じている間は本アプリは動作せず、クリップボードを読み取らないため、その間に複数回コピーした場合は最後の 1 つだけが保存されます。初めてオンにするときは、アプリがこの動作を説明し、お客様が確認してからオンになります。オフにすると、上記の初期設定の動作に戻ります。

どちらの場合も、バックグラウンドでクリップボードを読み取ったり監視したりすることはなく、クリップボードの内容を送信することもありません。新しい内容があるかどうかはシステムが提供する変更の目印と内容の種類だけで判断し、内容は読み取りません。システムが非表示として扱う内容（パスワード管理アプリでコピーしたパスワードなど）と数字だけの文字（確認コードや電話番号など）は、自動で読み取ったり履歴に保存したりせず、「タップで貼り付け」をタップしたときだけ読み取って入力し、保存はしません。クリップボード履歴は端末内にのみ保存され、初期設定で最大 20 件（本アプリの「キーボード」ページで 10・20・50・100 件から選べます。上限を超えると最も古いものから削除されます）、24 時間を過ぎると自動的に削除され、送信されることはありません。クリップボードパネルで 1 件ずつ削除できるほか、本アプリの「キーボード」ページですべて消去したり、「クリップボード履歴」をオフにしたり（既存の履歴も削除され、自動保存も停止します）できます。

本アプリを削除すると、これらの情報は端末から削除されます（購入履歴は App Store が保持しており、再インストール後に復元できます）。ただし、iOS はアプリを削除してもキーチェーンの内容を削除しません。入力した API キーは端末のキーチェーンに残り、再インストールすると本アプリが再び読み込んで使うことがあります。削除したい場合は、アプリを削除する前にアプリ内でキーまたは API の設定を削除してください。返信アシストに使う鍵については上記の該当項目をご覧ください。iOS の iCloud バックアップやパソコンへのバックアップを使っている場合、上記の端末内の情報は端末全体のバックアップに含まれることがあります。端末のバックアップは Apple とお客様の端末が処理し、当方がアクセスすることはできません。[[icloud]]iCloud に同期済みのデータはアプリを削除しても消えません。削除方法は下記「iCloud 同期」を参照してください。[[/icloud]]

**バックアップと復元：** 「設定 › 同期 › 同期とバックアップ」で、データをバックアップファイルに書き出したり、バックアップファイルから復元したりできます。保存先はシステムのファイル選択画面でお客様が選び（端末内や iCloud Drive など）、保管と削除はお客様ご自身で行います。初期設定では設定（保存した API の設定を含み、キーは含みません）、ユーザー辞書、プロンプト、ピンイン学習データが含まれます。AI 履歴は初期設定では含まれず、選択して含めることができます。**API キーは初期設定では含まれません**。含めることを選択した場合、キーはお客様が設定したパスワードで暗号化（PBKDF2 + AES-GCM）されてからファイルに書き込まれます。当方はこのパスワードを保存せず、復元することもできません。クリップボード履歴、購入状況、無料体験の情報は含まれません。購入は新しい端末で「購入を復元」から取り戻せます。バックアップを復元しても無料体験の期間がリセットされたり延長されたりすることはありません。書き出しと復元は端末上で行われ、**当方のサーバーからバックアップにアクセスすることはできません**。[[icloud]]

**iCloud 同期（初期設定はオフ）：** 「設定 › 同期 › 同期とバックアップ」で「iCloud 同期」をオンにすると、本アプリは次のデータを**お客様ご自身の iCloud アカウント**（Apple の CloudKit プライベートデータベース）に同期し、同じ Apple アカウントでサインインしているほかの端末で統合できるようにします。

- ピンイン入力の学習データ（学習した語句）
- ユーザー辞書とキーボードの定型文
- 整えるスタイルと質問のスタイル、整える・質問のオン／オフ、ウェブ検索の傾向、AI バーに固定したスタイル、返信アシストの「コピー後に返信アシストキーを表示」の設定。「API キーを同期」もオンにした場合は、保存した API の設定（サービス、アドレス、モデルなど）も含みます

次のデータは**同期されません**：API キーと API の設定（下記の「API キーを同期」を別途オンにした場合を除く）、AI の履歴、クリップボード履歴、英語の学習データと自動修正の記録、配列・双拼・あいまいピンイン・音・振動・外観などのキーボード設定、連絡先の名前、購入と無料体験の情報、本ポリシーと各 API アドレスへの同意の記録、使用統計と診断記録。

ある端末で削除または変更したユーザー辞書の語句やキーボードの定型文は、ほかの端末にも反映されるよう、元の項目が削除の記録（その文字を含む）として iCloud に 180 日間保存され、その後は保存されません。

同期される内容は CloudKit の暗号化フィールドに保存され、**エンドツーエンドで暗号化**されます。暗号鍵はお客様の iCloud キーチェーンに保管され、**当方も Apple も読み取ることはできません**。端末を区別するため、端末ごとの端末名（初期設定はシステムが提供する名前で、同期の設定で変更できます）、機種（iPhone または iPad）、アプリのバージョン、同期の状態も iCloud に保存されますが、これらや上記の削除の記録、下記のキーのフィンガープリントも暗号化フィールドに保存されます。暗号化されないのは、個人情報を含まないランダムなレコード ID と、保存に必要なレコードの種類・サイズ・作成日時・更新日時だけです。お客様の iCloud アカウントで暗号化フィールドが使えない場合、同期は停止し、暗号化せずにアップロードすることはありません。当方のサーバーは同期に関与せず、同期されたデータにアクセスできません。

同期は本アプリ本体でのみ行われます：アプリを開いたとき、アプリで整える・質問のスタイル、AI の接続先、API の設定、API キーを変更してから約 3 秒後、「今すぐ同期」をタップしたとき、iCloud から変更の通知を受けたとき、そしてシステムが割り当てるバックグラウンド時間（通常は充電中）です。キーボードが iCloud に接続することはありません。

**API キーを同期（初期設定はオフ）：** iCloud 同期をオンにした後、端末ごとに別途オンにできます。オンにすると、保存した API の設定も上記の暗号化フィールドで同期され、API キーは Apple の iCloud キーチェーンでほかの端末に同期されます。いずれもエンドツーエンドで暗号化され、当方も Apple も読み取ることはできません。端末間で API の設定が同じキーを使っているかを判断するため、各設定にはキーのフィンガープリント（キーから SHA-256 で一方向に計算した 16 桁の 16 進数。キーを復元することはできません）も保存されます。オンの間、ある端末で API の設定やキーを削除すると、ほかの端末の対応するキーも削除されます。オフにすると、この端末にはキーが残ります。あわせて iCloud キーチェーンから削除することも選べ、その場合はほかの端末のキーも削除されます。iOS の設定で iCloud キーチェーン（「パスワード」の同期）がオンになっている必要があります。

**消去とオフ：** iCloud 同期がオンのとき、「設定 › プライバシー」でピンイン入力の学習データを消去すると、すべての端末の学習データが消去されます。この端末ではすぐに、ほかの端末では次回の同期時に消去され、その端末の iCloud 上のコピーも消去後の内容に置き換わります。長い間同期していない古い端末の iCloud 上のコピーは、ほかの端末に統合されることはありませんが、同期の設定の「デバイス」でその端末を削除するまで残ります。キーボードで学習した語句を個別に削除した場合は、その端末にのみ反映されます。同期の設定画面で、使わなくなった古い端末のデータを削除できます。iCloud 同期をオフにするときは、iCloud 上の本アプリのデータもあわせて削除するかを確認します。iOS の「設定 › Apple アカウント › iCloud › アカウントのストレージを管理」でも、本アプリの iCloud データをいつでも確認・削除できます。Apple アカウントからサインアウトしたり別のアカウントに切り替えたりすると同期は一時停止し、この端末のデータが別のアカウントに統合されることはありません。

中国本土の Apple アカウントの場合、iCloud は雲上貴州大数據產業發展有限公司（GCBD）が運営し、データは中国本土に保存されます。[[/icloud]]

## 4. 権限について

**フルアクセスを許可：** キーボード拡張はこの権限を、モデルサービスへの接続、触覚フィードバック、本アプリとの設定の同期にのみ使用します。オフでも中国語・英語の入力は通常どおり使え、AI 機能のみ使えなくなります。

**連絡先（任意）：** 「連絡先の名前を使う」をオンにした場合に限り、キーボードはシステムの仕組みを通じて連絡先の名前を候補として読み込みます。電話番号などの情報は読み取らず、送信もしません。

**クリップボード：** キーボードがクリップボードを読み取るには「フルアクセスを許可」が必要です。初期設定では、読み取るのはクリップボードを開いたときか「返信アシスト」をタップしたときだけです。「コピーした内容を自動保存」（初期設定はオフ）をオンにすると、キーボードの表示中に新しくコピーした文字も読み取り、端末内に保存します（第 3 節を参照）。

[[icloud]]**Appのバックグラウンド更新：** iCloud 同期がオンのとき、本アプリはシステムのバックグラウンド更新を使って同期します。iOS の「設定 › 一般 › Appのバックグラウンド更新」でオフにでき、その場合や低電力モードのときは、基本的に本アプリを開いたときにのみ同期します。

[[/icloud]]
## 5. 第三者のサービス

本アプリには、第三者の分析・広告・クラッシュレポートのツールは組み込まれていません。AI 機能で使うモデルサービスはお客様が選択・設定するもので、そのサービスの利用規約とプライバシーポリシーが適用されます。質問のウェブ検索を使う場合、検索はお客様が選んだ回答用サービス（Qwen・Kimi・Zhipu・Tencent Hunyuan）が行い、そのサービスの利用規約とプライバシーポリシーが適用されます。購入は Apple の App Store が処理し、Apple のプライバシーポリシーが適用されます。送信されたフィードバックは Tencent QQ メールの送信サービスを通じて当方へ転送され、Tencent のプライバシーポリシーが適用されます。人気の辞書と文章モデルは GitHub（GitHub, Inc.、米国）からダウンロードすることがあり、GitHub のプライバシーステートメントが適用されます（第 2 節「文字入力」を参照）。[[icloud]]iCloud 同期をオンにした場合、またはバックアップファイルを iCloud Drive に保存した場合、そのデータはお客様ご自身の iCloud アカウントに保存され、Apple のプライバシーポリシーが適用されます。中国本土の Apple アカウントの場合、iCloud は GCBD が運営し、iCloud（GCBD 運営）利用規約が適用されます。iCloud 同期の内容はエンドツーエンドで暗号化されており、Apple も GCBD も読み取ることはできません。[[/icloud]][[no-icloud]]バックアップファイルを iCloud Drive に保存した場合、そのデータはお客様ご自身の iCloud アカウントに保存され、Apple のプライバシーポリシーが適用されます。中国本土の Apple アカウントの場合、iCloud は GCBD が運営し、iCloud（GCBD 運営）利用規約が適用されます。[[/no-icloud]]

## 6. お客様の権利

- **同意の撤回：** 「設定 › プライバシー」で本ポリシーへの同意を撤回すると、基本入力のみ利用できます。本ポリシーへの同意や辞書の更新・ダウンロードに影響を与えずに、この端末のすべての AI 送信先の許可だけを取り消すこともできます。その後、AI を使う際は、実際に利用するアドレスごとに初回の送信前に同意を求めます。撤回前に同意に基づいて行われた処理には影響しません。
- **情報の削除：** 端末に保存された AI の履歴、クリップボード履歴、入力の学習データはいつでも消去できます。本アプリの「キーボード」ページで「クリップボード履歴」をオフにする（既存の履歴も削除されます）か、クリップボード履歴を消去できます。[[icloud]]iCloud 同期をオフにして iCloud 上の本アプリのデータを削除することも、本アプリを削除して端末上の情報を削除することもできます（キーチェーンの内容を除く。第 3 節を参照）。[[/icloud]][[no-icloud]]本アプリを削除して端末上の情報を削除することもできます（キーチェーンの内容を除く。第 3 節を参照）。[[/no-icloud]]
- **権限の無効化：** システムの設定で「フルアクセスを許可」をいつでもオフにできます。

## 7. 未成年の方

本アプリは 13 歳未満の方を対象としていません。未成年の方は保護者の指導のもとでご利用ください。

## 8. 本ポリシーの変更

本ポリシーは必要に応じて改定することがあります。改定後のポリシーは本アプリ内で公開し、施行日を更新します。情報の取り扱いに重要な変更がある場合は、本アプリ内でわかりやすくお知らせします。

## 9. お問い合わせ

メール：{email}
ICP 届出番号：皖ICP备2026038401号-1A

お問い合わせには 15 営業日以内に回答します。

## 10. 欧州経済領域・英国・スイスのお客様への追加説明

欧州経済領域（EEA）、英国またはスイスにお住まいの場合、上記に加えて、EU 一般データ保護規則（GDPR）、英国 GDPR およびスイス連邦データ保護法に基づき、次の説明が適用されます。

1. **管理者：** 当方が取り扱う個人情報の責任者は、本アプリの開発者 {developer}（中国在住の個人開発者）です。連絡先は「お問い合わせ」をご覧ください。EU・英国・スイスに代理人は置いていません。メールで直接ご連絡ください。
2. **当方が実際に取り扱う情報と法的根拠：** 本アプリのデータの大部分はお客様の端末またはお客様自身の iCloud にのみ保存され、当方はアクセスできません（第 3 節）。AI のリクエストはお客様が選んだサービスへ端末から直接送られ、当方は受け取りません。そのサービスが自らの取り扱いに責任を負います。当方が自ら取り扱うのは次のものだけです。
   - **お客様が送信したフィードバック**（内容、連絡先、スクリーンショット、端末情報、診断記録）：お客様の同意（GDPR 第 6 条 1 項 (a)。送信と同意のチェックはお客様が選びます）と、返信および本アプリ改善のための当方の正当な利益（第 6 条 1 項 (f)）。
   - **当方のサーバーから辞書の一覧を取得する際、辞書をダウンロード・自動更新する際、文章モデルをダウンロードする際のサーバーのアクセスログ**（IP アドレス、日時、リクエスト先、端末識別子。6 か月保存。「辞書を自動更新」は初期設定でオンです。本ポリシーに同意した後に 1 回確認し、その後、オンの間は約 7 日ごと、および人気の辞書のページを開いたときに辞書の一覧を取得します。接続先は第 2 節「文字入力」を参照）と、フィードバック受付の**送信回数制限のカウント**（メモリ上のみ、24 時間以内に消去）：サービスの安全確保、不正利用の防止、法令に基づくログ保存のための当方の正当な利益（第 6 条 1 項 (f)）。
   - **GitHub から辞書の一覧、辞書または文章モデルを取得する場合**、リクエストはお客様の端末から GitHub へ直接送信され、その取り扱いには GitHub が自ら責任を負い、当方がお客様の IP アドレスを受け取ることはありません。本アプリがこの接続を行う根拠は、辞書のダウンロードと更新を安定して提供するための当方の正当な利益（第 6 条 1 項 (f)）です。
   - **無料体験と購入**は Apple が取り扱い、Apple がその情報の管理者です。本アプリは端末上で購入状況を読み取るだけです。
3. **取り扱いの場所：** 当方（開発者）と当方のサーバー（enclavekb.cn）は中国本土にあり、フィードバックのメールは Google のメール（Google LLC、米国）で受け取ります。フィードバックと当方のサーバーのアクセスログは、お客様の端末から当方へ直接送られ、中国本土と米国で取り扱われます。GitHub に接続した場合、情報はお客様の端末から GitHub へ直接送られ、米国などで取り扱われます。欧州委員会は中国について十分な保護水準を認定しておらず、そこでは欧州と同等の保護が受けられない可能性があります。フィードバックを送信する前に、本アプリは個別に同意を確認します。App Store の地域が中国本土以外の場合、人気の辞書は初期設定で GitHub を先に使いますが、GitHub が応答しない、エラー（アクセス回数の制限を含む）を返す、ダウンロードが中断する、ファイルの検証に失敗する、または辞書の版が古い場合は、中国本土にある当方のサーバーに自動で切り替わり、以後もそちらを先に使うことがあります。**そのため、「辞書を自動更新」がオンの間や、「今すぐ確認」をタップしたとき、オンライン辞書をダウンロードするときは、中国本土のサーバーに接続しないことを保証できません。** 中国本土に情報を送りたくない場合は、フィードバックを送らない、「辞書を自動更新」をオフにしたうえで「今すぐ確認」をタップせずオンライン辞書もダウンロードしない、文章モデルは「中国本土以外」からダウンロードする、という方法があります。本ポリシーに同意した後、本アプリは辞書の更新を 1 回確認し、この確認でも当方のサーバーに接続することがあります。当方のサーバーに一切接続したくない場合は、初回の説明画面で「基本機能のみ使う」を選び、フィードバックを送らないでください。ピンイン入力はこれまでどおり使えますが、AI 機能は使えません。メールでいつでも上記の取り扱いに異議を申し立てることもできます（GDPR 第 21 条）。Google LLC は EU・米国データプライバシーフレームワークに参加しています。GitHub はプライバシーステートメントで、同フレームワークとその英国向け拡張、およびスイス・米国データプライバシーフレームワークを遵守すると表明しています。
4. **お客様の権利：** 個人情報へのアクセス、訂正、削除、取り扱いの制限や異議、持ち運び可能な形式での提供を求めることができ、同意はいつでも撤回できます（撤回前の取り扱いの適法性には影響しません）。「お問い合わせ」のアドレスへメールしてください。1 か月以内に回答します。お住まいの地域のデータ保護監督機関に苦情を申し立てることもできます。英国では情報コミッショナー事務局（ICO）、スイスでは連邦データ保護・情報コミッショナー（FDPIC）です。
5. **保存期間：** フィードバックのメールは対応完了後最長 12 か月、アクセスログは 6 か月、送信回数制限のカウントは 24 時間以内に消去します。
6. **自動化された意思決定：** お客様に法的またはそれに類する重大な影響を与える自動化された意思決定やプロファイリングは行いません。
7. **子ども：** お住まいの国で自分で同意できる年齢（国により 13〜16 歳）に達していない場合は、保護者の同意を得てからフィードバックを送ってください。
"""
}

/// 上架前填写：App Store 上显示的开发者名称、对外联系邮箱。
enum LegalInfo {
    static let developer = "Gengyun Qin"
    /// 中文政策（大陆备案版）里写中文姓名。
    static let developerZh = "秦耕耘"
    static let email = "cvbk.qin@gmail.com"
    /// ICP 备案号（App 备案，2026-10-30 通过）。关于页显示，点开工信部备案网站。
    static let icpNumber = "皖ICP备2026038401号-1A"
}
