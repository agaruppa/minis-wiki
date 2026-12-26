package io.github.agaruppa.miniswiki.translate

import org.json.JSONObject
import java.io.File

/**
 * Чистый Kotlin Unigram SentencePiece токенизатор, читающий стандартный HuggingFace `tokenizer.json`
 * (формат `Xenova/opus-mt-*`: `model.type == "Unigram"`, `Metaspace("▁")`).
 *
 * Не требует нативных C++ библиотек SentencePiece — полностью оффлайн и покрывается JVM-тестами.
 */
class UnigramTokenizer private constructor(
    private val idToPiece: Array<String>,
    private val pieceToId: Map<String, Int>,
    private val pieceScore: FloatArray,
    private val maxPieceLen: Int,
    val eosTokenId: Int,
    val unkTokenId: Int,
    val padTokenId: Int,
    val decoderStartTokenId: Int,
) {
    private val metaspace = '▁'

    fun encode(text: String, maxTokens: Int = 480): IntArray {
        val cleaned = text.replace(Regex("\\s+"), " ").trim()
        if (cleaned.isEmpty()) return intArrayOf(eosTokenId)

        val words = cleaned.split(' ')
        val out = ArrayList<Int>(words.size * 2 + 2)
        for (w in words) {
            if (w.isEmpty()) continue
            val prefixed = "$metaspace$w"
            encodeWordViterbi(prefixed, out)
            if (out.size >= maxTokens - 1) break
        }
        if (out.size > maxTokens - 1) {
            out.subList(maxTokens - 1, out.size).clear()
        }
        out.add(eosTokenId)
        return out.toIntArray()
    }

    private fun encodeWordViterbi(word: String, out: MutableList<Int>) {
        val n = word.length
        val bestScore = FloatArray(n + 1) { Float.NEGATIVE_INFINITY }
        val bestPrev = IntArray(n + 1) { -1 }
        val bestId = IntArray(n + 1) { unkTokenId }
        bestScore[0] = 0f

        for (i in 0 until n) {
            val base = bestScore[i]
            if (base == Float.NEGATIVE_INFINITY) continue
            val maxEnd = minOf(n, i + maxPieceLen)
            var matchedAny = false
            for (end in (i + 1)..maxEnd) {
                val sub = word.substring(i, end)
                val id = pieceToId[sub]
                if (id != null) {
                    matchedAny = true
                    val candidate = base + pieceScore[id]
                    if (candidate > bestScore[end]) {
                        bestScore[end] = candidate
                        bestPrev[end] = i
                        bestId[end] = id
                    }
                }
            }
            if (!matchedAny) {
                // Неизвестный символ -> <unk> с сильным штрафом
                val next = i + 1
                val candidate = base - 20f
                if (candidate > bestScore[next]) {
                    bestScore[next] = candidate
                    bestPrev[next] = i
                    bestId[next] = unkTokenId
                }
            }
        }

        val rev = ArrayList<Int>()
        var pos = n
        while (pos > 0) {
            val prev = bestPrev[pos]
            if (prev < 0) break
            rev.add(bestId[pos])
            pos = prev
        }
        for (i in rev.size - 1 downTo 0) {
            out.add(rev[i])
        }
    }

    fun decode(ids: IntArray): String {
        val sb = StringBuilder(ids.size * 4)
        for (id in ids) {
            if (id == eosTokenId || id == padTokenId || id == decoderStartTokenId) continue
            if (id < 0 || id >= idToPiece.size) continue
            val p = idToPiece[id]
            if (p == "</s>" || p == "<pad>" || p == "<unk>") continue
            sb.append(p)
        }
        return sb.toString()
            .replace(metaspace, ' ')
            .replace(Regex(" +([.,!?;:])"), "$1")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    companion object {
        fun fromFiles(tokenizerJsonFile: File, configJsonFile: File? = null): UnigramTokenizer {
            val root = JSONObject(tokenizerJsonFile.readText(Charsets.UTF_8))
            val model = root.getJSONObject("model")
            val vocabArr = model.getJSONArray("vocab")
            val size = vocabArr.length()

            val idToPiece = Array(size) { "" }
            val pieceToId = HashMap<String, Int>(size * 2)
            val pieceScore = FloatArray(size)
            var maxLen = 1

            for (i in 0 until size) {
                val pair = vocabArr.getJSONArray(i)
                val piece = pair.getString(0)
                val score = pair.getDouble(1).toFloat()
                idToPiece[i] = piece
                pieceToId[piece] = i
                pieceScore[i] = score
                if (piece.length > maxLen) maxLen = piece.length
            }

            var eosId = pieceToId["</s>"] ?: 0
            var unkId = pieceToId["<unk>"] ?: 1
            var padId = pieceToId["<pad>"] ?: (size - 1)
            var decStartId = padId

            if (configJsonFile != null && configJsonFile.isFile) {
                runCatching {
                    val cfg = JSONObject(configJsonFile.readText(Charsets.UTF_8))
                    if (cfg.has("eos_token_id")) eosId = cfg.getInt("eos_token_id")
                    if (cfg.has("pad_token_id")) padId = cfg.getInt("pad_token_id")
                    if (cfg.has("decoder_start_token_id")) decStartId = cfg.getInt("decoder_start_token_id")
                }
            }

            return UnigramTokenizer(
                idToPiece = idToPiece,
                pieceToId = pieceToId,
                pieceScore = pieceScore,
                maxPieceLen = maxLen.coerceAtMost(32),
                eosTokenId = eosId,
                unkTokenId = unkId,
                padTokenId = padId,
                decoderStartTokenId = decStartId,
            )
        }

        /** Удобный фабричный метод для unit-тестов без файловой системы. */
        fun fromVocabForTest(
            vocab: List<Pair<String, Float>>,
            eosId: Int = 0,
            unkId: Int = 1,
            padId: Int = vocab.size - 1,
        ): UnigramTokenizer {
            val idToPiece = Array(vocab.size) { vocab[it].first }
            val pieceToId = HashMap<String, Int>(vocab.size * 2)
            val scores = FloatArray(vocab.size)
            var maxLen = 1
            for (i in vocab.indices) {
                val (p, s) = vocab[i]
                pieceToId[p] = i
                scores[i] = s
                if (p.length > maxLen) maxLen = p.length
            }
            return UnigramTokenizer(idToPiece, pieceToId, scores, maxLen, eosId, unkId, padId, padId)
        }
    }
}
