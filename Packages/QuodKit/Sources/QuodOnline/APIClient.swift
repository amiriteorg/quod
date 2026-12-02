import Foundation
import QuodCore

/// An error the API returned, or a transport failure mapped to the same shape.
public struct APIError: Error, Equatable, Sendable, LocalizedError {
    public var status: Int
    public var code: String
    public var message: String

    public var errorDescription: String? { message }

    public static let offline = APIError(status: 0, code: "offline", message: "You’re offline. Try again when you have a connection.")

    /// Plain words for the codes a person can do something about.
    public var friendlyMessage: String {
        switch code {
        case "username_taken": "That username is taken."
        case "invalid_username": "Usernames are 3–20 letters, numbers, _ or ."
        case "weak_password": "Use at least 8 characters."
        case "invalid_credentials": "That username and password don’t match."
        case "rate_limited": "Too many tries. Wait a minute and try again."
        case "unauthorized": "Your session ended. Sign in again."
        case "invalid_image": "Pick a smaller JPEG, PNG or WebP photo."
        case "payload_too_large": "That photo is too large. Try another one."
        case "offline": APIError.offline.message
        default: message.isEmpty ? "Something went wrong." : message
        }
    }
}

/// A thin JSON client for `api.quod.app/v1`.
public struct APIClient: Sendable {
    public static let defaultBase = URL(string: "https://api.quod.app/v1")!

    public var base: URL
    public var session: URLSession
    public var token: @Sendable () -> String?

    public init(base: URL = LaunchOptions.apiBase ?? APIClient.defaultBase,
                session: URLSession = .shared,
                token: @escaping @Sendable () -> String? = { nil }) {
        self.base = base
        self.session = session
        self.token = token
    }

    static let decoder: JSONDecoder = JSONDecoder()
    static let encoder: JSONEncoder = {
        let encoder = JSONEncoder()
        encoder.outputFormatting = [.sortedKeys]
        return encoder
    }()

    /// Send a request and decode the response. `Empty` decodes a 204.
    ///
    /// `path` is relative to the base, may carry a query, and is used as written: it must already be
    /// percent-encoded. Escape anything a person typed with `pathSegment` (or for a query value,
    /// `addingPercentEncoding`), and only that, so nothing is escaped twice.
    public func send<Response: Decodable>(_ method: String, _ path: String, body: (some Encodable)? = Optional<Empty>.none,
                                          as: Response.Type = Response.self) async throws -> Response {
        let root = base.absoluteString.hasSuffix("/") ? String(base.absoluteString.dropLast()) : base.absoluteString
        guard let url = URL(string: root + "/" + path.drop(while: { $0 == "/" })) else {
            throw APIError(status: 0, code: "bad_request", message: "That request could not be made.")
        }
        var request = URLRequest(url: url, timeoutInterval: 20)
        request.httpMethod = method
        request.setValue("application/json", forHTTPHeaderField: "Accept")
        if let token = token() { request.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization") }
        if let body {
            request.setValue("application/json", forHTTPHeaderField: "Content-Type")
            request.httpBody = try Self.encoder.encode(body)
        }

        let data: Data
        let response: URLResponse
        do {
            (data, response) = try await session.data(for: request)
        } catch let error as URLError where [.notConnectedToInternet, .networkConnectionLost, .timedOut, .cannotFindHost, .cannotConnectToHost].contains(error.code) {
            throw APIError.offline
        }
        guard let http = response as? HTTPURLResponse else { throw APIError(status: 0, code: "bad_response", message: "No response.") }
        guard (200..<300).contains(http.statusCode) else {
            if let envelope = try? Self.decoder.decode(ErrorEnvelope.self, from: data) {
                throw APIError(status: http.statusCode, code: envelope.error.code, message: envelope.error.message)
            }
            throw APIError(status: http.statusCode, code: "http_\(http.statusCode)", message: HTTPURLResponse.localizedString(forStatusCode: http.statusCode))
        }
        if Response.self == Empty.self || data.isEmpty {
            if let empty = Empty() as? Response { return empty }
        }
        return try Self.decoder.decode(Response.self, from: data)
    }

    /// Upload raw binary data (such as a compressed JPEG avatar) and decode a JSON response.
    public func sendBinary<Response: Decodable>(_ method: String, _ path: String, data payload: Data, contentType: String,
                                                as: Response.Type = Response.self) async throws -> Response {
        let root = base.absoluteString.hasSuffix("/") ? String(base.absoluteString.dropLast()) : base.absoluteString
        guard let url = URL(string: root + "/" + path.drop(while: { $0 == "/" })) else {
            throw APIError(status: 0, code: "bad_request", message: "That request could not be made.")
        }
        var request = URLRequest(url: url, timeoutInterval: 30)
        request.httpMethod = method
        request.setValue("application/json", forHTTPHeaderField: "Accept")
        request.setValue(contentType, forHTTPHeaderField: "Content-Type")
        if let token = token() { request.setValue("Bearer \(token)", forHTTPHeaderField: "Authorization") }
        request.httpBody = payload

        let data: Data
        let response: URLResponse
        do {
            (data, response) = try await session.data(for: request)
        } catch let error as URLError where [.notConnectedToInternet, .networkConnectionLost, .timedOut, .cannotFindHost, .cannotConnectToHost].contains(error.code) {
            throw APIError.offline
        }
        guard let http = response as? HTTPURLResponse else { throw APIError(status: 0, code: "bad_response", message: "No response.") }
        guard (200..<300).contains(http.statusCode) else {
            if let envelope = try? Self.decoder.decode(ErrorEnvelope.self, from: data) {
                throw APIError(status: http.statusCode, code: envelope.error.code, message: envelope.error.message)
            }
            throw APIError(status: http.statusCode, code: "http_\(http.statusCode)", message: HTTPURLResponse.localizedString(forStatusCode: http.statusCode))
        }
        if Response.self == Empty.self || data.isEmpty {
            if let empty = Empty() as? Response { return empty }
        }
        return try Self.decoder.decode(Response.self, from: data)
    }

    struct ErrorEnvelope: Decodable {
        struct Body: Decodable { var code: String; var message: String }
        var error: Body
    }
}

/// No body, or a 204.
public struct Empty: Codable, Sendable, Equatable {
    public init() {}
}

extension String {
    /// Percent-encode one path segment, such as a username.
    var pathSegment: String {
        addingPercentEncoding(withAllowedCharacters: .urlPathAllowed.subtracting(CharacterSet(charactersIn: "/?#"))) ?? self
    }
}
