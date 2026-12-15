package com.music.bitchord.playback.smart

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.util.Base64
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min

class WhisperTracker(
    private val encoderPath: () -> String,
    private val decoderPath: () -> String,
    private val tokensPath: () -> String,
    private val inferenceThreads: () -> Int,
) {
    @Volatile private var encoder: OrtSession? = null
    @Volatile private var decoder: OrtSession? = null
    @Volatile private var encoderThreads = 0
    @Volatile private var decoderThreads = 0
    @Volatile private var tokenTable: Array<ByteArray?>? = null
    private val lock = Any()

    fun spans(samples: FloatArray, rate: Double, windowSeconds: Double): List<LoopMix.Span>? {
        if (samples.isEmpty() || windowSeconds <= 0 || !WhisperSpectrogram.available) return null
        val started = System.currentTimeMillis()
        return runCatching {
            val mono = (if (abs(rate - WhisperSpectrogram.sampleRate) > 1.0) {
                MelSpectrogram.resample(samples, rate, WhisperSpectrogram.sampleRate.toDouble())
            } else {
                samples
            }) ?: return null
            val mel = WhisperSpectrogram.compute(mono, WhisperSpectrogram.sampleRate.toDouble()) ?: return null
            val encoderSession = encoderSession() ?: return null
            val decoderSession = decoderSession() ?: return null
            val tokens = tokens() ?: return null
            val environment = OrtEnvironment.getEnvironment()
            val melTensor = OnnxTensor.createTensor(
                environment,
                FloatBuffer.wrap(mel.values),
                longArrayOf(1, mel.mels.toLong(), mel.frames.toLong()),
            )
            val cross = try {
                encoderSession.run(mapOf(encoderSession.inputNames.first() to melTensor)).use { outputs ->
                    val k = outputs.get("n_layer_cross_k").orElse(null) as? OnnxTensor ?: return null
                    val v = outputs.get("n_layer_cross_v").orElse(null) as? OnnxTensor ?: return null
                    val count = k.floatBuffer.remaining()
                    if (count <= 0 || v.floatBuffer.remaining() != count) return null
                    val frames = count / (LAYERS * STATE)
                    if (frames <= 0) return null
                    val kBuffer = direct(count)
                    val vBuffer = direct(count)
                    fill(kBuffer, k.floatBuffer)
                    fill(vBuffer, v.floatBuffer)
                    Cross(kBuffer, vBuffer, frames)
                }
            } finally {
                melTensor.close()
            }
            val kTensor = OnnxTensor.createTensor(
                environment,
                cross.k.asFloatBuffer(),
                longArrayOf(LAYERS.toLong(), 1, cross.frames.toLong(), STATE.toLong()),
            )
            val vTensor = OnnxTensor.createTensor(
                environment,
                cross.v.asFloatBuffer(),
                longArrayOf(LAYERS.toLong(), 1, cross.frames.toLong(), STATE.toLong()),
            )
            try {
                decode(decoderSession, tokens, kTensor, vTensor, windowSeconds)
            } finally {
                kTensor.close()
                vTensor.close()
            }.also {
                AnalysisLog.warn(
                    "whisper ${"%.1f".format(windowSeconds)}s -> ${it.size} phrases in " +
                        "${System.currentTimeMillis() - started}ms",
                )
            }
        }.onFailure { AnalysisLog.warn("Whisper inference failed", it) }.getOrNull()
    }

    private fun decode(
        session: OrtSession,
        tokens: Array<ByteArray?>,
        crossK: OnnxTensor,
        crossV: OnnxTensor,
        windowSeconds: Double,
    ): List<LoopMix.Span> {
        val environment = OrtEnvironment.getEnvironment()
        val selfK = direct(CACHE_COUNT)
        val selfV = direct(CACHE_COUNT)
        var processed = 0

        fun step(
            token: Int,
            from: Int = 0,
            until: Int = VOCAB,
            mask: ((FloatArray) -> Unit)? = null,
        ): Int {
            val next = runDecoder(
                environment, session, token, processed, selfK, selfV, crossK, crossV, from, until, mask,
            )
            processed += 1
            return next
        }

        val language = step(SOT, LANGUAGE_START, LANGUAGE_END + 1)
        step(language)
        val sampled = ArrayList<Int>(MAX_TOKENS)
        var token = step(TRANSCRIBE, mask = ::applyInitialRules)
        sampled += token

        val spans = ArrayList<LoopMix.Span>()
        var openStart: Double? = null
        var pendingStart = 0.0
        val bytes = ByteArrayOutputStream()

        fun close(end: Double) {
            val start = openStart ?: return
            val text = runCatching { bytes.toString(Charsets.UTF_8.name()) }.getOrDefault("")
            val spoken = text.any { it.isLetterOrDigit() }
            if (spoken && end - start >= MIN_SPEECH_SEC) {
                val from = max(0.0, start)
                val to = min(windowSeconds, end)
                if (to - from >= MIN_SPEECH_SEC) spans += LoopMix.Span(from, to)
            }
            bytes.reset()
            openStart = null
        }

        var generated = 0
        while (generated < MAX_TOKENS) {
            when {
                token == EOT -> break
                token == NO_SPEECH && generated == 0 -> return emptyList()
                token in TIMESTAMP_START..TIMESTAMP_END -> {
                    val time = (token - TIMESTAMP_START) * 0.02
                    close(time)
                    pendingStart = time
                    if (generated > 0 && time >= windowSeconds - 0.05) break
                }
                token in 0 until TEXT_VOCAB -> {
                    if (openStart == null) openStart = pendingStart
                    tokens[token]?.let { bytes.write(it) }
                }
                else -> Unit
            }
            val next = step(token, mask = { applyTimestampRules(it, sampled) })
            sampled += next
            token = next
            generated += 1
        }
        close(windowSeconds)
        return merge(spans)
    }

    private fun runDecoder(
        environment: OrtEnvironment,
        session: OrtSession,
        token: Int,
        offset: Int,
        selfK: ByteBuffer,
        selfV: ByteBuffer,
        crossK: OnnxTensor,
        crossV: OnnxTensor,
        from: Int,
        until: Int,
        mask: ((FloatArray) -> Unit)? = null,
    ): Int {
        val tokenTensor = OnnxTensor.createTensor(environment, LongBuffer.wrap(longArrayOf(token.toLong())), longArrayOf(1, 1))
        val offsetTensor = OnnxTensor.createTensor(environment, LongBuffer.wrap(longArrayOf(offset.toLong())), longArrayOf(1))
        val selfKTensor = OnnxTensor.createTensor(environment, selfK.asFloatBuffer(), CACHE_SHAPE)
        val selfVTensor = OnnxTensor.createTensor(environment, selfV.asFloatBuffer(), CACHE_SHAPE)
        try {
            val inputs = mapOf(
                "tokens" to tokenTensor,
                "in_n_layer_self_k_cache" to selfKTensor,
                "in_n_layer_self_v_cache" to selfVTensor,
                "n_layer_cross_k" to crossK,
                "n_layer_cross_v" to crossV,
                "offset" to offsetTensor,
            )
            session.run(inputs).use { outputs ->
                val logits = outputs.get("logits").orElse(null) as? OnnxTensor
                    ?: return 0
                val next = if (mask == null) argmax(logits, from, until) else argmaxMasked(logits, mask)
                (outputs.get("out_n_layer_self_k_cache").orElse(null) as? OnnxTensor)?.let {
                    fill(selfK, it.floatBuffer)
                }
                (outputs.get("out_n_layer_self_v_cache").orElse(null) as? OnnxTensor)?.let {
                    fill(selfV, it.floatBuffer)
                }
                return next
            }
        } finally {
            tokenTensor.close()
            offsetTensor.close()
            selfKTensor.close()
            selfVTensor.close()
        }
    }

    private fun argmax(tensor: OnnxTensor, from: Int, until: Int): Int {
        val logits = tensor.floatBuffer
        val base = logits.remaining() - VOCAB
        var best = from
        var bestValue = Float.NEGATIVE_INFINITY
        for (index in from until until) {
            val value = logits.get(base + index)
            if (value > bestValue) {
                bestValue = value
                best = index
            }
        }
        return best
    }

    private fun argmaxMasked(tensor: OnnxTensor, mask: (FloatArray) -> Unit): Int {
        val values = FloatArray(VOCAB)
        val source = tensor.floatBuffer
        val base = source.remaining() - VOCAB
        val duplicate = source.duplicate()
        for (index in 0 until VOCAB) values[index] = duplicate.get(base + index)
        mask(values)
        var best = 0
        var bestValue = Float.NEGATIVE_INFINITY
        for (index in 0 until VOCAB) {
            val value = values[index]
            if (value > bestValue) {
                bestValue = value
                best = index
            }
        }
        return best
    }

    private fun applyInitialRules(logits: FloatArray) {
        suppressSpecials(logits)
        logits[EOT] = Float.NEGATIVE_INFINITY
        logits[BLANK] = Float.NEGATIVE_INFINITY
        for (id in 0 until TIMESTAMP_START) logits[id] = Float.NEGATIVE_INFINITY
        for (id in INITIAL_TIMESTAMP_LIMIT + 1..TIMESTAMP_END) logits[id] = Float.NEGATIVE_INFINITY
    }

    private fun applyTimestampRules(logits: FloatArray, sampled: List<Int>) {
        suppressSpecials(logits)
        val last = sampled.lastOrNull()
        val lastIsTimestamp = last != null && last >= TIMESTAMP_START
        val penultimateIsTimestamp = sampled.size < 2 || sampled[sampled.size - 2] >= TIMESTAMP_START
        if (lastIsTimestamp) {
            if (penultimateIsTimestamp) {
                for (id in TIMESTAMP_START..TIMESTAMP_END) logits[id] = Float.NEGATIVE_INFINITY
            } else {
                for (id in 0 until EOT) logits[id] = Float.NEGATIVE_INFINITY
            }
        }
        val lastTimestamp = sampled.lastOrNull { it in TIMESTAMP_START..TIMESTAMP_END }
        if (lastTimestamp != null) {
            val limit = if (lastIsTimestamp && !penultimateIsTimestamp) lastTimestamp else lastTimestamp + 1
            val end = min(limit, TIMESTAMP_END + 1)
            for (id in TIMESTAMP_START until end) logits[id] = Float.NEGATIVE_INFINITY
        }

        var maxText = Float.NEGATIVE_INFINITY
        for (id in 0 until TIMESTAMP_START) maxText = max(maxText, logits[id])
        var maxTimestamp = Float.NEGATIVE_INFINITY
        for (id in TIMESTAMP_START..TIMESTAMP_END) maxTimestamp = max(maxTimestamp, logits[id])
        if (maxTimestamp != Float.NEGATIVE_INFINITY) {
            var sum = 0.0
            for (id in TIMESTAMP_START..TIMESTAMP_END) {
                sum += exp((logits[id] - maxTimestamp).toDouble())
            }
            val timestampMass = maxTimestamp + ln(sum).toFloat()
            if (timestampMass > maxText) {
                for (id in 0 until TIMESTAMP_START) logits[id] = Float.NEGATIVE_INFINITY
            }
        }
    }

    private fun suppressSpecials(logits: FloatArray) {
        for (id in NON_SPEECH_TOKENS) logits[id] = Float.NEGATIVE_INFINITY
        for (id in LANGUAGE_START..LANGUAGE_END) logits[id] = Float.NEGATIVE_INFINITY
        logits[TRANSLATE] = Float.NEGATIVE_INFINITY
        logits[TRANSCRIBE] = Float.NEGATIVE_INFINITY
        logits[SOT] = Float.NEGATIVE_INFINITY
        logits[SOT_LM] = Float.NEGATIVE_INFINITY
        logits[SOT_PREV] = Float.NEGATIVE_INFINITY
        logits[NO_SPEECH] = Float.NEGATIVE_INFINITY
        logits[NO_TIMESTAMPS] = Float.NEGATIVE_INFINITY
    }

    private fun merge(spans: List<LoopMix.Span>): List<LoopMix.Span> {
        if (spans.size <= 1) return spans
        val sorted = spans.sortedBy { it.start }
        val merged = ArrayList<LoopMix.Span>()
        var current = sorted.first()
        for (next in sorted.drop(1)) {
            if (next.start <= current.end + MERGE_GAP_SEC) {
                current = LoopMix.Span(current.start, max(current.end, next.end))
            } else {
                merged += current
                current = next
            }
        }
        merged += current
        return merged
    }

    private fun tokens(): Array<ByteArray?>? {
        tokenTable?.let { return it }
        synchronized(lock) {
            tokenTable?.let { return it }
            return runCatching {
                val table = arrayOfNulls<ByteArray>(TEXT_VOCAB)
                File(tokensPath()).useLines { lines ->
                    for (line in lines) {
                        val split = line.indexOf(' ')
                        if (split <= 0) continue
                        val id = line.substring(split + 1).trim().toIntOrNull() ?: continue
                        if (id !in 0 until TEXT_VOCAB) continue
                        table[id] = Base64.getDecoder().decode(line.substring(0, split))
                    }
                }
                table
            }.onFailure { AnalysisLog.warn("Whisper token table unavailable", it) }.getOrNull()
                ?.also { tokenTable = it }
        }
    }

    private fun encoderSession(): OrtSession? {
        val threads = inferenceThreads()
        encoder?.takeIf { encoderThreads == threads }?.let { return it }
        synchronized(lock) {
            encoder?.takeIf { encoderThreads == threads }?.let { return it }
            runCatching { encoder?.close() }
            encoder = null
            return runCatching { open(encoderPath(), threads, OrtSession.SessionOptions.OptLevel.ALL_OPT) }
                .recoverCatching { open(encoderPath(), threads, OrtSession.SessionOptions.OptLevel.BASIC_OPT) }
                .onFailure { AnalysisLog.warn("Whisper encoder unavailable", it) }
                .getOrNull()?.also {
                encoder = it
                encoderThreads = threads
            }
        }
    }

    private fun decoderSession(): OrtSession? {
        val threads = inferenceThreads()
        decoder?.takeIf { decoderThreads == threads }?.let { return it }
        synchronized(lock) {
            decoder?.takeIf { decoderThreads == threads }?.let { return it }
            runCatching { decoder?.close() }
            decoder = null
            return runCatching { open(decoderPath(), threads, OrtSession.SessionOptions.OptLevel.ALL_OPT) }
                .recoverCatching { open(decoderPath(), threads, OrtSession.SessionOptions.OptLevel.BASIC_OPT) }
                .onFailure { AnalysisLog.warn("Whisper decoder unavailable", it) }
                .getOrNull()?.also {
                decoder = it
                decoderThreads = threads
            }
        }
    }

    private fun open(path: String, threads: Int, level: OrtSession.SessionOptions.OptLevel): OrtSession {
        val options = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(threads)
            setOptimizationLevel(level)
            setCPUArenaAllocator(false)
            setMemoryPatternOptimization(false)
        }
        return OrtEnvironment.getEnvironment().createSession(File(path).absolutePath, options)
    }

    private fun direct(count: Int): ByteBuffer =
        ByteBuffer.allocateDirect(count * Float.SIZE_BYTES).order(ByteOrder.nativeOrder())

    private fun fill(target: ByteBuffer, source: FloatBuffer) {
        val view = target.asFloatBuffer()
        view.clear()
        view.put(source.duplicate())
    }

    fun release() {
        synchronized(lock) {
            runCatching { encoder?.close() }
            runCatching { decoder?.close() }
            encoder = null
            decoder = null
            encoderThreads = 0
            decoderThreads = 0
            tokenTable = null
        }
    }

    private class Cross(val k: ByteBuffer, val v: ByteBuffer, val frames: Int)

    companion object {
        const val ENCODER_ASSET = "whisper_tiny-encoder.int8.onnx"
        const val DECODER_ASSET = "whisper_tiny-decoder.int8.onnx"
        const val TOKENS_ASSET = "whisper_tiny-tokens.txt"

        private const val LAYERS = 4
        private const val STATE = 384
        private const val CACHE_LENGTH = 448
        private const val CACHE_COUNT = LAYERS * CACHE_LENGTH * STATE
        private val CACHE_SHAPE = longArrayOf(LAYERS.toLong(), 1, CACHE_LENGTH.toLong(), STATE.toLong())
        private const val VOCAB = 51_865
        private const val TEXT_VOCAB = 50_257
        private const val EOT = 50_257
        private const val SOT = 50_258
        private const val LANGUAGE_START = 50_259
        private const val LANGUAGE_END = 50_357
        private const val TRANSLATE = 50_358
        private const val TRANSCRIBE = 50_359
        private const val SOT_LM = 50_360
        private const val SOT_PREV = 50_361
        private const val NO_SPEECH = 50_362
        private const val NO_TIMESTAMPS = 50_363
        private const val TIMESTAMP_START = 50_364
        private const val TIMESTAMP_END = 51_864
        private const val INITIAL_TIMESTAMP_LIMIT = TIMESTAMP_START + 50
        private const val BLANK = 220
        private const val MAX_TOKENS = 64
        private val NON_SPEECH_TOKENS = intArrayOf(
            1, 2, 7, 8, 9, 10, 14, 25, 26, 27, 28, 29, 31, 58, 59, 60, 61, 62, 63,
            90, 91, 92, 93, 359, 503, 522, 542, 873, 893, 902, 918, 922, 931, 1350,
            1853, 1982, 2460, 2627, 3246, 3253, 3268, 3536, 3846, 3961, 4183, 4667,
            6585, 6647, 7273, 9061, 9383, 10428, 10929, 11938, 12033, 12331, 12562,
            13793, 14157, 14635, 15265, 15618, 16553, 16604, 18362, 18956, 20075,
            21675, 22520, 26130, 26161, 26435, 28279, 29464, 31650, 32302, 32470,
            36865, 42863, 47425, 49870, 50254,
        )
        private const val MIN_SPEECH_SEC = 0.12
        private const val MERGE_GAP_SEC = 0.12
    }
}
