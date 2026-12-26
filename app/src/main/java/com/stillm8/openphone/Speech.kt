package com.stillm8.openphone

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.speech.RecognitionService
import android.speech.RecognizerIntent
import android.telephony.TelephonyManager
import java.util.Locale

/** Chooses who turns speech into text, and in which language and accent. */
object Speech {
    val LANGUAGES = listOf(
        "" to "Follow the phone", "en-PK" to "English (Pakistan)", "en-IN" to "English (India)", "en-US" to "English (US)",
        "en-GB" to "English (UK)", "ur-PK" to "Urdu", "hi-IN" to "Hindi", "pa-Guru-IN" to "Punjabi", "ar-SA" to "Arabic",
    )

    /** The phone's language spoken where its SIM is from: British English on a Pakistani SIM becomes Pakistani English. */
    fun accent(phone: Locale, country: String): String =
        if (country.length == 2) Locale(phone.language, country.uppercase()).toLanguageTag() else phone.toLanguageTag()

    fun language(context: Context, config: Config): String = config.speechLanguage.ifEmpty {
        val t = context.getSystemService(TelephonyManager::class.java)
        accent(Locale.getDefault(), runCatching { t.simCountryIso.ifEmpty { t.networkCountryIso } }.getOrDefault("").orEmpty())
    }

    /** Google's online service, or null to use whatever the phone has chosen. */
    fun online(context: Context): ComponentName? =
        context.packageManager.queryIntentServices(Intent(RecognitionService.SERVICE_INTERFACE), 0)
            .firstOrNull { it.serviceInfo.packageName == "com.google.android.googlequicksearchbox" }
            ?.let { ComponentName(it.serviceInfo.packageName, it.serviceInfo.name) }

    /** What was understood so far: Google splits it into words it is sure of and words that may still change. */
    fun soFar(sure: String?, unsure: String?) = listOf(sure, unsure).mapNotNull { it?.trim()?.ifEmpty { null } }.joinToString(" ")

    fun request(language: String?, hints: List<String>): Intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
        // People pause to think in the middle of a task.
        .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 2000)
        .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 2000)
        .apply {
            language?.let { putExtra(RecognizerIntent.EXTRA_LANGUAGE, it) }
            if (Build.VERSION.SDK_INT >= 33 && hints.isNotEmpty())
                putStringArrayListExtra(RecognizerIntent.EXTRA_BIASING_STRINGS, ArrayList(hints.take(100)))
        }
}
