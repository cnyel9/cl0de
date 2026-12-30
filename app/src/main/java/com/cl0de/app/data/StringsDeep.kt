package com.cl0de.app.data

/** Deep provider strings: the local bridge, its Node.js runtime, the light chat agent. English source strings; Indonesian in assets/i18n/id.tsv. */
object SDeep {
    // Light agent (registered in the OpenCode config next to the provider, for Deep sessions)
    val agentDescription get() = I18n.t("Light tool-free chat for Deep models")
    val agentPrompt get() = I18n.t("You are a helpful assistant for everyday chat, running through the DeepChat service, with no tools at all. Answer briefly, clearly and directly, in the user's language. Never claim you can open files, run commands or use tools; when asked for something that needs tools, politely explain that Deep models are for chat only.")

    // Chat gate messages (shown as a toast when a chat can't be sent yet)
    val gateModelGone get() = I18n.t("This Deep model is no longer in the catalog. Pick another Deep model in the model picker.")
    val gateServerFailed get() = I18n.t("The Deep bridge failed to start, please try again in a moment.")
    val gateServerSlow get() = I18n.t("The Deep bridge is still starting, wait a moment and send again.")

    // Bridge supervisor state fragments (short, like the llama ones)
    val failRuntimeNotReady get() = I18n.t("runtime not ready")
    val failStaging get() = I18n.t("bridge files could not be prepared")
    val failNoNode get() = I18n.t("Node.js could not be installed")
    // Chat-only info strip in chat while a Deep model is selected
    val chatOnly get() = I18n.t("Deep models are for everyday chat only, not an agent: they can't run tools.")
}
