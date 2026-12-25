import Foundation

/// Imports official DeepSeek Web/App exported `conversations.json` into DSHarness Go conversations.
public enum DeepSeekChatImporter {
    public static func importConversations(from data: Data) throws -> [ChatConversation] {
        guard let raw = try JSONSerialization.jsonObject(with: data) as? [[String: Any]] else {
            if let wrapped = try JSONSerialization.jsonObject(with: data) as? [String: Any],
               let list = wrapped["conversations"] as? [[String: Any]] {
                return list.compactMap(parseOne)
            }
            return []
        }
        return raw.compactMap(parseOne)
    }

    private static func parseOne(_ obj: [String: Any]) -> ChatConversation? {
        let title = (obj["title"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines)
        var messages: [ChatMessage] = []

        if let mapping = obj["mapping"] as? [String: [String: Any]] {
            // Walk linked nodes from root
            let rootId = mapping.first { ($0.value["parent"] as? String) == nil || $0.value["parent"] is NSNull }?.key
            var queue: [String] = rootId.map { [$0] } ?? Array(mapping.keys.sorted())
            var visited = Set<String>()
            while !queue.isEmpty {
                let id = queue.removeFirst()
                guard visited.insert(id).inserted, let node = mapping[id] else { continue }
                if let msg = node["message"] as? [String: Any],
                   let fragments = msg["fragments"] as? [[String: Any]] {
                    var contentParts: [String] = []
                    var thinkParts: [String] = []
                    var role: ChatRole = .assistant
                    for frag in fragments {
                        let kind = (frag["type"] as? String)?.uppercased() ?? ""
                        let text = (frag["content"] as? String) ?? ""
                        if kind == "REQUEST" {
                            role = .user
                            contentParts.append(text)
                        } else if kind == "THINK" {
                            thinkParts.append(text)
                        } else if !text.isEmpty {
                            contentParts.append(text)
                        }
                    }
                    let joined = contentParts.joined(separator: "\n").trimmingCharacters(in: .whitespacesAndNewlines)
                    if !joined.isEmpty {
                        messages.append(ChatMessage(
                            role: role,
                            content: joined,
                            reasoning: thinkParts.isEmpty ? nil : thinkParts.joined(separator: "\n"),
                            modelLabel: msg["model"] as? String
                        ))
                    }
                }
                if let children = node["children"] as? [String] {
                    queue.append(contentsOf: children)
                }
            }
        } else if let flat = obj["messages"] as? [[String: Any]] {
            for item in flat {
                let roleStr = (item["role"] as? String)?.lowercased() ?? "assistant"
                let role: ChatRole = roleStr == "user" ? .user : (roleStr == "system" ? .system : .assistant)
                let content = (item["content"] as? String) ?? ""
                guard !content.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { continue }
                messages.append(ChatMessage(
                    role: role,
                    content: content,
                    reasoning: item["reasoning_content"] as? String
                ))
            }
        }

        guard !messages.isEmpty else { return nil }
        return ChatConversation(
            title: (title?.isEmpty == false ? title! : String(messages.first!.content.prefix(24))),
            messages: messages
        )
    }
}
