package io.github.agaruppa.miniswiki.translate

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.LongBuffer
import java.security.MessageDigest

data class TranslationModelInfo(
    val pairId: String,
    val sourceLang: String,
    val dirPath: String,
    val sizeMb: Long,
)

/**
 * 100% оффлайн нейросетевой переводчик на русский язык БЕЗ LLM.
 * Работает на ONNX Runtime + квантованных моделях OPUS-MT (`Xenova/opus-mt-*-ru`).
 *
 * Структура папки моделей (`modelsDir`, по умолчанию `/sdcard/Minis/translate-models/`):
 * - либо `modelsDir/en-ru/` (и др. пары: `de-ru`, `fr-ru`, `es-ru`, `uk-ru`),
 * - либо файлы прямо в `modelsDir/` (трактуется как `en-ru`).
 *
 * В каждой папке модели ожидаются:
 * - `encoder_model_quantized.onnx` (или `encoder_model_int8.onnx` / `encoder_model.onnx`, можно в подпапке `onnx/`)
 * - `decoder_model_quantized.onnx` (или `decoder_model_int8.onnx` / `decoder_model.onnx`, можно в подпапке `onnx/`)
 * - `tokenizer.json`
 * - `config.json` (опционально)
 */
class OfflineTranslator(private val context: Context) {

    private val mutex = Mutex()
    private val cacheDir: File by lazy {
        File(context.cacheDir, "translations").apply { mkdirs() }
    }

    private var loadedPair: String? = null
    private var loadedModelsDir: String = ""
    private var env: OrtEnvironment? = null
    private var encoderSession: OrtSession? = null
    private var decoderSession: OrtSession? = null
    private var tokenizer: UnigramTokenizer? = null

    fun discoverModels(modelsDirPath: String): List<TranslationModelInfo> {
        val roots = listOfNotNull(
            File(context.filesDir, "models").takeIf { it.exists() && it.isDirectory },
            File(modelsDirPath).takeIf { it.exists() && it.isDirectory },
        )
        if (roots.isEmpty()) return emptyList()

        val found = LinkedHashMap<String, TranslationModelInfo>()
        for (root in roots) {
            if (resolveModelFiles(root) != null && !found.containsKey("en-ru")) {
                found["en-ru"] = TranslationModelInfo(
                    pairId = "en-ru",
                    sourceLang = "en",
                    dirPath = root.absolutePath,
                    sizeMb = folderSizeMb(root),
                )
            }
            root.listFiles { f -> f.isDirectory && !f.name.startsWith(".") }
                ?.sortedBy { it.name.lowercase() }
                ?.forEach { sub ->
                    if (resolveModelFiles(sub) != null) {
                        val name = sub.name.lowercase()
                        val src = name.substringBefore("-ru").substringBefore("_ru").ifBlank { "en" }
                        if (!found.containsKey(name)) {
                            found[name] = TranslationModelInfo(
                                pairId = name,
                                sourceLang = src,
                                dirPath = sub.absolutePath,
                                sizeMb = folderSizeMb(sub),
                            )
                        }
                    }
                }
        }
        return found.values.toList()
    }

    fun isMostlyRussian(text: String): Boolean {
        var cyr = 0
        var lat = 0
        for (c in text) {
            when {
                c in '\u0400'..'\u04FF' -> cyr++
                c in 'A'..'Z' || c in 'a'..'z' -> lat++
            }
        }
        val total = cyr + lat
        return total == 0 || cyr.toFloat() / total >= 0.45f
    }

    suspend fun translateToRussian(
        text: String,
        sourceLang: String,
        modelsDirPath: String,
    ): String? = withContext(Dispatchers.Default) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return@withContext trimmed
        if (isMostlyRussian(trimmed)) return@withContext trimmed

        val normLang = normalizeLang(sourceLang)
        if (normLang == "ru") return@withContext trimmed

        val cacheFile = File(cacheDir, "${sha256("$normLang|$trimmed")}.txt")
        if (cacheFile.isFile) {
            runCatching { return@withContext cacheFile.readText(Charsets.UTF_8) }
        }

        val models = discoverModels(modelsDirPath)
        val chosen = models.firstOrNull { it.sourceLang == normLang }
            ?: models.firstOrNull { it.sourceLang == "en" }
            ?: models.firstOrNull()
            ?: return@withContext null

        val translated = mutex.withLock {
            ensureLoadedLocked(chosen, modelsDirPath)
            val enc = encoderSession ?: return@withLock null
            val dec = decoderSession ?: return@withLock null
            val tok = tokenizer ?: return@withLock null
            val ort = env ?: return@withLock null

            val chunks = splitIntoChunks(trimmed, maxChars = 320)
            val outChunks = ArrayList<String>(chunks.size)
            for (chunk in chunks) {
                val res = runCatching { translateChunk(ort, enc, dec, tok, chunk) }.getOrNull()
                outChunks.add(res?.takeIf { it.isNotBlank() } ?: chunk)
            }
            outChunks.joinToString(" ")
        } ?: return@withContext null

        runCatching { cacheFile.writeText(translated, Charsets.UTF_8) }
        translated
    }

    private fun ensureLoadedLocked(model: TranslationModelInfo, modelsDirPath: String) {
        if (loadedPair == model.pairId && loadedModelsDir == modelsDirPath && encoderSession != null && decoderSession != null) {
            return
        }
        releaseLocked()
        val files = resolveModelFiles(File(model.dirPath)) ?: return
        val ortEnv = OrtEnvironment.getEnvironment()
        val opts = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(Runtime.getRuntime().availableProcessors().coerceIn(2, 4))
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        }
        env = ortEnv
        tokenizer = UnigramTokenizer.fromFiles(files.tokenizerJson, files.configJson)
        encoderSession = ortEnv.createSession(files.encoderOnnx.absolutePath, opts)
        decoderSession = ortEnv.createSession(files.decoderOnnx.absolutePath, opts)
        loadedPair = model.pairId
        loadedModelsDir = modelsDirPath
    }

    private fun translateChunk(
        ort: OrtEnvironment,
        encoder: OrtSession,
        decoder: OrtSession,
        tok: UnigramTokenizer,
        text: String,
    ): String {
        val inputIds = tok.encode(text, maxTokens = 440)
        val seqLen = inputIds.size
        val idsLong = LongArray(seqLen) { inputIds[it].toLong() }
        val maskLong = LongArray(seqLen) { 1L }

        val idsTensor = OnnxTensor.createTensor(ort, LongBuffer.wrap(idsLong), longArrayOf(1, seqLen.toLong()))
        val maskTensor = OnnxTensor.createTensor(ort, LongBuffer.wrap(maskLong), longArrayOf(1, seqLen.toLong()))

        try {
            val encInputs = mapOf(
                "input_ids" to idsTensor,
                "attention_mask" to maskTensor,
            )
            encoder.run(encInputs).use { encOut ->
                val hiddenTensor = encOut.get(0) as OnnxTensor
                val generated = ArrayList<Int>(seqLen + 32)
                generated.add(tok.decoderStartTokenId)

                val maxNewTokens = (seqLen * 2 + 24).coerceIn(32, 300)
                val decInputNames = decoder.inputNames

                for (step in 0 until maxNewTokens) {
                    val decIdsLong = LongArray(generated.size) { generated[it].toLong() }
                    val decIdsTensor = OnnxTensor.createTensor(
                        ort,
                        LongBuffer.wrap(decIdsLong),
                        longArrayOf(1, decIdsLong.size.toLong()),
                    )
                    val nextToken = try {
                        val decInputs = HashMap<String, OnnxTensor>(4)
                        decInputs["input_ids"] = decIdsTensor
                        if ("encoder_hidden_states" in decInputNames) {
                            decInputs["encoder_hidden_states"] = hiddenTensor
                        }
                        if ("encoder_attention_mask" in decInputNames) {
                            decInputs["encoder_attention_mask"] = maskTensor
                        }
                        decoder.run(decInputs).use { decOut ->
                            val logitsTensor = decOut.get(0) as OnnxTensor
                            pickNextToken(logitsTensor, generated, tok)
                        }
                    } finally {
                        decIdsTensor.close()
                    }

                    if (nextToken == tok.eosTokenId) break
                    generated.add(nextToken)

                    // Защита от зацикливания на 3-граммах
                    val gSize = generated.size
                    if (gSize >= 9 &&
                        generated[gSize - 1] == generated[gSize - 4] &&
                        generated[gSize - 2] == generated[gSize - 5] &&
                        generated[gSize - 3] == generated[gSize - 6]
                    ) {
                        break
                    }
                }
                return tok.decode(generated.toIntArray())
            }
        } finally {
            idsTensor.close()
            maskTensor.close()
        }
    }

    private fun pickNextToken(
        logitsTensor: OnnxTensor,
        generated: List<Int>,
        tok: UnigramTokenizer,
    ): Int {
        val shape = logitsTensor.info.shape // [1, cur_len, vocab_size]
        val curLen = shape[1].toInt()
        val vocabSize = shape[2].toInt()
        val fb = logitsTensor.floatBuffer
        val offset = (curLen - 1) * vocabSize

        val lastToken = generated.lastOrNull() ?: -1
        var bestId = tok.eosTokenId
        var bestVal = Float.NEGATIVE_INFINITY
        for (i in 0 until vocabSize) {
            if (i == tok.padTokenId) continue
            var v = fb.get(offset + i)
            if (i == lastToken) v -= 1.2f
            if (v > bestVal) {
                bestVal = v
                bestId = i
            }
        }
        return bestId
    }

    private fun splitIntoChunks(text: String, maxChars: Int): List<String> {
        if (text.length <= maxChars) return listOf(text)
        val sentences = text.split(Regex("(?<=[.!?])\\s+"))
        val chunks = ArrayList<String>()
        val buf = StringBuilder()
        for (s in sentences) {
            if (s.length > maxChars) {
                if (buf.isNotEmpty()) {
                    chunks.add(buf.toString().trim())
                    buf.clear()
                }
                var idx = 0
                while (idx < s.length) {
                    val end = minOf(s.length, idx + maxChars)
                    chunks.add(s.substring(idx, end).trim())
                    idx = end
                }
            } else if (buf.length + s.length + 1 > maxChars) {
                if (buf.isNotEmpty()) chunks.add(buf.toString().trim())
                buf.clear()
                buf.append(s)
            } else {
                if (buf.isNotEmpty()) buf.append(' ')
                buf.append(s)
            }
        }
        if (buf.isNotEmpty()) chunks.add(buf.toString().trim())
        return chunks
    }

    private data class ModelFiles(
        val encoderOnnx: File,
        val decoderOnnx: File,
        val tokenizerJson: File,
        val configJson: File?,
    )

    private fun resolveModelFiles(dir: File): ModelFiles? {
        val tok = File(dir, "tokenizer.json").takeIf { it.isFile } ?: return null
        val cfg = File(dir, "config.json").takeIf { it.isFile }
        val onnxDirs = listOf(File(dir, "onnx"), dir)

        fun pick(names: List<String>): File? {
            for (d in onnxDirs) {
                for (n in names) {
                    val f = File(d, n)
                    if (f.isFile && f.length() > 1024) return f
                }
            }
            return null
        }

        val enc = pick(listOf("encoder_model_quantized.onnx", "encoder_model_int8.onnx", "encoder_model_uint8.onnx", "encoder_model.onnx"))
            ?: return null
        val dec = pick(listOf("decoder_model_quantized.onnx", "decoder_model_int8.onnx", "decoder_model_uint8.onnx", "decoder_model.onnx"))
            ?: return null
        return ModelFiles(enc, dec, tok, cfg)
    }

    private fun normalizeLang(lang: String): String {
        val l = lang.lowercase().trim()
        return when {
            l.startsWith("ru") -> "ru"
            l.startsWith("en") -> "en"
            l.startsWith("de") || l == "ger" || l == "deu" -> "de"
            l.startsWith("fr") || l == "fre" || l == "fra" -> "fr"
            l.startsWith("es") || l == "spa" -> "es"
            l.startsWith("uk") || l == "ukr" -> "uk"
            l.startsWith("it") || l == "ita" -> "it"
            else -> "en"
        }
    }

    private fun folderSizeMb(dir: File): Long {
        var total = 0L
        dir.walkTopDown().maxDepth(2).filter { it.isFile }.forEach { total += it.length() }
        return total / (1024 * 1024)
    }

    private fun sha256(s: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }.take(32)
    }

    private fun releaseLocked() {
        runCatching { encoderSession?.close() }
        runCatching { decoderSession?.close() }
        encoderSession = null
        decoderSession = null
        tokenizer = null
        loadedPair = null
    }

    suspend fun clearCache() = withContext(Dispatchers.IO) {
        cacheDir.listFiles()?.forEach { runCatching { it.delete() } }
    }

    suspend fun close() {
        mutex.withLock { releaseLocked() }
    }
}
