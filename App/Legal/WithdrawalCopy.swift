import Foundation

enum WithdrawalCopy {
    static var withdraw: String {
        L("撤回同意",
          "Withdraw Consent",
          "同意を撤回")
    }
    static var pausing: String {
        L("正在暂停本机 AI 发送…",
          "Pausing AI requests on this device…",
          "この端末の AI 送信を一時停止しています…")
    }
    static var paused: String {
        L("本机 AI 发送已暂停",
          "AI requests on this device are paused",
          "この端末の AI 送信は一時停止中です")
    }
    static var confirm: String {
        L("撤回对隐私政策的同意？",
          "Withdraw consent to the Privacy Policy?",
          "プライバシーポリシーへの同意を撤回しますか？")
    }
    static var device: String {
        L("这台 iPhone · 飞地输入法 App 和键盘",
          "This iPhone · Enclave app and keyboard",
          "この iPhone · Enclave アプリとキーボード")
    }
    static var effects: String {
        L("撤回后，AI 关闭，基础输入仍可用。设置、常用词和接口配置都会保留。",
          "AI will turn off. You can still type. Your settings, saved words and API settings will stay on this device.",
          "撤回すると AI がオフになります。基本入力は引き続き使えます。設定、単語、API 設定は残ります。")
    }
    static var downloadEffects: String {
        L("词库将停止自动更新，在线词库下载将取消，整句模型下载将暂停。",
          "Automatic dictionary updates will stop. Dictionary downloads will be canceled and the sentence model download will pause.",
          "辞書の自動更新は停止し、辞書のダウンロードは中止します。文章モデルのダウンロードは一時停止します。")
    }
    static var notice: String {
        L("已交给系统的请求仍可能送达。取消后会尝试恢复发送，不会重发原请求。",
          "Requests already passed to iOS may still arrive. If you cancel, we’ll try to restore access without resending the request.",
          "システムに渡したリクエストは届く場合があります。撤回を取り消すと送信の再開を試みます。元のリクエストは再送しません。")
    }
    static var cancel: String {
        L("取消撤回",
          "Cancel withdrawal",
          "撤回を取り消す")
    }
    static var withdrawing: String {
        L("正在撤回…",
          "Withdrawing…",
          "撤回しています…")
    }
    static var restoring: String {
        L("正在恢复发送…",
          "Restoring access…",
          "送信の再開を確認しています…")
    }
    static var checking: String {
        L("正在核对状态…",
          "Checking status…",
          "状態を確認しています…")
    }
    static var unsaved: String {
        L("未能保存暂停设置",
          "Couldn’t save the pause",
          "一時停止を保存できませんでした")
    }
    static var unknownPause: String {
        L("无法确认是否已暂停",
          "Can’t confirm whether sending paused",
          "一時停止を確認できません")
    }
    static var unknownWithdrawal: String {
        L("无法确认是否已撤回",
          "Can’t confirm withdrawal",
          "撤回を確認できません")
    }
    static var unknownRecovery: String {
        L("无法确认是否已恢复发送",
          "Can’t confirm whether sending resumed",
          "送信の再開を確認できません")
    }
    static var risk: String {
        L("键盘仍可能发出 AI 请求。请先不要使用 AI。基础输入仍可用。",
          "The keyboard may still send AI requests. Avoid using AI for now. You can still type.",
          "キーボードから AI リクエストが送信される可能性があります。今は AI の使用をお控えください。入力はできます。")
    }
    static var unfinished: String {
        L("撤回同意尚未完成。重试只处理撤回，不会再次发送文字。",
          "Withdrawal is incomplete. Retrying only updates consent and won’t resend text.",
          "同意の撤回が完了していません。再試行では撤回のみを行い、文章は再送しません。")
    }
    static var resumeChoice: String {
        L("请重新选择撤回同意或取消撤回。做出选择前，发送会保持暂停。",
          "Choose again whether to withdraw consent or cancel. Sending stays paused until you decide.",
          "同意を撤回するか、撤回を取り消すか、もう一度選んでください。選択するまで送信は一時停止したままです。")
    }
    static var changed: String {
        L("授权状态已变化，请重新核对。",
          "Permissions changed. Check the status again.",
          "許可の状態が変わりました。もう一度確認してください。")
    }
    static var stopped: String {
        L("发送已停止，撤回结果待核对。",
          "Sending has stopped. Check whether withdrawal is complete.",
          "送信は停止しています。撤回が完了したか確認してください。")
    }
    static var recheck: String {
        L("重新核对状态",
          "Check status again",
          "状態を再確認")
    }
    static var review: String {
        L("继续选择",
          "Review options",
          "選択に戻る")
    }
    static var retryPause: String {
        L("重试暂停",
          "Retry pause",
          "一時停止を再試行")
    }
    static var retryWithdraw: String {
        L("重试撤回",
          "Retry withdrawal",
          "撤回を再試行")
    }
    static var retryRestore: String {
        L("重试恢复",
          "Retry restoring access",
          "送信の再開を再試行")
    }
    static var withdrawn: String {
        L("已撤回对隐私政策的同意。本机 AI 已关闭，基础输入仍可用。",
          "Privacy Policy consent withdrawn. AI is off on this device. You can still type.",
          "プライバシーポリシーへの同意を撤回しました。この端末の AI はオフです。基本入力は使えます。")
    }
    static var readAgain: String {
        L("如需再次使用 AI，可重新阅读并同意隐私政策。不会自动重发之前的请求。",
          "To use AI again, read and agree to the Privacy Policy. Previous requests won’t be resent.",
          "AI を再び使うには、プライバシーポリシーを読んで同意してください。以前のリクエストは再送しません。")
    }
    static var needsCheck: String {
        L("待核对",
          "Check needed",
          "要確認")
    }
    static var unfinishedTitle: String {
        L("撤回未完成",
          "Withdrawal incomplete",
          "撤回未完了")
    }
    static var awaiting: String {
        L("等待选择",
          "Awaiting choice",
          "選択待ち")
    }
    static var basic: String {
        L("未同意 · 仅基础功能",
          "Not agreed · Basic only",
          "未同意・基本機能のみ")
    }
    static var unavailable: String {
        L("无法确认 AI 授权。请到「设置 › 隐私」核对。", "Can’t verify AI permission. Check Settings › Privacy.",
          "AI の許可を確認できません。「設定 › プライバシー」で確認してください。")
    }
    static var restoredAll: String {
        L("已取消撤回。已恢复本机 AI 发送权限。请重新发起需要的操作，原请求不会重发。",
          "Withdrawal canceled. Permission to send AI requests on this device has been restored. Start a new action when ready. The original request won’t be resent.",
          "同意の撤回を取り消しました。この端末の AI 送信許可が復元されました。必要な操作をもう一度行ってください。元のリクエストは再送しません。")
    }
    static var restoreFailed: String {
        L("本机 AI 发送仍暂停。可以重试恢复，不会重发原请求。",
          "AI requests on this device are still paused. You can retry restoring access without resending the request.",
          "この端末の AI 送信は一時停止したままです。送信の再開を再試行できます。元のリクエストは再送しません。")
    }
    static var policyEntry: String {
        L("撤回对隐私政策的同意",
          "Withdraw Privacy Policy Consent",
          "プライバシーポリシーへの同意を撤回")
    }
    static var intro: String {
        L("撤回后，AI 关闭，词库停止自动更新。在线词库下载将取消，整句模型下载将暂停。",
          "AI and automatic dictionary updates will turn off. Dictionary downloads will be canceled and the sentence model download will pause.",
          "AI と辞書の自動更新が停止します。辞書のダウンロードは中止し、文章モデルのダウンロードは一時停止します。")
    }
    static var withdrawInterfaces: String {
        L("撤回全部 AI 接口授权",
          "Revoke All AI Endpoint Permissions",
          "すべての AI 送信先の許可を取り消す")
    }
    static var interfacesIntro: String {
        L("点按后先暂停 AI 发送，再由你确认。隐私政策同意仍有效，词库更新和下载照常。",
          "Tap to pause AI requests before confirming. Your Privacy Policy consent, dictionary updates and downloads won’t change.",
          "タップすると AI 送信を一時停止し、確認を求めます。プライバシーポリシーへの同意は有効なままで、辞書の更新とダウンロードに影響はありません。")
    }
    static var askAll: String {
        L("撤回全部 AI 接口授权？",
          "Revoke all AI endpoint permissions?",
          "すべての AI 送信先の許可を取り消しますか？")
    }
    static func count(_ n: Int) -> String {
        L("本机全部已授权地址（\(n) 个）",
          "All authorized addresses on this device (\(n))",
          "この端末で許可したすべてのアドレス（\(n) 件）")
    }
    static var allAddresses: String {
        L("适用于 App 和键盘，含当前未使用的地址",
          "Includes the app, keyboard and addresses not currently in use",
          "アプリとキーボードが対象です。現在使っていないアドレスも含みます")
    }
    static var unaffected: String {
        L("隐私政策同意仍有效，词库更新和下载照常。接口配置、密钥和历史记录都会保留。",
          "Your Privacy Policy consent, dictionary updates and downloads won’t change. Your API settings, keys and history will be kept.",
          "プライバシーポリシーへの同意は有効なままです。辞書の更新とダウンロードに影響はありません。API 設定、キー、履歴は残ります。")
    }
    static var nextUsage: String {
        L("下次使用 AI 时，只询问本次要用的地址。同意一个地址，不会恢复其他地址的授权。",
          "We’ll ask only about addresses you use. Allowing one won’t restore permission for others.",
          "次に AI を使うときは、実際の送信先だけを確認します。1 件を許可しても、他のアドレスの許可は復元されません。")
    }
    static var invalid: String {
        L("无法确认当前授权。键盘仍可能发出 AI 请求，请先不要使用 AI。",
          "Can’t verify permissions. The keyboard may still send AI requests. Avoid using AI for now.",
          "現在の許可を確認できません。キーボードから AI リクエストが送信される可能性があります。今は AI の使用をお控えください。")
    }
    static var incomplete: String {
        L("本机 AI 发送已暂停。接口授权尚未全部撤回。重试不会再次发送文字。",
          "AI requests are paused. Not all permissions have been revoked. Retrying won’t resend text.",
          "AI 送信は一時停止中です。許可の取り消しが完了していません。再試行しても文章は再送しません。")
    }
    static var continueAll: String {
        L("本机 AI 发送已暂停。请重新选择是否撤回全部 AI 接口授权。",
          "AI requests are paused. Choose again whether to revoke all AI endpoint permissions.",
          "AI 送信は一時停止中です。すべての AI 送信先の許可を取り消すか、もう一度選んでください。")
    }
    static var cancelled: String {
        L("已取消撤回。原有授权已恢复，之前的请求不会重发。",
          "Revocation canceled. Previous permissions have been restored. Earlier requests won’t be resent.",
          "キャンセルしました。元の送信許可が復元されました。以前のリクエストは再送しません。")
    }
    static var allDone: String {
        L("已撤回全部 AI 接口授权",
          "All AI endpoint permissions revoked",
          "すべての AI 送信先の許可を取り消しました")
    }
    static var laterUsage: String {
        L("下次使用 AI 时，会先请你确认发送地址。之前的请求不会重发。",
          "We’ll ask before sending to each address you use. Previous requests won’t be resent.",
          "次に AI を使うときは、送信先ごとに確認します。以前のリクエストは再送しません。")
    }
    static var testTitle: String {
        L("允许向此地址发送测试请求？",
          "Send a test request to this address?",
          "このアドレスにテストリクエストを送信しますか？")
    }
    static var testDetail: String {
        L("测试连接会使用已配置的密钥发送测试内容。",
          "The connection test uses your configured API key to send test content.",
          "接続テストでは、設定した API キーを使ってテスト用の内容を送信します。")
    }
    static var otherAddress: String {
        L("其他地址仍需单独授权。",
          "Other addresses require separate permission.",
          "他のアドレスには個別の許可が必要です。")
    }
    static var sample: String {
        L("将向此地址发送示例句子进行润色。",
          "The sample sentence will go to this address for polishing.",
          "例文をこのアドレスに送信して整えます。")
    }
    static var style: String {
        L("将向此地址发送风格名称和提示词内容。",
          "The style name and prompt will be sent to this address.",
          "スタイル名とプロンプトの内容をこのアドレスに送ります。")
    }
    static var web: String {
        L("将向此地址发送测试问题并尝试联网搜索。",
          "A test question will be sent to this address to try web search.",
          "このアドレスにテスト用の質問を送信し、ウェブ検索を試します。")
    }
    static var list: String {
        L("将使用已配置的密钥向此地址请求模型列表。",
          "Your configured API key will be used to request the model list from this address.",
          "設定した API キーを使って、このアドレスにモデル一覧をリクエストします。")
    }
    static var testAction: String {
        L("同意并测试",
          "Allow and Test",
          "許可してテスト")
    }
    static var improveAction: String {
        L("同意并优化",
          "Allow and Improve",
          "許可して改善")
    }
    static var fetchAction: String {
        L("同意并获取",
          "Allow and Fetch",
          "許可して取得")
    }
}
