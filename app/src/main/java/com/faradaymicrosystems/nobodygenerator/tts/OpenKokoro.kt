package com.faradaymicrosystems.nobodygenerator.tts

import java.io.File

/** On the phone the natural voices run inside the app. */
internal suspend fun openKokoro(dir: File, voice: KokoroVoice, speed: Float): SpeechEngine = KokoroEngine.create(dir, voice, speed)
