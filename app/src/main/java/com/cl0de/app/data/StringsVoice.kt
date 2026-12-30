package com.cl0de.app.data

/** Voice strings: offline dictation, the model download offer, voice mode. English source strings; Indonesian in assets/i18n/id.tsv. */
object SVoice {
    val noSpeechService get() = I18n.t("No speech recognizer on this device")
    val micNeeded get() = I18n.t("Microphone access is needed")
    val micNeededDictate get() = I18n.t("Microphone access is needed to dictate")
    val serviceProblem get() = I18n.t("The speech recognition service ran into a problem, please try again later")
    val networkProblem get() = I18n.t("Connection problem, speech recognition stopped")
    val audioProblem get() = I18n.t("Microphone problem, speech recognition stopped")
    val serverProblem get() = I18n.t("The speech recognition server ran into a problem, please try again later")
    val stopped get() = I18n.t("Speech recognition stopped")

    val modelOffer get() = I18n.t("Offline dictation needs the Whisper voice model (about 104 MB), downloaded just once. Download it now?")
    val downloadModel get() = I18n.t("Download model")
    val modelFailed get() = I18n.t("Model download failed, check the connection and try again")
    val modelReady get() = I18n.t("Voice model ready, offline dictation is on")
    val transcribing get() = I18n.t("Transcribing…")
    val nothingHeard get() = I18n.t("Nothing was heard")

    fun downloadingModel(pct: Int) = I18n.t("Downloading voice model… $pct%")

    val ttsMissing get() = I18n.t("No text-to-speech engine on this device, so replies can't be read aloud")
    val recognitionUnavailable get() = I18n.t("Speech recognition is not available on this device")
}
