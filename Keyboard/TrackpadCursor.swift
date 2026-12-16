import CoreGraphics
import Foundation

/// 长按空格移光标（触控板）：把手指的横向移动换成光标一个字一个字的移动（第 61 条）。
/// 第三方键盘只能用 adjustTextPosition 一个字一个字地挪，做不出系统那种跟着手指走的浮动光标，
/// 跟不跟手全看「手指走多远挪一个字」稳不稳。原来的做法有三处会卡：
/// - 速度只用相邻两次触摸算，触摸来得稍不均匀就忽大忽小，每个字要划的距离跟着在 4 到 10pt 之间跳；
/// - 上次挪完以后划过的距离按「这一下」的速度折算：一加速或换方向往回一甩，之前慢慢划的那段也按快的算，
///   一下跳两个字（录屏里起步加速和回头时都有一下跳两个字）；慢一下又把快划攒下的作废，停住不动；
/// - 要划满一整格才挪，往回划要先把这一格里剩下的走完再走一整格（最多 20pt），换方向时像卡住了。
/// 现在：速度取最近几十毫秒的平滑值；已经划过的距离按当时的速度折成「格」攒着，之后速度变了不回头重算；
/// 划过下一格的八成就挪（原来要满一格），往回也是过了八成就退（刚挪完往回划六成就退回来，原来要一到两格），
/// 中间留一段防抖，手指停住时微微抖不会来回跳。
/// iPhone 和 iPad 是同一套（KeyTouchView）。
struct TrackpadCursor {
    /// 慢慢划每挪一个字要划的距离（pt，和原来一样，好对准）；划得快时最短的距离（长距离不用来回搓）。
    static let slowStep: CGFloat = 10
    static let fastStep: CGFloat = 4
    /// 手指每快 120pt/s，每个字少划 1pt（和原来一样，720pt/s 以上都是 4pt）。
    static let speedPerPoint: CGFloat = 120
    /// 速度平滑的时间常数：大约看最近 50 毫秒。
    static let smoothing: TimeInterval = 0.05
    /// 过了两个字中间那条线还要再划多少格才挪：防抖。0.2 时手指停住抖一两 pt 就会来回跳，0.3 和原来一样稳。
    static let hysteresis: CGFloat = 0.3

    private var lastX: CGFloat
    /// 上次算速度时的位置和时间（两次触摸时间一样时不算速度，距离留到下次一起算）。
    private var speedX: CGFloat
    private var lastTime: TimeInterval
    /// 平滑后的速度（pt/s，带方向；换方向时自然变小，回头那几下按慢的算，好对准）。
    private(set) var velocity: CGFloat = 0
    /// 手指从进入触控板起走过的距离折成的格数（带正负），和已经挪了的字数。
    private(set) var position: CGFloat = 0
    private(set) var moved = 0

    init(x: CGFloat, time: TimeInterval) {
        lastX = x
        speedX = x
        lastTime = time
    }

    /// 手指移到 x：返回这一下要挪几个字（正数往后，负数往前，0 不动）。
    mutating func move(to x: CGFloat, at time: TimeInterval) -> Int {
        let dx = x - lastX
        lastX = x
        if time > lastTime {
            let dt = time - lastTime
            let weight = CGFloat(1 - exp(-dt / Self.smoothing))
            velocity += weight * ((x - speedX) / CGFloat(dt) - velocity)
            speedX = x
            lastTime = time
        }
        position += dx / Self.stepWidth(speed: abs(velocity))
        let reach = 0.5 + Self.hysteresis
        let ahead = position - CGFloat(moved)
        var steps = 0
        if ahead > reach {
            steps = Int((ahead - reach).rounded(.down)) + 1
        } else if ahead < -reach {
            steps = -(Int((-ahead - reach).rounded(.down)) + 1)
        }
        moved += steps
        return steps
    }

    /// 这个速度下每挪一个字要划多远。
    static func stepWidth(speed: CGFloat) -> CGFloat {
        max(slowStep - speed / speedPerPoint, fastStep)
    }
}
