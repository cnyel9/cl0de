package com.cl0de.app.data

/** Offline model strings: the llama.cpp engine, the model catalog, downloads, the local server. English source strings; Indonesian in assets/i18n/id.tsv. */
object SOffline {
    val title get() = I18n.t("Offline Models")
    val settingsSubtitle get() = I18n.t("AI models that run on this phone, no internet needed")

    // Screen sections
    val serverTitle get() = I18n.t("Local server")
    val catalogTitle get() = I18n.t("Model catalog")
    val engineTitle get() = I18n.t("llama.cpp engine")
    val deviceRam get() = I18n.t("Device RAM")

    fun ramInfo(gb: String, highClass: Boolean) =
        "$gb GB · " + I18n.t(if (highClass) "8 GB and up class" else "under 8 GB class")

    // Local server status
    val serverStopped get() = I18n.t("Stopped · pick a downloaded model to start it")
    fun serverStarting(name: String) = I18n.t("Starting $name…")
    fun serverRunning(name: String) = I18n.t("Running · $name")
    fun serverFailed(msg: String) = I18n.t("Failed to start · $msg")
    val failRuntimeNotReady get() = I18n.t("runtime not ready")
    val failNoBackend get() = I18n.t("no backends are loaded")
    val stopServer get() = I18n.t("Stop local server")
    val activeLabel get() = I18n.t("Active")

    // Engine setup
    val engineMissing get() = I18n.t("The engine that runs offline models isn't on this device yet. Downloaded just once, about 19 MB.")
    val setUpEngine get() = I18n.t("Set up the engine")
    val engineReady get() = I18n.t("Engine ready")
    val engineFailed get() = I18n.t("Engine setup failed, check the connection and try again")
    val engineDownloading get() = I18n.t("Downloading the engine")
    val engineExtracting get() = I18n.t("Installing the engine")

    // Model entries
    val ready get() = I18n.t("Ready")
    val use get() = I18n.t("Use")
    val resumeDownload get() = I18n.t("Resume")
    val downloadingLabel get() = I18n.t("Downloading model")
    val downloadFailed get() = I18n.t("Download failed, the partial file was cleaned up")
    fun minRam(gb: String) = I18n.t("Min RAM $gb GB")
    fun needsRam(gb: String) = I18n.t("Needs a device with at least $gb GB of RAM")
    val deleteTitle get() = I18n.t("Delete this model?")
    fun deleteBody(name: String) = I18n.t("$name will be removed from this device. It can be downloaded again any time.")
    fun sizeMb(mb: String) = "$mb MB"

    // Speed test (llama-bench)
    val benchButton get() = I18n.t("Speed Test")
    val benchRunning get() = I18n.t("Measuring speed on this phone…")
    fun benchResult(pp: String, tg: String) = I18n.t("Measured on this phone · prompt $pp · writes $tg tokens/sec")
    val benchFailed get() = I18n.t("Speed test failed, try again")

    // Light agent (registered in the OpenCode config next to the provider, for offline sessions)
    val agentDescription get() = I18n.t("Light tool-free chat for offline models")
    val agentPrompt get() = I18n.t("You are a helpful assistant running entirely on the user's phone, with no internet and no tools. Answer briefly, clearly and directly, in the user's language. Never claim you can open files, run commands or access the internet.")

    // Chat gate messages (shown as a toast when a chat can't be sent yet)
    val gateNotDownloaded get() = I18n.t("This offline model isn't downloaded yet. Open Settings, Offline Models, to download it.")
    val gateEngineMissing get() = I18n.t("The offline model engine isn't set up yet. Open Settings, Offline Models, to set it up.")
    val gateServerFailed get() = I18n.t("The local server failed to start, please try again in a moment.")
    val gateServerSlow get() = I18n.t("The local server is still starting, wait a moment and send again.")

    /** Short strength description per catalog model id. Content data, kept next to the other offline strings. */
    fun desc(modelId: String): String = when (modelId) {
        "lfm2.5-350m" -> I18n.t("The lightest and fastest on weak phones, an emergency fallback; basic ability, short simple answers only.")
        "qwen3-0.6b" -> I18n.t("Small but from the Qwen3 family, multilingual including Indonesian; for light tasks and quick drafts.")
        "lfm2.5-1.2b" -> I18n.t("Built for on-device speed (observed at 21.2 tokens/sec on PocketPal's mid tier), follows instructions well for its size.")
        "gemma-3-1b" -> I18n.t("The safe anchor, strong in 140+ languages, the best general chat quality in the 1B class.")
        "bonsai-1.7b" -> I18n.t("Extreme 1-bit quantization: a very small file for a 1.7B model, quality below the Q4 class, fits the tightest phones.")
        "spark-x2.5-1.7b" -> I18n.t("A balanced 1.7B alternative; the backup pick in the small class.")
        "qwen3-1.7b" -> I18n.t("The strongest chat, coding and math quality in the small class, multilingual; the trade-off is more slowness on weak phones.")
        "lfm2-vl-1.6b" -> I18n.t("A compact speed-oriented LFM2 family model, the VL variant with a companion projector file.")
        "lfm2-2.6b" -> I18n.t("Knowledge and reasoning above the 1B class with a speed-oriented design; the heaviest and slowest in its class.")
        "bonsai-8b" -> I18n.t("An 8B model squeezed into a roughly 1.2 GB file by 1-bit quantization; trades quality for size.")
        "smollm3-3b" -> I18n.t("Fully open (training data and recipe included), 64K context, thinking mode can be switched on and off.")
        "bonsai-4b" -> I18n.t("The 4B member of the Bonsai family, 1-bit quantization, a file of only about 0.6 GB.")
        "gemma-3-4b" -> I18n.t("A leap in chat quality and languages over the 1B class, PocketPal's high-tier anchor.")
        "gemma-4-e2b" -> I18n.t("The efficient 2B member of the Gemma 4 generation, high quality per parameter, a large download because of its companion file.")
        "phi-4-mini-instruct" -> I18n.t("A reasoning, math and coding specialist in its class (the Phi family is trained on quality textbook data).")
        "gemma-4-e4b" -> I18n.t("The 4B efficient Gemma 4, the strongest in the high-class catalog, the largest download.")
        "lfm2.5-8b-a1b" -> I18n.t("An MoE trick: 8B in total but only about 1B active per token, so it feels like a small model with a big model's knowledge; the largest file at 4,845 MB, min RAM 6.3 GB.")
        "ministral-3-3b" -> I18n.t("Mistral's edge model, efficient, strong at following instructions and long contexts for the 3B class.")
        "qwen3.5-4b" -> I18n.t("The newest Qwen generation on the list, strong all-round and at coding, multilingual.")
        "spark-x2.5-4b" -> I18n.t("The 4B version of the Spark alternative, balanced; the backup pick in the big class.")
        else -> ""
    }
}
