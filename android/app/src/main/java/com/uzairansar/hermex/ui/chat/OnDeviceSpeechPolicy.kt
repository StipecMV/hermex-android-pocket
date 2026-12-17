package com.uzairansar.hermex.ui.chat

/**
 * How the on-device voice reads a reply (iOS `OnDeviceSpeech` / `OnDeviceSpeechRender`, #1820).
 *
 * iOS bug #1820 was `AVSpeechSynthesizer.write` ending the render on a zero-length buffer at an
 * internal chunk boundary of a long utterance, cutting the rest of the reply off. Android's
 * `TextToSpeech.speak` takes one string of at most `getMaxSpeechInputLength()` (4,000)
 * characters and fails or truncates a longer reply, so the whole reply is split into
 * speech-sized chunks and queued in order; the last chunk's completion ends playback.
 */
internal object OnDeviceSpeechPolicy {
    const val DefaultMaximumChunkLength = 4_000

    /**
     * [text] split into chunks of at most [maxLength] characters, preferring a break after a
     * newline or whitespace in the back half of the window. Concatenating the chunks returns
     * [text] exactly: nothing of the reply is dropped or repeated.
     */
    fun chunks(text: String, maxLength: Int = DefaultMaximumChunkLength): List<String> {
        if (text.isBlank() || maxLength <= 0) return emptyList()
        if (text.length <= maxLength) return listOf(text)
        val chunks = mutableListOf<String>()
        var start = 0
        while (start < text.length) {
            val hardEnd = minOf(start + maxLength, text.length)
            if (hardEnd == text.length) {
                chunks += text.substring(start)
                break
            }
            val end = preferredEnd(text, start, hardEnd, maxLength)
            chunks += text.substring(start, end)
            start = end
        }
        return chunks
    }

    private fun preferredEnd(text: String, start: Int, hardEnd: Int, maxLength: Int): Int {
        val windowFloor = maxOf(start + 1, hardEnd - maxLength / 2)
        for (index in hardEnd - 1 downTo windowFloor) {
            if (text[index] == '\n') return index + 1
        }
        for (index in hardEnd - 1 downTo windowFloor) {
            if (text[index].isWhitespace()) return index + 1
        }
        return hardEnd
    }
}
