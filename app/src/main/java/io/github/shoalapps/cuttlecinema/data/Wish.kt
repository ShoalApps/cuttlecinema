package io.github.shoalapps.cuttlecinema.data

/** What a version says about itself. Add-ons put this in words, each in its own way. */
data class Look(/** Lines from top to bottom, such as 1080. */ val quality: Int?, val bytes: Long?, /** Filmed off a cinema's screen. */ val recording: Boolean) {
    companion object {
        private val LINES = Regex("(?<![\\p{L}\\p{N}])(\\d{3,4})[pi](?![\\p{L}])", RegexOption.IGNORE_CASE)
        private val SIDES = Regex("(?<!\\d)(\\d{3,4}) ?[x×] ?(\\d{3,4})(?!\\d)")
        private val WORDS = Regex("(?<![\\p{L}\\p{N}])(4k|uhd|2k|qhd|fhd|sd)(?![\\p{L}\\p{N}])", RegexOption.IGNORE_CASE)
        private val SIZE = Regex("(?<![\\d.,])(\\d{1,4}(?:[.,]\\d{1,3})?) ?([GM])i?B(?![\\p{L}])", RegexOption.IGNORE_CASE)
        private val RECORDING = Regex("(?<![\\p{L}\\p{N}])(cam|camrip|hdcam|hqcam|hdts|telesync|telecine|hdtc)(?![\\p{L}\\p{N}])", RegexOption.IGNORE_CASE)

        fun of(v: Version): Look {
            val texts = listOfNotNull(v.name, v.detail, v.filename)
            val size = texts.firstNotNullOfOrNull(SIZE::find)?.let { m ->
                m.groupValues[1].replace(',', '.').toDoubleOrNull()?.let { (it * if (m.groupValues[2].equals("G", true)) 1e9 else 1e6).toLong() }
            }
            return Look(texts.firstNotNullOfOrNull(::quality), v.videoSize ?: size, texts.any(RECORDING::containsMatchIn))
        }

        private fun quality(text: String): Int? {
            LINES.find(text)?.let { return it.groupValues[1].toInt() }
            // By its width, as a wide film has fewer lines than its name says.
            SIDES.find(text)?.let { m ->
                val width = m.groupValues[1].toInt()
                return when { width >= 3000 -> 2160; width >= 2200 -> 1440; width >= 1700 -> 1080; width >= 1100 -> 720; else -> m.groupValues[2].toInt() }
            }
            return when (WORDS.find(text)?.value?.lowercase()) { "4k", "uhd" -> 2160; "2k", "qhd" -> 1440; "fhd" -> 1080; "sd" -> 480; else -> null }
        }
    }
}

/** Which versions someone would rather have. 0 is no wish. */
data class Wish(val quality: Int = 0, val bytes: Long = 0) {
    /** Neither better nor larger than wanted, as far as it says. */
    fun fits(v: Version) = (quality == 0 || (v.look.quality ?: 0) <= quality) && (bytes == 0L || (v.look.bytes ?: 0) <= bytes)

    /** Exactly what's wanted, so there's no reason to wait for more. */
    fun met(v: Version) = fits(v) && !v.look.recording && (quality == 0 || v.look.quality == quality)

    /** The best first. Otherwise they stay as their source put them, which mostly knows best. */
    fun order(all: List<Version>): List<Version> =
        all.sortedWith(compareBy({ it.look.recording }, { bytes > 0 && (it.look.bytes ?: 0) > bytes }, { far(it.look.quality) }))

    /** The most like [playing]. Something picked that's beyond the wish shows that this time it doesn't count. */
    fun alike(playing: Version, from: List<Version>): Version? =
        Alike.pick(playing, if (fits(playing)) from.filter(::fits).ifEmpty { from } else from)

    private fun far(q: Int?) = when {
        quality == 0 -> 0
        // It could be anything, so it comes after what's known to fit.
        q == null -> 10_000
        q <= quality -> quality - q
        else -> 10_000 + q
    }

    companion object {
        /** What can be chosen in Settings. */
        val QUALITIES = listOf(0, 2160, 1080, 720)
        val QUALITIES_MOBILE = listOf(0, 1080, 720, 480)
        val SIZES = listOf(0, 2, 5, 15)

        fun of(s: Settings, metered: Boolean) =
            Wish(if (metered && s.streamQualityMobile > 0) s.streamQualityMobile else s.streamQuality, s.streamGigabytes * 1_000_000_000L)
    }
}
