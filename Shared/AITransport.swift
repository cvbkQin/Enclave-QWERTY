import Foundation

/// 先创建挂起的任务，只有校验与 resume 同处一次临界区，才可与主 App 的暂停排定先后。
/// 不持锁等待响应。URLSession 的异步 bytes(for:) 不暴露这一同步交付点。
final class AITransport: NSObject, URLSessionDataDelegate, @unchecked Sendable {
    struct Bytes: AsyncSequence {
        typealias Element = UInt8
        let chunks: AsyncThrowingStream<Data, Error>
        func makeAsyncIterator() -> Iterator { Iterator(source: chunks.makeAsyncIterator()) }
        struct Iterator: AsyncIteratorProtocol {
            var source: AsyncThrowingStream<Data, Error>.Iterator
            var bytes = Data().makeIterator()

            mutating func next() async throws -> UInt8? {
                while true {
                    if let byte = bytes.next() { return byte }
                    try Task.checkCancellation()
                    guard let data = try await source.next() else { return nil }
                    bytes = data.makeIterator()
                }
            }
        }
    }

    #if DEBUG
    var testProtocol: URLProtocol.Type?
    #endif
    private let base: URLSession
    private let permit: AIWithdrawal.Permit?
    private let headers = AsyncThrowingStream<URLResponse, Error>.makeStream()
    private let chunks = AsyncThrowingStream<Data, Error>.makeStream()

    init(base: URLSession, permit: AIWithdrawal.Permit?) {
        self.base = base
        self.permit = permit
    }

    func bytes(for request: URLRequest) async throws -> (Bytes, URLResponse) {
        guard let permit, let url = request.url, let host = ConsentStore.endpoint(of: url.absoluteString) else {
            throw CancellationError()
        }
        let configuration = base.configuration
        #if DEBUG
        if let testProtocol { configuration.protocolClasses = [testProtocol] }
        #endif
        let session = URLSession(configuration: configuration, delegate: self, delegateQueue: nil)
        let task = session.dataTask(with: request)
        let watch = Task {
            while !Task.isCancelled {
                try await Task.sleep(nanoseconds: 300_000_000)
                if !permit.valid { task.cancel(); return }
            }
        }
        chunks.continuation.onTermination = { _ in
            watch.cancel()
            session.invalidateAndCancel()
        }
        do {
            guard permit.perform(at: host, { task.resume() }) else { throw CancellationError() }
            var iterator = headers.stream.makeAsyncIterator()
            guard let response = try await iterator.next() else { throw CancellationError() }
            return (Bytes(chunks: chunks.stream), response)
        } catch {
            cancel()
            throw error
        }
    }

    func cancel() {
        headers.continuation.finish(throwing: CancellationError())
        chunks.continuation.finish(throwing: CancellationError())
    }

    func data(for request: URLRequest) async throws -> (Data, URLResponse) {
        defer { cancel() }
        let (bytes, response) = try await bytes(for: request)
        var data = Data()
        for try await chunk in bytes.chunks { data.append(chunk) }
        guard !Task.isCancelled, permit?.valid == true else { throw CancellationError() }
        return (data, response)
    }

    // 内置服务继续由原证书绑定委托核验，绝不降级为系统默认。
    func urlSession(_ session: URLSession, didReceive challenge: URLAuthenticationChallenge,
                    completionHandler: @escaping (URLSession.AuthChallengeDisposition, URLCredential?) -> Void) {
        if base === URLSession.shared {
            completionHandler(.performDefaultHandling, nil)
        } else if let verify = base.delegate?.urlSession(_:didReceive:completionHandler:) {
            verify(base, challenge, completionHandler)
        } else {
            completionHandler(.cancelAuthenticationChallenge, nil)
        }
    }

    func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse,
                    newRequest request: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) {
        guard let original = task.originalRequest?.url, let url = request.url, original.scheme == url.scheme,
              let host = ConsentStore.endpoint(of: url.absoluteString),
              host == ConsentStore.endpoint(of: original.absoluteString),
              permit?.perform(at: host, { completionHandler(request) }) == true else {
            completionHandler(nil)
            return
        }
    }

    func urlSession(_ session: URLSession, dataTask: URLSessionDataTask, didReceive response: URLResponse,
                    completionHandler: @escaping (URLSession.ResponseDisposition) -> Void) {
        headers.continuation.yield(response)
        headers.continuation.finish()
        completionHandler(.allow)
    }

    func urlSession(_ session: URLSession, dataTask: URLSessionDataTask, didReceive data: Data) {
        chunks.continuation.yield(data)
    }

    func urlSession(_ session: URLSession, task: URLSessionTask, didCompleteWithError error: Error?) {
        let failure: Error? = permit?.valid == true ? error : CancellationError()
        headers.continuation.finish(throwing: failure)
        chunks.continuation.finish(throwing: failure)
    }
}
