package tech.scorpionai.phone

import android.content.Context
import com.google.android.play.core.assetpacks.AssetPackManager
import com.google.android.play.core.assetpacks.AssetPackManagerFactory
import com.google.android.play.core.assetpacks.AssetPackState
import com.google.android.play.core.assetpacks.AssetPackStateUpdateListener
import com.google.android.play.core.assetpacks.model.AssetPackStatus
import java.io.File

/**
 * The model that comes with the Google Play build: Qwen3 1.7B, in an asset pack that Google Play downloads right after the app is installed
 * ("fast-follow"; the app itself may be 200 MB at most). The file is used where Play puts it, no copy.
 */
class PlayModel(context: Context) {
    companion object {
        const val PACK = "modelpack"
        const val FILE = "Qwen3-1.7B-Q4_K_M.gguf"
    }

    private val manager: AssetPackManager = AssetPackManagerFactory.getInstance(context)
    private var listener: AssetPackStateUpdateListener? = null

    /** The model file when Google Play has delivered it, otherwise null. */
    fun file(): File? {
        val dir = try {
            manager.getPackLocation(PACK)?.assetsPath()
        } catch (_: Exception) {
            null
        } ?: return null
        val f = File(dir, "models/$FILE")
        return if (f.exists()) f else null
    }

    /** Asks Google Play to download the pack (it normally does so by itself) and reports the progress. */
    fun fetch(onProgress: (Long, Long, String) -> Unit, onDone: (File) -> Unit, onFail: (String) -> Unit) {
        stop()
        val l = AssetPackStateUpdateListener { state: AssetPackState ->
            when (state.status()) {
                AssetPackStatus.COMPLETED -> {
                    stop()
                    val f = file()
                    if (f != null) onDone(f) else onFail("Google Play delivered the model, but it could not be found.")
                }
                AssetPackStatus.FAILED, AssetPackStatus.CANCELED, AssetPackStatus.NOT_INSTALLED ->
                    {
                        stop()
                        onFail("Google Play could not get the model (code " + state.errorCode() + ").")
                    }
                AssetPackStatus.WAITING_FOR_WIFI -> onProgress(state.bytesDownloaded(), state.totalBytesToDownload(), "Waiting for Wi-Fi ...")
                AssetPackStatus.REQUIRES_USER_CONFIRMATION -> onProgress(state.bytesDownloaded(), state.totalBytesToDownload(), "Google Play needs your approval to download it ...")
                else -> onProgress(state.bytesDownloaded(), state.totalBytesToDownload(), "Google Play is getting the built-in model ...")
            }
        }
        listener = l
        manager.registerListener(l)
        manager.fetch(listOf(PACK))
            .addOnSuccessListener { states ->
                val s = states.packStates()[PACK]
                if (s != null && s.status() == AssetPackStatus.COMPLETED) {
                    stop()
                    val f = file()
                    if (f != null) onDone(f)
                }
            }
            .addOnFailureListener { e ->
                stop()
                onFail("Google Play could not get the model: " + (e.message ?: "unknown problem"))
            }
    }

    fun stop() {
        listener?.let { manager.unregisterListener(it) }
        listener = null
    }
}
