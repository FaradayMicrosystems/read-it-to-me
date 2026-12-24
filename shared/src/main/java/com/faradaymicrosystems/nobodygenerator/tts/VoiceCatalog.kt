package com.faradaymicrosystems.nobodygenerator.tts

data class VoiceOption(
    val name: String,
    val label: String,
    val country: String,
    val offline: Boolean,
    val quality: Int,
    /** Offline neural (Kokoro) voice rather than one of the phone's own. */
    val natural: Boolean = false,
)

/** Describes voices and picks the default. */
object VoiceCatalog {
    private val GOOGLE_CODE = Regex("""-x-([a-z]{3})-(local|network)$""")
    private val REGION_NAMES = mapOf(
        "AU" to "Australian", "NZ" to "New Zealand", "GB" to "British", "IE" to "Irish",
        "US" to "American", "CA" to "Canadian", "IN" to "Indian", "ZA" to "South African",
        "NG" to "Nigerian",
    )

    /** The natural (Kokoro) voices, for when they're installed. */
    fun naturalOptions(): List<VoiceOption> = KokoroVoices.all.map { v ->
        VoiceOption(v.optionName, v.label, if (v.british) "GB" else "US", offline = true, quality = 500, natural = true)
    }

    fun defaultVoice(options: List<VoiceOption>): VoiceOption? =
        options.firstOrNull { it.name == KokoroVoices.default.optionName }
            ?: options.firstOrNull { it.country == "AU" && it.offline }
            ?: options.firstOrNull { it.country == "AU" }
            ?: options.firstOrNull()

    fun hasAustralian(options: List<VoiceOption>) = options.any { it.country == "AU" && !it.natural }

    /** "en-au-x-aub-local" -> "Australian · Voice B · offline". */
    fun label(name: String, country: String, offline: Boolean): String {
        val region = REGION_NAMES[country.uppercase()] ?: country.ifBlank { "English" }
        val code = GOOGLE_CODE.find(name)?.groupValues?.get(1)
        val voice = if (code != null) "Voice ${code.last().uppercaseChar()}" else name
        return "$region · $voice · ${if (offline) "offline" else "online"}"
    }
}
