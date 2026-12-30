import Foundation

/// Helpers tipados sobre SupabaseClient. Todos lanzan APIError.http en no-2xx.
extension SupabaseClient {
    private static func check(_ data: Data, _ http: HTTPURLResponse) throws {
        guard (200..<300).contains(http.statusCode) else {
            throw APIError.http(status: http.statusCode, body: String(data: data, encoding: .utf8) ?? "")
        }
    }

    /// GET que decodifica el JSON. `query` ya contiene los filtros PostgREST (ej. `id=eq.X`).
    func get<T: Decodable>(_ path: String, query: [URLQueryItem] = [], headers: [String: String] = [:]) async throws -> T {
        let (data, http) = try await request(path, query: query, headers: headers)
        try Self.check(data, http)
        return try JSONDecoder().decode(T.self, from: data)
    }

    /// Cuenta exacta (Prefer: count=exact) leída del header Content-Range.
    func count(_ path: String, query: [URLQueryItem]) async throws -> Int {
        let (data, http) = try await request(path, query: query + [URLQueryItem(name: "select", value: "id")],
                                             headers: ["Prefer": "count=exact", "Range-Unit": "items", "Range": "0-0"])
        guard (200..<300).contains(http.statusCode) else {
            throw APIError.http(status: http.statusCode, body: String(data: data, encoding: .utf8) ?? "")
        }
        if let range = http.value(forHTTPHeaderField: "Content-Range"),
           let total = range.split(separator: "/").last, let n = Int(total) { return n }
        return 0
    }

    /// POST/PATCH con body Encodable. `returning` pide return=representation y decodifica.
    func send<B: Encodable, T: Decodable>(_ method: String, _ path: String, query: [URLQueryItem] = [],
                                          body: B, prefer: String = "return=representation") async throws -> T {
        let (data, http) = try await request(path, method: method, query: query,
                                             body: try JSONEncoder().encode(body), headers: ["Prefer": prefer])
        try Self.check(data, http)
        return try JSONDecoder().decode(T.self, from: data)
    }

    /// POST/PATCH/DELETE sin cuerpo de respuesta relevante.
    func sendVoid<B: Encodable>(_ method: String, _ path: String, query: [URLQueryItem] = [],
                                body: B? = Optional<String>.none, prefer: String? = nil) async throws {
        let payload = try body.map { try JSONEncoder().encode($0) }
        var headers: [String: String] = [:]
        if let prefer { headers["Prefer"] = prefer }
        let (data, http) = try await request(path, method: method, query: query, body: payload, headers: headers)
        try Self.check(data, http)
    }

    func delete(_ path: String, query: [URLQueryItem]) async throws {
        let (data, http) = try await request(path, method: "DELETE", query: query)
        try Self.check(data, http)
    }

    /// RPC de PostgREST: POST rest/v1/rpc/<fn>.
    func rpc<B: Encodable, T: Decodable>(_ fn: String, body: B) async throws -> T {
        let (data, http) = try await request("rest/v1/rpc/\(fn)", method: "POST", body: try JSONEncoder().encode(body))
        try Self.check(data, http)
        return try JSONDecoder().decode(T.self, from: data)
    }

    func rpcVoid<B: Encodable>(_ fn: String, body: B) async throws {
        let (data, http) = try await request("rest/v1/rpc/\(fn)", method: "POST", body: try JSONEncoder().encode(body))
        try Self.check(data, http)
    }

    // MARK: Storage

    /// Sube bytes a Storage con x-upsert (idempotente: reintentar no duplica).
    func uploadFile(bucket: String, path: String, data: Data, contentType: String = "image/jpeg") async throws {
        let (body, http) = try await request("storage/v1/object/\(bucket)/\(path)", method: "POST", body: data,
                                             headers: ["Content-Type": contentType, "x-upsert": "true"])
        try Self.check(body, http)
    }

    func deleteFile(bucket: String, path: String) async throws {
        let (body, http) = try await request("storage/v1/object/\(bucket)/\(path)", method: "DELETE")
        try Self.check(body, http)
    }

    /// Descarga autenticada (sirve tanto para buckets públicos como privados).
    func downloadFile(bucket: String, path: String) async throws -> Data {
        let (body, http) = try await request("storage/v1/object/authenticated/\(bucket)/\(path)")
        try Self.check(body, http)
        return body
    }
}

/// Fecha ISO8601 para columnas timestamptz.
enum ISO {
    private static let f: ISO8601DateFormatter = {
        let f = ISO8601DateFormatter(); f.formatOptions = [.withInternetDateTime, .withFractionalSeconds]; return f
    }()
    static func string(_ date: Date = Date()) -> String { f.string(from: date) }
    static func date(_ s: String?) -> Date? {
        guard let s else { return nil }
        return f.date(from: s) ?? ISO8601DateFormatter().date(from: s)
    }
}
