import Foundation

enum WithdrawalCopy {
    static var withdraw: String {
        L("撤回同意",
          "Withdraw Consent",
          "同意を撤回")
    }
    static var intro: String {
        L("点按后先暂停本机 AI 发送，再由你确认撤回。",
          "Tap to pause AI requests on this device before confirming withdrawal.",
          "タップすると、この端末の AI 送信を一時停止してから、同意を撤回するか確認します。")
    }
    static var withdrawHost: String {
        L("撤回",
          "Withdraw",
          "撤回")
    }
    static var hostIntro: String {
        L("点「撤回」会先暂停向该地址发送，再由你确认。共用该地址的接口都会受到影响。",
          "Tap Withdraw to pause sending to that address before you confirm. This affects all services using it.",
          "「撤回」をタップすると、そのアドレスへの送信を一時停止してから確認します。同じアドレスを使うすべてのサービスが対象です。")
    }
    static var pausing: String {
        L("正在暂停本机 AI 发送…",
          "Pausing AI requests on this device…",
          "この端末の AI 送信を一時停止しています…")
    }
    static var pausingHost: String {
        L("正在暂停向此地址发送…",
          "Pausing requests to this address…",
          "このアドレスへの送信を一時停止しています…")
    }
    static var paused: String {
        L("本机 AI 发送已暂停",
          "AI requests on this device are paused",
          "この端末の AI 送信は一時停止中です")
    }
    static var pausedHost: String {
        L("已暂停向此地址发送",
          "Sending to this address is paused",
          "このアドレスへの送信は一時停止中です")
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
    static var confirmHost: String {
        L("撤回此地址的发送授权？",
          "Withdraw permission for this address?",
          "このアドレスへの送信許可を撤回しますか？")
    }
    static var polish: String {
        L("用于润色和帮回 · 共用此地址的接口均受影响",
          "Used for Polish and Help Reply. This affects all services that use this address.",
          "「整える」と「返信アシスト」で使用。このアドレスを使うすべてのサービスが対象です。")
    }
    static var hostEffects: String {
        L("下次向此地址发送前会先询问。其他独立地址和基础输入不受影响。",
          "We’ll ask before sending here again. Basic typing and independent services at other addresses won’t be affected.",
          "次にこのアドレスへ送信する前に確認します。他の独立した送信先や基本入力には影響しません。")
    }
    static var preserved: String {
        L("你对隐私政策的同意仍然有效，词库更新和下载不受影响。",
          "Your Privacy Policy consent, dictionary updates and downloads won’t change.",
          "プライバシーポリシーへの同意は有効なままです。辞書の更新とダウンロードに影響はありません。")
    }
    static var notice: String {
        L("已交给系统的请求仍可能送达。取消后会尝试恢复发送，不会重发原请求。",
          "Requests already passed to iOS may still arrive. If you cancel, we’ll try to restore access without resending the request.",
          "システムに渡したリクエストは届く場合があります。撤回を取り消すと送信の再開を試みます。元のリクエストは再送しません。")
    }
    static var finalHost: String {
        L("撤回此地址的授权",
          "Withdraw permission",
          "送信許可を撤回")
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
    static var hostRisk: String {
        L("键盘仍可能向此地址发送请求。请先不要使用此地址。",
          "The keyboard may still send requests here. Avoid using this address for now.",
          "キーボードがこのアドレスへ送信する可能性があります。今はこのアドレスの使用をお控えください。")
    }
    static var recheckHost: String {
        L("请先核对状态，再使用此地址。",
          "Check the status before using this address.",
          "このアドレスを使う前に状態を確認してください。")
    }
    static var unfinished: String {
        L("撤回同意尚未完成。重试只处理撤回，不会再次发送文字。",
          "Withdrawal is incomplete. Retrying only updates consent and won’t resend text.",
          "同意の撤回が完了していません。再試行では撤回のみを行い、文章は再送しません。")
    }
    static var unfinishedHost: String {
        L("撤回授权尚未完成。其他地址不受影响。重试不会再次发送文字。",
          "Withdrawal is incomplete. Other addresses are unaffected. Retrying won’t resend text.",
          "送信許可の撤回が完了していません。他のアドレスには影響しません。再試行しても文章は再送しません。")
    }
    static var resumeChoice: String {
        L("请重新选择撤回同意或取消撤回。做出选择前，发送会保持暂停。",
          "Choose again whether to withdraw consent or cancel. Sending stays paused until you decide.",
          "同意を撤回するか、撤回を取り消すか、もう一度選んでください。選択するまで送信は一時停止したままです。")
    }
    static var resumeHostChoice: String {
        L("请重新选择撤回此地址的授权或取消撤回。向此地址发送仍暂停。",
          "Choose again whether to withdraw permission or cancel. Sending to this address remains paused.",
          "このアドレスへの送信許可を撤回するか、もう一度選んでください。送信は一時停止したままです。")
    }
    static var pausedRecovery: String {
        L("发送仍处于暂停状态。暂未恢复向此地址发送。可以重试恢复，不会重发原请求。",
          "Sending to this address is still paused. You can retry restoring access without resending the request.",
          "このアドレスへの送信は一時停止したままです。送信の再開を再試行できます。元のリクエストは再送しません。")
    }
    static var restored: String {
        L("已取消撤回。已恢复此地址的发送授权。请重新发起需要的操作，原请求不会重发。",
          "Withdrawal canceled. Permission for this address has been restored. Start a new action when ready. The original request won’t be resent.",
          "撤回を取り消しました。このアドレスへの送信許可が復元されました。必要な操作をもう一度行ってください。元のリクエストは再送しません。")
    }
    static var pausedGlobalRecovery: String {
        L("本机 AI 发送仍暂停。",
          "AI requests on this device are still paused.",
          "この端末の AI 送信は一時停止したままです。")
    }
    static var restoredGlobal: String {
        L("已恢复本机 AI 发送权限。",
          "Permission to send AI requests on this device has been restored.",
          "この端末の AI 送信許可が復元されました。")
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
    static var withdrawnHost: String {
        L("已撤回此地址的发送授权。下次向此地址发送前会先询问。其他地址和基础输入不受影响。",
          "Permission for this address withdrawn. We’ll ask before sending here again. Other addresses and basic typing are unaffected.",
          "このアドレスへの送信許可を撤回しました。次回の送信前に確認します。他のアドレスや基本入力には影響しません。")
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
    static var other: String {
        L("其他已同意的地址",
          "Other allowed addresses",
          "許可済みの他のアドレス")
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
}
