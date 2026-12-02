import Foundation

/// One request as the stub server saw it.
struct SeenRequest: Sendable {
    var method: String
    /// Percent-encoded, as sent: `/v1/users/Ada%20Lovelace`.
    var path: String
    var query: String?
    var authorization: String?
    var contentType: String?
    var accept: String?
    var body: Data?

    /// The body as a JSON object, for comparing with a dictionary literal.
    var json: NSDictionary? {
        body.flatMap { try? JSONSerialization.jsonObject(with: $0) as? NSDictionary }
    }
}

/// What the stub answers for a route.
enum StubReply: Sendable {
    case json(Int, String)
    case empty(Int)
    case fail(URLError.Code)

    static func error(_ status: Int, _ code: String, _ message: String = "Server says no.") -> StubReply {
        .json(status, #"{"error":{"code":"\#(code)","message":"\#(message)"}}"#)
    }
}

/// A fake API reached through `URLProtocol`, so no test opens a socket. Each server answers on its
/// own made-up host, so tests can run side by side.
final class StubServer: @unchecked Sendable {
    let host = "stub-\(UUID().uuidString.lowercased()).invalid"
    var base: URL { URL(string: "https://\(host)/v1")! }

    private let lock = NSLock()
    private var routes: [String: StubReply] = [:]
    private var log: [SeenRequest] = []

    init() { StubURLProtocol.register(self) }

    /// A session that only ever talks to stub servers.
    func makeSession() -> URLSession {
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [StubURLProtocol.self]
        return URLSession(configuration: configuration)
    }

    /// Answer `method path` (path without the query) with `reply`. Later calls replace earlier ones.
    func on(_ method: String, _ path: String, _ reply: StubReply) {
        lock.withLock { routes["\(method) \(path)"] = reply }
    }

    var requests: [SeenRequest] { lock.withLock { log } }

    /// "POST /v1/auth/login" for each request, in order.
    var calls: [String] { requests.map { "\($0.method) \($0.path)" } }

    fileprivate func handle(_ request: SeenRequest) -> StubReply {
        lock.withLock {
            log.append(request)
            return routes["\(request.method) \(request.path)"] ?? .error(404, "not_found", "No stub for \(request.method) \(request.path)")
        }
    }
}

final class StubURLProtocol: URLProtocol, @unchecked Sendable {
    private final class Weak { weak var server: StubServer?; init(_ server: StubServer) { self.server = server } }
    private static let lock = NSLock()
    nonisolated(unsafe) private static var servers: [String: Weak] = [:]

    static func register(_ server: StubServer) {
        lock.withLock {
            servers = servers.filter { $0.value.server != nil }
            servers[server.host] = Weak(server)
        }
    }

    private static func server(for host: String?) -> StubServer? {
        lock.withLock { host.flatMap { servers[$0]?.server } }
    }

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        guard let url = request.url, let server = Self.server(for: url.host) else {
            client?.urlProtocol(self, didFailWithError: URLError(.cannotFindHost))
            return
        }
        let seen = SeenRequest(
            method: request.httpMethod ?? "GET",
            path: url.path(percentEncoded: true),
            query: url.query(percentEncoded: true),
            authorization: request.value(forHTTPHeaderField: "Authorization"),
            contentType: request.value(forHTTPHeaderField: "Content-Type"),
            accept: request.value(forHTTPHeaderField: "Accept"),
            body: request.httpBody ?? request.httpBodyStream.map(Self.read))
        switch server.handle(seen) {
        case let .json(status, text): respond(url, status, Data(text.utf8))
        case let .empty(status): respond(url, status, Data())
        case let .fail(code): client?.urlProtocol(self, didFailWithError: URLError(code))
        }
    }

    override func stopLoading() {}

    private func respond(_ url: URL, _ status: Int, _ body: Data) {
        let response = HTTPURLResponse(url: url, statusCode: status, httpVersion: "HTTP/1.1",
                                       headerFields: body.isEmpty ? [:] : ["Content-Type": "application/json"])!
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        if !body.isEmpty { client?.urlProtocol(self, didLoad: body) }
        client?.urlProtocolDidFinishLoading(self)
    }

    private static func read(_ stream: InputStream) -> Data {
        stream.open()
        defer { stream.close() }
        var data = Data()
        var buffer = [UInt8](repeating: 0, count: 4096)
        while stream.hasBytesAvailable {
            let count = stream.read(&buffer, maxLength: buffer.count)
            if count <= 0 { break }
            data.append(buffer, count: count)
        }
        return data
    }
}

/// Bodies shaped like docs/API.md.
enum Fixture {
    static func profile(_ username: String = "ada", sticker: String = "pencil", color: String = "tangerine",
                        title: String? = "purist") -> String {
        let title = title.map { "\"\($0)\"" } ?? "null"
        return #"""
        {"username":"\#(username)","avatar":{"sticker":"\#(sticker)","color":"\#(color)"},"title":\#(title),
         "showcase":["habit","crown"],"tint":"ocean",
         "stats":{"solved":42,"streak":6,"longestStreak":11,"best":{"easy":151,"medium":402,"hard":null},"trophies":9,"stickers":7},
         "joined":"2026-12-02"}
        """#
    }

    static func session(token: String, profile: String = Fixture.profile()) -> String {
        #"{"token":"\#(token)","profile":\#(profile)}"#
    }

    static func me(profile: String = Fixture.profile(), blocked: [String] = []) -> String {
        let list = blocked.map { "\"\($0)\"" }.joined(separator: ",")
        return #"{"profile":\#(profile),"blocked":[\#(list)]}"#
    }
}
