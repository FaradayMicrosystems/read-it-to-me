package com.faradaymicrosystems.nobodygenerator.tts

import android.speech.tts.TextToSpeech
import android.speech.tts.Voice

private val REGION_ORDER = listOf("AU", "NZ", "GB", "IE", "US", "CA", "IN", "ZA")

/** The phone's own English voices, Australian first. */
fun VoiceCatalog.options(voices: Collection<Voice>): List<VoiceOption> = voices
    .filter { it.locale.language == "en" }
    .filterNot { TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED in (it.features ?: emptySet()) }
    .map { v ->
        val offline = !v.isNetworkConnectionRequired
        VoiceOption(v.name, label(v.name, v.locale.country, offline), v.locale.country, offline, v.quality)
    }
    .distinctBy { it.name }
    .sortedWith(
        compareBy<VoiceOption> { REGION_ORDER.indexOf(it.country).let { i -> if (i < 0) 99 else i } }
            .thenBy { !it.offline }
            .thenByDescending { it.quality }
            .thenBy { it.label },
    )
