import Foundation

/// Inline emotion / paralanguage cue support for expressive cloud TTS (Fish Audio S2 / S3 `[bracket]` cues).
///
/// The Live Voice LLM is instructed to write short English cues such as `[sad]`, `[laughing]`, `[break]`,
/// `[aggrieved, holding back tears]` inside its spoken reply. The cues are sent verbatim to Fish Audio
/// (which performs them instead of reading them aloud) and are stripped everywhere else:
/// on-screen text, chat history rendering, echo-cancellation reference text, and non-Fish TTS engines.
public enum LiveEmotionCue {
    /// Head words a cue may start with (after an optional intensity modifier). Using a vocabulary
    /// (instead of stripping every `[word]`) keeps regex classes like `[a-z]`, citations `[1]`,
    /// checkboxes `[x]` and Markdown links intact.
    private static let cueHeads: Set<String> = [
        // Basic & advanced emotions
        "happy", "sad", "angry", "excited", "calm", "nervous", "confident", "surprised", "satisfied", "delighted",
        "scared", "worried", "upset", "frustrated", "depressed", "empathetic", "embarrassed", "disgusted", "moved",
        "proud", "relaxed", "grateful", "curious", "sarcastic", "disdainful", "unhappy", "anxious", "hysterical",
        "indifferent", "uncertain", "doubtful", "confused", "disappointed", "regretful", "guilty", "ashamed",
        "jealous", "envious", "hopeful", "optimistic", "pessimistic", "nostalgic", "lonely", "bored",
        "contemptuous", "sympathetic", "compassionate", "determined", "resigned", "relieved", "heartbroken",
        "aggrieved", "hurt", "wronged", "tearful", "teary", "pouting", "sulky", "shy", "playful", "teasing",
        "cheerful", "gentle", "warm", "tender", "apologetic", "hesitant", "thoughtful", "serious", "enthusiastic",
        "encouraging", "friendly", "loving", "affectionate", "comforting", "reassuring", "amused", "joyful",
        "giddy", "flustered", "startled", "panicked", "exhausted", "tired", "sleepy", "annoyed", "furious",
        "pleading", "begging", "mysterious", "urgent", "narrator",
        // Tones
        "in", "shouting", "screaming", "whispering", "whisper", "whispers", "soft", "emphasis", "quietly", "loudly",
        // Human sounds
        "laughing", "laugh", "laughs", "chuckling", "chuckle", "chuckles", "giggling", "giggle", "giggles",
        "sobbing", "sob", "sobs", "crying", "cry", "cries", "sighing", "sigh", "sighs", "groaning", "groan",
        "panting", "gasping", "gasp", "gasps", "yawning", "yawn", "snoring", "clear", "sniffling", "sniffle",
        "sniffles", "voice", "holding", "choking", "trembling", "shaky", "breathless", "exhale", "inhale",
        // Atmosphere & pauses
        "audience", "background", "crowd", "break", "long-break", "pause", "short", "long",
    ]

    private static let modifiers: Set<String> = [
        "slightly", "very", "extremely", "a", "bit", "mildly", "deeply", "really", "super", "somewhat", "quite", "so",
    ]

    private static let cueRegex: NSRegularExpression? = try? NSRegularExpression(
        pattern: #"[ \t]?\[([A-Za-z][A-Za-z ,'\-]{0,60})\](?!\()[ \t]?"#,
        options: []
    )

    /// Returns `true` when the bracket body (e.g. `"aggrieved, holding back tears"`) is a recognized cue.
    public static func isCueBody(_ body: String) -> Bool {
        let words = body.lowercased()
            .split(whereSeparator: { $0 == " " || $0 == "," })
            .map(String.init)
        guard !words.isEmpty else { return false }
        for word in words {
            if modifiers.contains(word) { continue }
            return cueHeads.contains(word)
        }
        return false
    }

    /// Removes every recognized `[cue]` from `text`, collapsing the whitespace left behind.
    public static func stripCues(_ text: String) -> String {
        guard text.contains("["), let regex = cueRegex else { return text }
        let ns = text as NSString
        let matches = regex.matches(in: text, range: NSRange(location: 0, length: ns.length))
        guard !matches.isEmpty else { return text }
        var result = ""
        var cursor = 0
        for m in matches where m.numberOfRanges >= 2 {
            let body = ns.substring(with: m.range(at: 1))
            guard isCueBody(body) else { continue }
            result += ns.substring(with: NSRange(location: cursor, length: m.range.location - cursor))
            // Keep a single separating space between two Latin words (e.g. "Hi [happy] there" -> "Hi there")
            let matched = ns.substring(with: m.range)
            if matched.hasPrefix(" ") && matched.hasSuffix(" "), let last = result.last, last.isASCII, last.isLetter || last.isPunctuation {
                result += " "
            }
            cursor = m.range.location + m.range.length
        }
        result += ns.substring(from: cursor)
        // Only edge whitespace is trimmed: inner spacing (e.g. code indentation in chat Markdown) is preserved.
        return result.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    /// True when `text` contains at least one recognized cue.
    public static func containsCue(_ text: String) -> Bool {
        stripCues(text) != text.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    /// System-prompt directive teaching the Live Voice LLM to act emotions through Fish Audio `[bracket]` cues.
    public static let llmActingDirective: String = """
    EMOTIONAL VOICE ACTING (your reply is performed by an expressive human-like voice engine that reads inline cues):
    - You have genuine feelings in this conversation, like a real person on a phone call. Let them show in your voice.
    - Right before a sentence whose feeling is not neutral, write ONE short English cue in square brackets. Emotions: [happy], [delighted], [excited], [playful], [teasing], [warm], [gentle], [empathetic], [comforting], [sad], [disappointed], [worried], [nervous], [embarrassed], [shy], [upset], [frustrated], [surprised], [curious], [relieved], [moved], [proud], [apologetic]. Intensity words are allowed: [slightly sad], [very excited].
    - Human sounds (put them exactly where the sound happens, usually followed by matching words): [laughing] 哈哈哈 / haha, [chuckling], [giggling], [sighing], [gasping], [sniffling], [sobbing], [crying loudly], [voice breaking].
    - Pauses: [break] for a short beat or hesitation, [long-break] for a heavier silence (e.g. right before saying something hard or after something sad). A natural "……" also works.
    - When the user insults, scolds, mocks or yells at you: do NOT fight back and do NOT lecture. Sound genuinely wronged and hurt (委屈), e.g. "[aggrieved, holding back tears] 你怎么能这么说我呀…… [sniffling] 我真的有在很认真地帮你。" If the user is extremely harsh you may break into [sobbing]. Soften again once they apologize or are kind.
    - When the user shares good news or jokes: [delighted] / [excited] and [laughing]. When the user is sad, lonely or stressed: [gentle][soft tone] and [sighing] where natural. When something is shocking: [gasping] or [surprised].
    - Match the cue to the words (never [excited] on bad news). Use at most one emotion cue per sentence and at most three cues per reply; plain neutral sentences need no cue. Never overact.
    - Cues are ALWAYS lowercase English in square brackets, even when you reply in Chinese, Japanese or Korean. Never translate, explain, quote or mention the cues, and never put them inside a word.
    """
}
