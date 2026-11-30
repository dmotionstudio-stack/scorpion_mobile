package tech.scorpionai.phone

import android.app.ActivityManager
import android.content.Context

/** What this phone has, as far as choosing a model goes. */
data class PhoneInfo(val ramGb: Double, val cores: Int) {
    val summary: String get() = "%.1f GB memory, %d processor cores".format(ramGb, cores)
}

fun phoneInfo(context: Context): PhoneInfo {
    val info = ActivityManager.MemoryInfo()
    context.getSystemService(ActivityManager::class.java)?.getMemoryInfo(info)
    return PhoneInfo(info.totalMem / 1073741824.0, Runtime.getRuntime().availableProcessors())
}

private fun model(file: String) = CATALOG.first { it.file == file }

/**
 * The model that suits this phone: the answers have to come quickly on the processor, so the middle size is the pick for most phones
 * and the smallest for phones with little memory. (The memory the phone reports is a little under its box: a 12 GB phone says about 11.)
 */
fun recommended(phone: PhoneInfo): ModelInfo = when {
    phone.ramGb >= 5.5 -> model("Qwen3-1.7B-Q4_K_M.gguf")
    else -> model("qwen2.5-1.5b-instruct-q4_k_m.gguf")
}

/** The best answers this phone can hold in memory (slower than [recommended]), or null when only the small ones fit. */
fun bestFit(phone: PhoneInfo): ModelInfo? = if (phone.ramGb >= 10.0) model("Qwen3-4B-Q4_K_M.gguf") else if (phone.ramGb >= 7.0) model("Qwen3-1.7B-Q4_K_M.gguf") else null
