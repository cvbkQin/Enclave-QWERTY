package cn.enclavekb.enclave.ui

import cn.enclavekb.enclave.ai.L

internal object TourCopy {
    val title get() = L(
        "功能演示",
        "Feature tour",
        "機能デモ",
    )
    val offline get() = L(
        "离线演示",
        "Offline demo",
        "オフラインデモ",
    )
    val intro get() = L(
        "用示例练习，不会发送请求。",
        "Practice with examples. No requests are sent.",
        "サンプルで練習できます。リクエストは送信されません。",
    )
    val sample get() = L(
        "示例文字",
        "Sample text",
        "サンプル文",
    )
    val copied get() = L(
        "已模拟复制",
        "Simulated copy",
        "コピーのデモ",
    )
    val simulated get() = L(
        "模拟联网",
        "Simulated web search",
        "ウェブ検索のデモ",
    )
    val previous get() = L(
        "上一步",
        "Back",
        "前へ",
    )
    val next get() = L(
        "下一步",
        "Next",
        "次へ",
    )
    val restart get() = L(
        "重播本步",
        "Replay step",
        "この手順を再生",
    )
    val skip get() = L(
        "跳过",
        "Skip",
        "スキップ",
    )
    val replay get() = L(
        "从头重播",
        "Replay from start",
        "最初から再生",
    )
    val finish get() = L(
        "完成",
        "Done",
        "完了",
    )
    fun progress(i: Int) = L(
        "第 ${i} 步，共 14 步",
        "Step ${i} of 14",
        "全 14 ステップのうち ${i} 番目",
    )
    val revise get() = L(
        "按要求改",
        "Rewrite as directed",
        "指示どおりに編集",
    )
    val style get() = L(
        "风格",
        "Styles",
        "スタイル",
    )
    val step1 get() = L(
        "01　点「润色」整理这句话。",
        "Tap Polish to tidy up this sentence.",
        "「整える」で文を整えます。",
    )
    val step2 get() = L(
        "02　点撤销看原文，再点重做。",
        "Tap Undo to see the original, then Redo.",
        "「元に戻す」で原文を確認し、やり直します。",
    )
    val step3 get() = L(
        "03　长按示例消息，点「复制」。",
        "Hold the sample message and tap Copy.",
        "サンプルのメッセージを長押しして「コピー」をタップします。",
    )
    val step4 get() = L(
        "04　点「帮回」拟一条回复。",
        "Tap Reply to draft a response.",
        "「返信」で返信を作ります。",
    )
    val step5 get() = L(
        "05　加一句要求，再点「帮回」。",
        "Add a request and tap Reply again.",
        "条件を加えて、もう一度「返信」をタップします。",
    )
    val step6 get() = L(
        "06　展开卡片，写下改写要求。",
        "Expand the card and add an instruction.",
        "カードを開き、書き換えの指示を入れます。",
    )
    val step7 get() = L(
        "07　点「润色」。点「替换」改原文，按住上滑可插入。",
        "Tap Polish. Tap Replace to change the text, or hold it and swipe up to insert.",
        "「整える」をタップします。「置き換え」で原文を変え、長押しして上にスワイプすると挿入できます。",
    )
    val step8 get() = L(
        "08　改成「再简短一点」，重新润色。",
        "Change the request to “Make it shorter” and polish again.",
        "「もっと短く」に変えて、もう一度整えます。",
    )
    val step9 get() = L(
        "09　点「问答」查看示例答案。",
        "Tap Ask to see the sample answer.",
        "「質問」で回答例を見ます。",
    )
    val step10 get() = L(
        "10　点联网查询，查看模拟结果。",
        "Tap web search to see a simulated result.",
        "ウェブ検索をタップしてデモの結果を確認します。",
    )
    val step11 get() = L(
        "11　长按答案，选中需要的词后点「插入」。",
        "Hold the answer, select a word and tap Insert.",
        "回答を長押しし、必要な単語を選んで「挿入」をタップします。",
    )
    val step12 get() = L(
        "12　打开润色风格，选择「简短」。",
        "Open Polish styles and choose Concise.",
        "整えるスタイルから「簡潔に」を選びます。",
    )
    val step13 get() = L(
        "13　新建一个示例风格，看看提示词建议。",
        "Create a sample style and preview prompt suggestions.",
        "デモ用のスタイルを作り、プロンプトの候補を見ます。",
    )
    val step14 get() = L(
        "14　点图钉，在演示键盘上试用。",
        "Tap the pin, then try the style on the demo keyboard.",
        "ピンで固定し、デモのキーボードで試します。",
    )
    val original get() = L(
        "周五下午两点开会 大家记得来",
        "meeting friday at two please come",
        "金曜午後2時に会議 参加お願いします",
    )
    val polished get() = L(
        "周五下午两点开会，请大家准时参加。",
        "Please join the meeting at 2 pm on Friday.",
        "金曜の午後2時から会議です。時間どおりにご参加ください。",
    )
    val question get() = L(
        "周五下午两点可以开会吗？",
        "Can we meet at 2 pm on Friday?",
        "金曜の午後2時に会議を開けますか？",
    )
    val reply get() = L(
        "可以，周五见。",
        "Yes, see you Friday.",
        "はい、金曜にお会いしましょう。",
    )
    val request get() = L(
        "请加上会议室。",
        "Include the meeting room.",
        "会議室も入れてください。",
    )
    val detailed get() = L(
        "可以，周五下午两点在一号会议室见。",
        "Yes, see you in Room 1 at 2 pm on Friday.",
        "はい、金曜の午後2時に第1会議室でお会いしましょう。",
    )
    val reminder get() = L(
        "改成提醒。",
        "Make it a reminder.",
        "リマインダーにしてください。",
    )
    val revised get() = L(
        "提醒大家，周五下午两点开会。",
        "A quick reminder that we meet at 2 pm on Friday.",
        "金曜の午後2時から会議です。お忘れなく。",
    )
    val short get() = L(
        "周五两点开会。",
        "Meeting Friday at 2 pm.",
        "金曜午後2時に会議。",
    )
    val ask get() = L(
        "一刻钟有多少分钟？",
        "How many minutes are in a quarter of an hour?",
        "1 時間の 4 分の 1 は何分ですか？",
    )
    val answer get() = L(
        "15 分钟",
        "15 minutes",
        "15 分",
    )
    val styleName get() = L(
        "会议提醒",
        "Meeting reminder",
        "会議のお知らせ",
    )
    val prompt get() = L(
        "保留时间和地点，写成一句提醒。",
        "Keep the time and place in a one-sentence reminder.",
        "日時と場所を残し、一文のリマインダーにします。",
    )
}
