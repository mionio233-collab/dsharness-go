package io.github.hakunm.deepseekharness.data

fun conversationImageReferences(text: String): List<String> =
    Regex("!\\[[^\\]]*]\\(\\s*(<[^>]+>|[^\\n]+?)\\s*\\)").findAll(text).map { match ->
        match.groupValues[1].trim().removeSurrounding("<", ">").substringBefore(" \"")
    }.filter { Regex("\\.(png|jpe?g|gif|webp|svg)(?:[?#].*)?$", RegexOption.IGNORE_CASE).containsMatchIn(it) }
        .distinct().toList()

