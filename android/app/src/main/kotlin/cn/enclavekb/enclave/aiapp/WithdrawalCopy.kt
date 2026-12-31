package cn.enclavekb.enclave.aiapp

import cn.enclavekb.enclave.ai.L

/** 隐私与发送确认共用中、英、日三语。按当前语言取值。 */
internal object WithdrawalCopy {
    val policyEntry get() = L(
        "撤回对隐私政策的同意",
        "Withdraw Privacy Policy Consent",
        "プライバシーポリシーへの同意を撤回",
    )
    val policyFoot get() = L(
        "撤回后，AI 和云端语音识别关闭，基础输入仍可用。词库停止自动更新，在线词库下载取消，整句模型下载暂停。",
        "AI and cloud speech recognition will turn off. Basic typing will still work. Automatic dictionary updates will stop, online dictionary downloads will be canceled, and the sentence model download will pause.",
        "撤回すると AI とクラウド音声認識がオフになります。基本入力は引き続き使えます。辞書の自動更新は停止し、オンライン辞書のダウンロードは中止、文章モデルのダウンロードは一時停止します。",
    )
    val policyTitle get() = L(
        "撤回对隐私政策的同意？",
        "Withdraw consent to the Privacy Policy?",
        "プライバシーポリシーへの同意を撤回しますか？",
    )
    val policyScope get() = L(
        "本机的飞地输入法 App 和键盘",
        "The Enclave app and keyboard on this device",
        "この端末の Enclave アプリとキーボード",
    )
    val policyEffect get() = L(
        "基础输入保留，AI 和云端语音识别关闭",
        "Basic typing stays available. AI and cloud speech recognition will turn off.",
        "基本入力は引き続き使えます。AI とクラウド音声認識はオフになります。",
    )
    val policyText get() = L(
        "保留设置、常用词、接口配置和已有历史。词库将停止自动更新，在线词库下载将取消，整句模型下载将暂停。",
        "Your settings, saved words, API configurations and history will be kept. Automatic dictionary updates will stop, online dictionary downloads will be canceled, and the sentence model download will pause.",
        "設定、登録単語、API 設定、履歴は残ります。辞書の自動更新は停止し、オンライン辞書のダウンロードは中止、文章モデルのダウンロードは一時停止します。",
    )
    val withdraw get() = L(
        "撤回同意",
        "Withdraw Consent",
        "同意を撤回",
    )
    val cancelPolicy get() = L(
        "取消撤回",
        "Cancel withdrawal",
        "撤回を取り消す",
    )
    val policyDone get() = L(
        "已撤回对隐私政策的同意。AI 和云端语音识别已关闭，基础输入仍可用。",
        "Privacy Policy consent withdrawn. AI and cloud speech recognition are off. You can still type.",
        "プライバシーポリシーへの同意を撤回しました。AI とクラウド音声認識はオフです。基本入力は引き続き使えます。",
    )
    val readAgree get() = L(
        "阅读并同意",
        "Read and Agree",
        "読んで同意する",
    )
    val readFoot get() = L(
        "如需再次使用 AI，可重新阅读并同意隐私政策。不会自动重发之前的请求。",
        "To use AI again, read and agree to the Privacy Policy. Previous requests won’t be resent.",
        "AI を再び使うには、プライバシーポリシーを読んで同意してください。以前のリクエストは再送しません。",
    )
    val allEntry get() = L(
        "撤回全部 AI 接口授权",
        "Revoke All AI Endpoint Permissions",
        "すべての AI 送信先の許可を取り消す",
    )
    val allFoot get() = L(
        "只撤回 AI 地址授权，隐私政策同意和词库更新不受影响。",
        "Only AI address permissions are revoked. Privacy Policy consent and dictionary updates stay unchanged.",
        "AI の送信先の許可だけを取り消します。プライバシーポリシーへの同意と辞書の更新に影響はありません。",
    )
    val allTitle get() = L(
        "撤回全部 AI 接口授权？",
        "Revoke all AI endpoint permissions?",
        "すべての AI 送信先の許可を取り消しますか？",
    )
    fun allCount(n: Int) = L(
        "本机全部 AI 接口 · $n 个地址",
        "All AI endpoints on this device ($n)",
        "この端末のすべての AI 送信先（$n 件）",
    )
    val allScope get() = L(
        "本机全部 AI 接口",
        "All AI endpoints on this device",
        "この端末のすべての AI 送信先",
    )
    val allEffect get() = L(
        "适用于 App 和键盘，含当前未使用的地址",
        "Includes the app, keyboard and addresses not currently in use",
        "アプリとキーボードが対象です。現在使っていないアドレスも含みます",
    )
    val allText get() = L(
        "隐私政策同意仍有效，词库更新和下载照常。接口配置、密钥和历史记录都会保留。下次只询问要用的地址。",
        "Privacy Policy consent, dictionary updates and downloads won’t change. Your API settings, keys and history will be kept. We’ll ask only about the addresses you use next.",
        "プライバシーポリシーへの同意は有効なままです。辞書の更新とダウンロードに影響はありません。API 設定、キー、履歴は残ります。次回は実際に使う送信先だけを確認します。",
    )
    val warning get() = L(
        "已交给系统的请求仍可能送达。取消后会尝试恢复发送，不会重发原请求。",
        "Requests already handed to the system may still arrive. If you cancel, we’ll try to restore access without resending the request.",
        "システムに渡したリクエストは届く場合があります。キャンセルすると送信の再開を試みます。元のリクエストは再送しません。",
    )
    val cancelAll get() = L(
        "取消撤回",
        "Cancel",
        "キャンセル",
    )
    val allDone get() = L(
        "已撤回全部 AI 接口授权",
        "All AI endpoint permissions revoked",
        "すべての AI 送信先の許可を取り消しました",
    )
    val afterAll get() = L(
        "下次使用 AI 时，会先请你确认发送地址。之前的请求不会重发。",
        "We’ll ask before sending to each address you use. Previous requests won’t be resent.",
        "次に AI を使うときは、送信先ごとに確認します。以前のリクエストは再送しません。",
    )
    val empty get() = L(
        "没有已同意的地址",
        "No allowed addresses",
        "許可したアドレスはありません",
    )

    val pausing get() = L(
        "正在暂停本机 AI 发送…",
        "Pausing AI requests on this device…",
        "この端末の AI 送信を一時停止しています…",
    )
    val paused get() = L(
        "本机 AI 发送已暂停",
        "AI requests on this device are paused",
        "この端末の AI 送信は一時停止中です",
    )
    val removing get() = L(
        "正在撤回…",
        "Withdrawing…",
        "撤回しています…",
    )
    val restoring get() = L(
        "正在恢复发送…",
        "Restoring access…",
        "送信の再開を確認しています…",
    )
    val checking get() = L(
        "正在核对状态…",
        "Checking status…",
        "状態を確認しています…",
    )
    val unknown get() = L(
        "待核对",
        "Check needed",
        "要確認",
    )
    val unfinished get() = L(
        "撤回未完成",
        "Withdrawal incomplete",
        "撤回未完了",
    )
    val choose get() = L(
        "等待选择",
        "Awaiting choice",
        "選択待ち",
    )
    val basic get() = L(
        "未同意 · 仅基础功能",
        "Not agreed · Basic only",
        "未同意・基本機能のみ",
    )
    val pauseFailed get() = L(
        "未能保存暂停设置",
        "Couldn’t save the pause",
        "一時停止を保存できませんでした",
    )
    val retryPause get() = L(
        "重试暂停",
        "Retry pause",
        "一時停止を再試行",
    )
    val pauseUnknown get() = L(
        "无法确认是否已暂停",
        "Can’t confirm whether sending paused",
        "一時停止を確認できません",
    )
    val withdrawUnknown get() = L(
        "无法确认是否已撤回",
        "Can’t confirm withdrawal",
        "撤回を確認できません",
    )
    val restoreUnknown get() = L(
        "无法确认是否已恢复发送",
        "Can’t confirm whether sending resumed",
        "送信の再開を確認できません",
    )
    val changed get() = L(
        "授权状态已变化，请重新核对。",
        "Permissions changed. Check the status again.",
        "許可の状態が変わりました。もう一度確認してください。",
    )
    val risk get() = L(
        "仍可能发出 AI 请求。请先不要使用 AI。基础输入仍可用。",
        "AI requests may still be sent. Avoid using AI for now. You can still type.",
        "AI リクエストが送信される可能性があります。今は AI の使用をお控えください。基本入力は使えます。",
    )
    val stopped get() = L(
        "发送已停止，撤回结果待核对。",
        "Sending has stopped. Check whether withdrawal is complete.",
        "送信は停止しています。撤回が完了したか確認してください。",
    )
    val recheck get() = L(
        "重新核对状态",
        "Check status again",
        "状態を再確認",
    )
    val retryPolicyText get() = L(
        "撤回同意尚未完成。重试只处理撤回，不会再次发送文字。",
        "Withdrawal is incomplete. Retrying only updates consent and won’t resend text.",
        "同意の撤回が完了していません。再試行では撤回のみを行い、文章は再送しません。",
    )
    val retryAllText get() = L(
        "接口授权尚未全部撤回。重试只处理撤回，不会再次发送文字。",
        "Some AI permissions have not yet been revoked. Retrying only revokes permissions and won’t resend text.",
        "AI 送信先の許可をすべて取り消せていません。再試行では許可の取り消しのみを行い、文章は再送しません。",
    )
    val retryWithdraw get() = L(
        "重试撤回",
        "Retry withdrawal",
        "撤回を再試行",
    )
    val retryRestoreText get() = L(
        "未能恢复发送。可以重试恢复，不会重发原请求。",
        "Couldn’t restore access. You can try again without resending the request.",
        "送信を再開できませんでした。再開を再試行できます。元のリクエストは再送しません。",
    )
    val retryRestore get() = L(
        "重试恢复",
        "Retry restoring access",
        "送信の再開を再試行",
    )
    val choosePolicy get() = L(
        "请重新选择撤回同意或取消撤回。做出选择前，发送会保持暂停。",
        "Choose again whether to withdraw consent or cancel. Sending stays paused until you decide.",
        "同意を撤回するか、撤回を取り消すか、もう一度選んでください。選択するまで送信は一時停止したままです。",
    )
    val chooseAll get() = L(
        "请重新选择是否撤回全部 AI 接口授权。做出选择前，发送会保持暂停。",
        "Choose again whether to revoke all AI endpoint permissions. Sending stays paused until you decide.",
        "すべての AI 送信先の許可を取り消すか、もう一度選んでください。選択するまで送信は一時停止したままです。",
    )
    val resume get() = L(
        "继续选择",
        "Review options",
        "選択に戻る",
    )
    val cancelled get() = L(
        "已取消撤回",
        "Withdrawal canceled",
        "撤回をキャンセルしました",
    )
    val restored get() = L(
        "只恢复暂停前仍有效的授权。已经撤回的地址不会随之恢复。之前的请求不会重发。",
        "Only permissions valid before the pause are restored. Revoked addresses stay revoked. Previous requests won’t be resent.",
        "一時停止前に有効だった許可だけを復元します。取り消した送信先の許可は復元せず、以前のリクエストも再送しません。",
    )
    val unavailable get() = L(
        "无法确认 AI 授权。请到「设置 › 隐私」核对。",
        "Can’t verify AI permission. Check Settings › Privacy.",
        "AI の許可を確認できません。「設定 › プライバシー」で確認してください。",
    )

    val address get() = L(
        "文字会发送到",
        "Text will be sent to",
        "文章の送信先",
    )
    val applies get() = L(
        "同意后，后续 AI 请求也可使用此地址。",
        "Allowing this address also permits future AI requests to it.",
        "許可すると、今後の AI リクエストもこのアドレスに送信できます。",
    )
    val elsewhere get() = L(
        "其他地址仍需单独授权。",
        "Other addresses require separate permission.",
        "他のアドレスには個別の許可が必要です。",
    )
    val classifyTitle get() = L(
        "识意前确认一下",
        "Before Smart Ask",
        "意図を読む前に確認",
    )
    val classifySelection get() = L(
        "会把你的要求和选中的文字发往这个地址，判断是改写还是问答。若需转交未授权的地址，会另行询问。",
        "Your instructions and selected text will go to this address to decide whether to rewrite or answer. We’ll ask before forwarding to an address you haven’t allowed.",
        "指示と選択した文章をこのアドレスに送り、書き換えか質問かを判断します。未許可の送信先に転送する前に、別途確認します。",
    )
    val classifyBody get() = L(
        "会把你的要求和本次相关的输入框文字或当前回复发往这个地址，判断是改写还是问答。若需转交未授权的地址，会另行询问。",
        "Your instructions and relevant text or reply go here to decide whether to rewrite or answer. We’ll ask before forwarding to another unapproved address.",
        "指示と関連する入力文や返信を送り、書き換えか質問かを判断します。未許可の送信先に転送する前に別途確認します。",
    )
    val proceed get() = L(
        "同意并继续",
        "Allow and Continue",
        "許可して続ける",
    )
    val transferTitle get() = L(
        "允许发送到问答接口？",
        "Send to the Q&A API?",
        "質問用 API に送信しますか？",
    )
    val transferSelection get() = L(
        "主接口已完成识意。继续会把问题和选中的文字发往这个问答地址。取消后不会向它发送，也不会改发其他地址。",
        "The main API has determined this is a question. Continue to send the question and selected text to this Q&A address. Canceling stops the handoff without rerouting.",
        "メイン API が質問と判断しました。続けると、質問と選択した文章をこの送信先に送ります。キャンセルすると転送を中止し、別の送信先にも送りません。",
    )
    val transferBody get() = L(
        "主接口已完成识意。继续会将问题和本次相关内容发往这个问答地址。取消后不会向它发送，也不会改发其他地址。",
        "The main API identified a question. Continue to send it and its context to this Q&A address. Canceling stops the handoff without rerouting.",
        "メイン API が質問と判断しました。質問と関連する内容をこの送信先に送ります。キャンセルすると転送を中止し、別の送信先にも送りません。",
    )
    val ask get() = L(
        "同意并提问",
        "Agree and Ask",
        "同意して質問",
    )
    val polish get() = L(
        "同意并润色",
        "Agree and Polish",
        "同意して整える",
    )
    val cancel get() = L(
        "取消",
        "Cancel",
        "キャンセル",
    )
    val refused get() = L(
        "已取消转交，未向问答接口发送。",
        "Handoff canceled. Nothing was sent to the Q&A API.",
        "転送を中止しました。質問用 API には送信していません。",
    )
    val testTitle get() = L(
        "允许向此地址发送测试请求？",
        "Send a test request to this address?",
        "このアドレスにテストリクエストを送信しますか？",
    )
    val connectionWithKey get() = L(
        "测试连接会使用已配置的密钥发送测试内容。",
        "The connection test uses your configured API key to send test content.",
        "接続テストでは、設定した API キーを使ってテスト用の内容を送信します。",
    )
    val connection get() = L(
        "测试连接会发送测试内容。",
        "The connection test sends test content.",
        "接続テストではテスト用の内容を送信します。",
    )
    val search get() = L(
        "将向此地址发送测试问题并尝试联网搜索。",
        "A test question will be sent to this address to try web search.",
        "このアドレスにテスト用の質問を送信し、ウェブ検索を試します。",
    )
    val test get() = L(
        "同意并测试",
        "Allow and Test",
        "許可してテスト",
    )
    val sampleTitle get() = L(
        "允许把文字发送到这个接口？",
        "Allow sending text to this API?",
        "この API に文章を送信しますか？",
    )
    val sample get() = L(
        "将向此地址发送示例句子进行润色。",
        "The sample sentence will go to this address for polishing.",
        "例文をこのアドレスに送信して整えます。",
    )
    val modelsTitle get() = L(
        "允许向此地址请求模型列表？",
        "Request the model list from this address?",
        "このアドレスからモデル一覧を取得しますか？",
    )
    val modelsWithKey get() = L(
        "将使用已配置的密钥向此地址请求模型列表。",
        "Your configured API key will be used to request the model list from this address.",
        "設定した API キーを使って、このアドレスにモデル一覧をリクエストします。",
    )
    val models get() = L(
        "将向此地址请求模型列表。",
        "The model list will be requested from this address.",
        "このアドレスにモデル一覧をリクエストします。",
    )
    val fetch get() = L(
        "同意并获取",
        "Allow and Fetch",
        "許可して取得",
    )

    val checkTitle get() = L(
        "无法确认 AI 授权",
        "Can’t verify AI permission",
        "AI の許可を確認できません",
    )
    fun checkNote(app: String) = L(
        "请到${app}的「设置 › 隐私」核对。当前 AI 操作不可用，基础输入仍可用。",
        "Check Settings › Privacy in ${app}. This AI action is unavailable. You can still type.",
        "${app} の「設定 › プライバシー」で確認してください。今はこの AI 操作を使えません。基本入力は使えます。",
    )
    val pauseTitle get() = L(
        "本机 AI 发送已暂停",
        "AI requests are paused",
        "この端末の AI 送信は一時停止中です",
    )
    fun pauseNote(app: String) = L(
        "请到${app}的「设置 › 隐私」处理。基础输入仍可用。",
        "Go to Settings › Privacy in ${app}. You can still type.",
        "${app} の「設定 › プライバシー」でご確認ください。基本入力は使えます。",
    )
    val closedTitle get() = L(
        "本机 AI 已关闭",
        "AI is off on this device",
        "この端末の AI はオフです",
    )
    fun closedNote(app: String) = L(
        "如需 AI，请在${app}的「设置 › 隐私」点「阅读并同意」。基础输入仍可用。",
        "To use AI, open ${app} › Settings › Privacy › Read and Agree. You can still type.",
        "再開するには ${app} の「設定 › プライバシー」で「読んで同意する」をタップしてください。基本入力は使えます。",
    )
    val removedTitle get() = L(
        "已撤回全部 AI 接口授权",
        "AI permissions revoked",
        "AI の送信許可を取り消しました",
    )
    val removedNote get() = L(
        "原请求不会重发。下次使用 AI 时，会先请你确认发送地址。",
        "No request will be resent. We’ll ask before you use an address again.",
        "再送はしません。次回は送信先を確認します。",
    )

}
