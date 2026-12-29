import Foundation

enum SendingCopy {
    static var persistent: String {
        L("同意后，后续 AI 请求也可使用此地址。",
          "Allowing this address also permits future AI requests to it.",
          "許可すると、今後の AI リクエストもこのアドレスに送信できます。")
    }
    static var primaryTitle: String {
        L("识意前确认一下",
          "Before Smart Ask",
          "意図を読む前に確認")
    }
    static var primarySelection: String {
        L("会把你的要求和选中的文字发往这个地址，判断是改写还是问答。若需转交未授权的地址，会另行询问。",
          "Your instructions and selected text will go to this address to decide whether to rewrite or answer. We’ll ask before forwarding to an address you haven’t allowed.",
          "指示と選択した文章をこのアドレスに送り、書き換えか質問かを判断します。未許可の送信先に転送する前に、別途確認します。")
    }
    static var answerTitle: String {
        L("允许发送到问答接口？",
          "Send to the Q&A API?",
          "質問用 API に送信しますか？")
    }
    static var answerSelection: String {
        L("主接口已完成识意。继续会把问题和选中的文字发往这个问答地址。取消后不会向它发送，也不会改发其他地址。",
          "The main API has determined this is a question. Continue to send the question and selected text to this Q&A address. Canceling stops the handoff without rerouting.",
          "メイン API が質問と判断しました。続けると、質問と選択した文章をこの送信先に送ります。キャンセルすると転送を中止し、別の送信先にも送りません。")
    }
    static var continueAction: String {
        L("同意并继续",
          "Allow and Continue",
          "許可して続ける")
    }
    static var handoffCancelled: String {
        L("已取消转交，未向问答接口发送。",
          "Handoff canceled. Nothing was sent to the Q&A API.",
          "転送を中止しました。質問用 API には送信していません。")
    }
}
