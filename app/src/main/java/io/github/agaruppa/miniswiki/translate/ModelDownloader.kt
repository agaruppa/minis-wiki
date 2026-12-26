package io.github.agaruppa.miniswiki.translate

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

data class ModelPack(
    val pairId: String,
    val title: String,
    val repo: String,
    val approxMb: Int,
)

data class ModelDownloadState(
    val downloading: Boolean = false,
    val pairId: String? = null,
    val currentFile: String = "",
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val error: String? = null,
    val completed: Boolean = false,
) {
    val progress: Float
        get() = if (totalBytes > 0L) (downloadedBytes.toFloat() / totalBytes).coerceIn(0f, 1f) else 0f
}

/**
 * Одноразовый загрузчик квантованных оффлайн-моделей OPUS-MT (Apache-2.0 / CC-BY-4.0).
 * Запускается строго по явному действию пользователя; после скачивания перевод работает 100% оффлайн.
 */
class ModelDownloader(private val context: Context) {

    companion object {
        val AVAILABLE_PACKS: List<ModelPack> = listOf(
            ModelPack("en-ru", "Английский → Русский", "Xenova/opus-mt-en-ru", 112),
            ModelPack("de-ru", "Немецкий → Русский", "Xenova/opus-mt-de-ru", 110),
            ModelPack("fr-ru", "Французский → Русский", "Xenova/opus-mt-fr-ru", 110),
            ModelPack("es-ru", "Испанский → Русский", "Xenova/opus-mt-es-ru", 110),
            ModelPack("uk-ru", "Украинский → Русский", "Xenova/opus-mt-uk-ru", 108),
        )

        private val MODEL_FILES = listOf(
            "config.json" to "config.json",
            "tokenizer.json" to "tokenizer.json",
            "onnx/encoder_model_quantized.onnx" to "onnx/encoder_model_quantized.onnx",
            "onnx/decoder_model_quantized.onnx" to "onnx/decoder_model_quantized.onnx",
        )
    }

    private val _state = MutableStateFlow(ModelDownloadState())
    val state: StateFlow<ModelDownloadState> = _state.asStateFlow()

    fun internalModelsDir(): File = File(context.filesDir, "models").apply { mkdirs() }

    suspend fun downloadPack(pack: ModelPack, targetRootDir: File? = null): Result<File> =
        withContext(Dispatchers.IO) {
            val baseDir = targetRootDir?.takeIf { it.exists() || it.mkdirs() } ?: internalModelsDir()
            val pairDir = File(baseDir, pack.pairId).apply { mkdirs() }
            File(pairDir, "onnx").mkdirs()

            _state.value = ModelDownloadState(
                downloading = true,
                pairId = pack.pairId,
                currentFile = "Подготовка…",
            )

            runCatching {
                val baseUrl = "https://huggingface.co/${pack.repo}/resolve/main/"
                // Предварительно оцениваем общий размер (если сервер отдаёт Content-Length)
                val sizes = MODEL_FILES.map { (remote, _) -> probeSize(baseUrl + remote) }
                val totalAll = sizes.sum().takeIf { it > 0L } ?: (pack.approxMb.toLong() * 1024L * 1024L)
                var doneSoFar = 0L

                for (i in MODEL_FILES.indices) {
                    val (remoteRel, localRel) = MODEL_FILES[i]
                    val targetFile = File(pairDir, localRel)
                    val expected = sizes[i]
                    if (targetFile.isFile && targetFile.length() > 512 && (expected <= 0L || targetFile.length() == expected)) {
                        doneSoFar += targetFile.length()
                        _state.value = _state.value.copy(
                            currentFile = localRel,
                            downloadedBytes = doneSoFar,
                            totalBytes = totalAll,
                        )
                        continue
                    }

                    val partFile = File(pairDir, "$localRel.part")
                    partFile.parentFile?.mkdirs()
                    downloadSingleFile(
                        urlStr = baseUrl + remoteRel,
                        partFile = partFile,
                        onProgress = { fileDone ->
                            _state.value = _state.value.copy(
                                currentFile = localRel,
                                downloadedBytes = doneSoFar + fileDone,
                                totalBytes = totalAll,
                            )
                        },
                    )
                    if (targetFile.exists()) targetFile.delete()
                    if (!partFile.renameTo(targetFile)) {
                        partFile.copyTo(targetFile, overwrite = true)
                        partFile.delete()
                    }
                    doneSoFar += targetFile.length()
                }

                _state.value = ModelDownloadState(
                    downloading = false,
                    pairId = pack.pairId,
                    downloadedBytes = doneSoFar,
                    totalBytes = doneSoFar,
                    completed = true,
                )
                pairDir
            }.onFailure { err ->
                _state.value = ModelDownloadState(
                    downloading = false,
                    pairId = pack.pairId,
                    error = err.message ?: "Ошибка загрузки модели",
                )
            }
        }

    private fun probeSize(urlStr: String): Long = runCatching {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "HEAD"
            instanceFollowRedirects = true
            connectTimeout = 10_000
            readTimeout = 10_000
        }
        try {
            conn.contentLengthLong.coerceAtLeast(0L)
        } finally {
            conn.disconnect()
        }
    }.getOrDefault(0L)

    private fun downloadSingleFile(
        urlStr: String,
        partFile: File,
        onProgress: (Long) -> Unit,
    ) {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            instanceFollowRedirects = true
            connectTimeout = 15_000
            readTimeout = 30_000
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                error("HTTP $code при загрузке $urlStr")
            }
            conn.inputStream.use { input ->
                FileOutputStream(partFile).use { output ->
                    val buf = ByteArray(64 * 1024)
                    var copied = 0L
                    var lastEmit = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        output.write(buf, 0, n)
                        copied += n
                        if (copied - lastEmit >= 256 * 1024) {
                            lastEmit = copied
                            onProgress(copied)
                        }
                    }
                    output.flush()
                    onProgress(copied)
                }
            }
        } finally {
            conn.disconnect()
        }
    }
}
