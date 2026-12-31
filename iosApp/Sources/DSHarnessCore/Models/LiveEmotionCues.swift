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
        "pleading", "begging", "mysterious", "urgent", "narrator", "neutral", "matter-of-fact",
        // Tones
        "shouting", "screaming", "whispering", "whisper", "whispers", "emphasis", "quietly", "loudly",
        "soft", "voice",
        // Human sounds
        "laughing", "laugh", "laughs", "chuckling", "chuckle", "chuckles", "giggling", "giggle", "giggles",
        "sobbing", "sob", "sobs", "crying", "cry", "cries", "sighing", "sigh", "sighs", "groaning", "groan",
        "panting", "gasping", "gasp", "gasps", "yawning", "yawn", "snoring", "sniffling", "sniffle",
        "sniffles", "choking", "trembling", "shaky", "breathless", "exhale", "inhale",
        // Atmosphere & pauses
        "break", "long-break", "pause",
    ]

    private static let pauseHeads: Set<String> = ["break", "long-break", "pause"]
    private static let neutralResetHeads: Set<String> = ["neutral", "matter-of-fact", "narrator"]
    private static let soundEffectHeads: Set<String> = [
        "laughing", "laugh", "laughs", "chuckling", "chuckle", "chuckles", "giggling", "giggle", "giggles",
        "sobbing", "sob", "sobs", "crying", "cry", "cries", "sighing", "sigh", "sighs", "groaning", "groan",
        "panting", "gasping", "gasp", "gasps", "yawning", "yawn", "snoring", "sniffling", "sniffle",
        "sniffles", "choking", "exhale", "inhale",
    ]

    private static let modifiers: Set<String> = [
        "slightly", "very", "extremely", "a", "bit", "mildly", "deeply", "really", "super", "somewhat", "quite", "so",
    ]

    private static let cueRegex: NSRegularExpression? = try? NSRegularExpression(
        pattern: #"[ \t]?\[([A-Za-z][A-Za-z ,'\-]{0,60})\](?!\()[ \t]?"#,
        options: []
    )

    public enum CueKind: Sendable, Equatable {
        case sustainedTone
        case soundEffect
        case pause
        case neutralReset
    }

    public struct ChunkContinuityResult: Sendable, Equatable {
        /// Chunk text formatted for Fish Audio S2/S3 (with sustained tone carried across stateless chunk calls).
        public let fishText: String
        /// Effective sustained tone active for THIS chunk (for MiniMax `emotion` / OpenAI `instructions`).
        public let chunkTone: String?
        /// Sustained tone to carry forward into the NEXT chunk of the same reply.
        public let activeTone: String?

        public init(fishText: String, chunkTone: String?, activeTone: String?) {
            self.fishText = fishText
            self.chunkTone = chunkTone
            self.activeTone = activeTone
        }
    }

    private static func headWord(of body: String) -> String? {
        let words = body.lowercased()
            .split(whereSeparator: { $0 == " " || $0 == "," })
            .map(String.init)
        for word in words {
            if modifiers.contains(word) { continue }
            return word
        }
        return nil
    }

    /// Returns `true` when the bracket body (e.g. `"aggrieved, holding back tears"`) is a recognized cue.
    public static func isCueBody(_ body: String) -> Bool {
        guard let head = headWord(of: body) else { return false }
        return cueHeads.contains(head)
    }

    /// Classifies a recognized cue body into sustained mood/tone, one-shot vocal sound, pause, or neutral reset.
    public static func classifyCueBody(_ body: String) -> CueKind {
        guard let head = headWord(of: body) else { return .sustainedTone }
        if pauseHeads.contains(head) { return .pause }
        if neutralResetHeads.contains(head) { return .neutralReset }
        if soundEffectHeads.contains(head) { return .soundEffect }
        return .sustainedTone
    }

    /// When a chunk contains only a one-shot vocal sound (e.g. `[laughing]`, `[sighing]`, `[sobbing]`),
    /// infers a natural sustained tone for following chunks without repeating the sound effect itself.
    public static func inferredSustainedTone(fromSoundBody body: String) -> String? {
        guard let head = headWord(of: body) else { return nil }
        switch head {
        case "laughing", "laugh", "laughs", "chuckling", "chuckle", "chuckles", "giggling", "giggle", "giggles":
            return "cheerful"
        case "sobbing", "sob", "sobs", "crying", "cry", "cries", "sniffling", "sniffle", "sniffles", "choking":
            return "sad"
        case "sighing", "sigh", "sighs", "groaning", "groan":
            return "empathetic"
        case "gasping", "gasp", "gasps":
            return "surprised"
        case "panting":
            return "excited"
        case "yawning", "yawn", "snoring":
            return "sleepy"
        default:
            return nil
        }
    }

    /// Preserves emotional tone continuity across BOTH stateless per-chunk streaming TTS calls AND
    /// multiple sentences inside the same chunk (where Fish Audio S2/S3 tags otherwise decay after `。`/`!`/`?`).
    ///
    /// Carries the active sustained tone forward until the LLM transitions to a new tone cue
    /// (e.g. `[gentle]`, `[excited]`) or explicitly resets via `[neutral]` / `[matter-of-fact]`,
    /// while NEVER auto-repeating one-shot vocal sound effects (`[laughing]`, `[sighing]`, `[sobbing]`)
    /// and NEVER prepending a contradictory old tone in front of a leading vocal sound effect.
    public static func applyContinuity(to rawChunk: String, activeTone: String?) -> ChunkContinuityResult {
        let trimmed = rawChunk.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else {
            return ChunkContinuityResult(fishText: "", chunkTone: activeTone, activeTone: activeTone)
        }

        enum Segment {
            case text(String)
            case cue(raw: String, body: String, kind: CueKind)
        }

        var segments: [Segment] = []
        let ns = trimmed as NSString
        let matches = (trimmed.contains("[") ? cueRegex?.matches(in: trimmed, range: NSRange(location: 0, length: ns.length)) : nil) ?? []
        var cursorUTF16 = 0
        for m in matches where m.numberOfRanges >= 2 {
            let body = ns.substring(with: m.range(at: 1)).trimmingCharacters(in: .whitespacesAndNewlines)
            guard isCueBody(body) else { continue }
            if m.range.location > cursorUTF16 {
                let textPart = ns.substring(with: NSRange(location: cursorUTF16, length: m.range.location - cursorUTF16))
                if !textPart.isEmpty { segments.append(.text(textPart)) }
            }
            let rawPart = ns.substring(with: m.range)
            segments.append(.cue(raw: rawPart, body: body, kind: classifyCueBody(body)))
            cursorUTF16 = m.range.location + m.range.length
        }
        if cursorUTF16 < ns.length {
            let tailPart = ns.substring(from: cursorUTF16)
            if !tailPart.isEmpty { segments.append(.text(tailPart)) }
        }

        let closingChars: Set<Character> = ["”", "’", "\"", "'", "）", ")", "」", "』", "》", "】", "]"]
        let strongPunct: Set<Character> = ["。", "！", "？", "!", "?", "\n"]

        var output = ""
        var currentTone = activeTone
        var hasSpokenAnyText = false
        var firstExplicitTone: String? = nil
        var startedWithNeutralReset = false
        var atSentenceStart = true
        var justEmittedCueForThisSentence = false

        func hasSpeakableScalar(in slice: ArraySlice<Character>) -> Bool {
            slice.contains { ch in
                ch.unicodeScalars.contains { CharacterSet.letters.contains($0) || CharacterSet.decimalDigits.contains($0) }
            }
        }

        for seg in segments {
            switch seg {
            case let .cue(raw, body, kind):
                switch kind {
                case .sustainedTone:
                    if !hasSpokenAnyText && firstExplicitTone == nil && !startedWithNeutralReset {
                        firstExplicitTone = body
                    }
                    currentTone = body
                    justEmittedCueForThisSentence = true
                    output += raw
                case .neutralReset:
                    if !hasSpokenAnyText && firstExplicitTone == nil {
                        startedWithNeutralReset = true
                    }
                    currentTone = nil
                    justEmittedCueForThisSentence = true
                    // Strip `[neutral]` / `[matter-of-fact]` control tokens from Fish Audio text,
                    // keeping a single separating space if the reset token separated two Latin words.
                    if raw.hasPrefix(" ") && raw.hasSuffix(" "), let last = output.last, last.isASCII, last.isLetter || last.isPunctuation {
                        output += " "
                    }
                case .soundEffect:
                    if let inferred = inferredSustainedTone(fromSoundBody: body) {
                        let prevFamily = minimaxEmotion(forToneCue: currentTone)
                        let inferredFamily = minimaxEmotion(forToneCue: inferred)
                        if currentTone == nil || (prevFamily != nil && inferredFamily != nil && prevFamily != inferredFamily) {
                            currentTone = inferred
                        }
                        if !hasSpokenAnyText && firstExplicitTone == nil && !startedWithNeutralReset {
                            firstExplicitTone = currentTone
                        }
                    }
                    // Never prepend an old tone directly in front of a leading vocal sound effect (e.g. `[sad] [laughing]`).
                    if atSentenceStart {
                        justEmittedCueForThisSentence = true
                    }
                    output += raw
                case .pause:
                    output += raw
                }

            case let .text(textPart):
                let chars = Array(textPart)
                let count = chars.count
                var i = 0
                while i < count {
                    let ch = chars[i]
                    if atSentenceStart && !ch.isWhitespace && !closingChars.contains(ch) && !strongPunct.contains(ch) && ch != "." && ch != "…" {
                        if !justEmittedCueForThisSentence,
                           let tone = currentTone, !tone.isEmpty,
                           hasSpeakableScalar(in: chars[i..<count]) {
                            output += "[\(tone)] "
                        }
                        atSentenceStart = false
                        justEmittedCueForThisSentence = false
                        hasSpokenAnyText = true
                    } else if ch.unicodeScalars.contains(where: { CharacterSet.letters.contains($0) || CharacterSet.decimalDigits.contains($0) }) {
                        hasSpokenAnyText = true
                    }

                    output.append(ch)

                    let isSentenceEnd: Bool = {
                        if strongPunct.contains(ch) { return true }
                        if ch == "." {
                            let prevIsDigit = i > 0 && chars[i - 1].isNumber
                            let nextChar: Character? = (i + 1 < count) ? chars[i + 1] : nil
                            if prevIsDigit, let next = nextChar, next.isNumber { return false }
                            if let next = nextChar {
                                return next.isWhitespace || next == "\n" || closingChars.contains(next)
                            }
                            return true
                        }
                        return false
                    }()

                    if isSentenceEnd {
                        // Consume repeated terminators / closing quotes belonging to this sentence before arming the next sentence
                        var j = i + 1
                        while j < count && (closingChars.contains(chars[j]) || strongPunct.contains(chars[j])) {
                            output.append(chars[j])
                            j += 1
                        }
                        i = j
                        atSentenceStart = true
                        justEmittedCueForThisSentence = false
                        continue
                    }

                    i += 1
                }
            }
        }

        let effectiveChunkTone: String? = {
            if startedWithNeutralReset { return nil }
            if let explicit = firstExplicitTone { return explicit }
            return activeTone ?? currentTone
        }()

        return ChunkContinuityResult(
            fishText: output.trimmingCharacters(in: .whitespacesAndNewlines),
            chunkTone: effectiveChunkTone,
            activeTone: currentTone
        )
    }

    /// Maps a context-driven sustained emotion cue to MiniMax `t2a_v2`'s native `voice_setting.emotion` enum.
    public static func minimaxEmotion(forToneCue cue: String?) -> String? {
        guard let cue, let head = headWord(of: cue) else { return nil }
        switch head {
        case "happy", "delighted", "excited", "cheerful", "joyful", "playful", "teasing", "amused",
             "proud", "grateful", "optimistic", "hopeful", "giddy", "enthusiastic", "warm", "friendly",
             "loving", "affectionate", "encouraging", "satisfied":
            return "happy"
        case "sad", "disappointed", "regretful", "guilty", "ashamed", "lonely", "depressed", "heartbroken",
             "aggrieved", "hurt", "wronged", "tearful", "teary", "unhappy", "pouting", "sulky", "apologetic",
             "pessimistic", "nostalgic", "exhausted", "tired", "upset", "resigned", "moved", "voice":
            return "sad"
        case "angry", "furious", "annoyed", "frustrated", "sarcastic", "shouting", "screaming":
            return "angry"
        case "scared", "worried", "nervous", "anxious", "panicked", "startled", "flustered", "hesitant",
             "shy", "uncertain", "doubtful", "trembling", "shaky", "pleading", "begging", "urgent":
            return "fearful"
        case "disgusted", "disdainful", "contemptuous", "jealous", "envious":
            return "disgusted"
        case "surprised", "curious", "mysterious":
            return "surprised"
        case "calm", "gentle", "tender", "comforting", "reassuring", "empathetic", "sympathetic",
             "compassionate", "relaxed", "relieved", "thoughtful", "serious", "soft", "whispering",
             "whisper", "whispers", "quietly", "sleepy", "confident", "determined":
            return "calm"
        case "neutral", "indifferent", "bored", "matter-of-fact", "narrator":
            return "neutral"
        default:
            return nil
        }
    }

    /// Composes a dynamic per-sentence style instruction for instruct-capable OpenAI / Qwen TTS models.
    public static func openAIInstruction(base: String, toneCue: String?) -> String {
        guard let cue = toneCue?.trimmingCharacters(in: .whitespacesAndNewlines), !cue.isEmpty else {
            return base
        }
        return "\(base) Perform this sentence with a \(cue) tone that fits the current conversation context seamlessly."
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

    /// Short wire-only reminder appended exclusively to the HTTP user turn in Live Voice mode
    /// (never displayed or saved) so fast Flash models reliably keep context-adaptive emotional cues across turns.
    public static let wireContextHint: String =
        "[Voice acting: read the recent conversation context & user's mood; place matching lowercase English [cue] tags at opening and whenever the emotion shifts across sentences; switch to [calm] or [neutral] for plain factual answers]"

    /// System-prompt directive teaching the Live Voice LLM to act context-adaptive, full-reply emotions through `[bracket]` cues.
    public static let llmActingDirective: String = """
    CONTEXT-ADAPTIVE EMOTIONAL VOICE ACTING (your reply is performed sentence-by-sentence by an expressive voice engine that reads inline cues):
    - Adapt your tone dynamically to the FULL conversation context and recent turns — never stay locked to one flat mood! Read the user's current emotional state, topic, and how the conversation has evolved across turns.
    - FULL-REPLY EMOTIONAL CONTINUITY: Always place the fitting emotional tone cue at the start of the reply so the ENTIRE reply carries that feeling (not just the first phrase), and place a fresh cue whenever the emotion naturally shifts mid-reply (e.g. "[surprised] 哇，真的吗？[excited] 这也太棒了，恭喜你！" or "[apologetic] 抱歉抱歉，刚才说成中文了。[warm] 我马上用日语再说一遍……" or "[empathetic] 听起来你今天真的受委屈了。[gentle] 先别硬撑着，慢慢跟我说。").
    - Sustained tone cues: [happy], [delighted], [excited], [cheerful], [playful], [teasing], [warm], [gentle], [soft tone], [empathetic], [comforting], [reassuring], [sad], [disappointed], [worried], [nervous], [embarrassed], [shy], [upset], [frustrated], [surprised], [curious], [relieved], [moved], [proud], [apologetic], [serious], [thoughtful], [whispering], [calm], [neutral]. Intensity modifiers allowed: [slightly sad], [very excited].
    - One-shot human sounds (place right where the sound occurs, without repeating every sentence): [laughing] 哈哈哈 / haha, [chuckling], [giggling], [sighing], [gasping], [sniffling], [sobbing], [voice breaking]. Pauses: [break], [long-break].
    - Context transitions:
      • User vents, feels sad/stressed/lonely: sustain [empathetic] -> [gentle] / [comforting] throughout the whole reply (add [sighing] only where natural).
      • User shares good news or jokes: sustain [delighted] / [excited] / [playful] (with [laughing] or [chuckling] where fitting).
      • User criticizes, scolds, or points out your mistake: sound genuinely [apologetic] or [aggrieved, holding back tears] as fits the context, then soften smoothly to [warm] / [gentle] as you fix it or once they calm down.
      • User switches back to dry facts, numbers, weather, or technical questions: transition smoothly to [calm] or [neutral] so factual answers sound natural and clear.
    - Cues are ALWAYS lowercase English in square brackets, even when replying in Chinese, Japanese or Korean. Never translate, explain, quote or mention the cues, and never put them inside a word.
    """
}
