package com.yoshi0311.cooler.data

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.util.Log
import androidx.room.Entity
import com.yoshi0311.cooler.data.net.filesOf
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.nio.LongBuffer
import java.text.Normalizer
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.sqrt

/** 메시지 한 통의 뜻 벡터. tag 는 만든 모델(파일 크기) — 모델을 바꾸면 다시 만든다 */
@Entity(tableName = "vecs", primaryKeys = ["box", "key"])
class VecEntity(val box: String, val key: Long, val tag: Long, val v: ByteArray)

/**
 * multilingual-e5-small 의 토크나이저(SentencePiece Unigram)를 그대로 옮긴 것.
 * [lines] 는 vocab.txt — n 번째 줄이 번호 n 인 토큰, "토큰<탭>점수" (tools/rag_model.py 가 만든다)
 */
class Tokenizer(lines: Sequence<String>) {
    private val ids = HashMap<String, Int>(1 shl 19)
    private val scores: FloatArray
    private val unkScore: Float
    private var maxLen = 1

    init {
        val sc = ArrayList<Float>(260_000)
        lines.forEachIndexed { i, ln ->
            val t = ln.lastIndexOf('\t')
            val tok = ln.substring(0, t)
            sc.add(ln.substring(t + 1).toFloat())
            if (i > UNK) {                              // <s> 같은 특수 토큰은 글에서 찾지 않는다
                ids[tok] = i
                if (tok.length > maxLen) maxLen = tok.length
            }
        }
        scores = sc.toFloatArray()
        unkScore = scores.min() - 10f                   // 모르는 글자의 벌점(SentencePiece 와 같다)
    }

    /** <s> … </s> 를 붙인 토큰 번호. [max] 를 넘으면 뒤를 자른다 */
    fun encode(text: String, max: Int): LongArray {
        val out = ArrayList<Long>()
        for (w in Normalizer.normalize(text, Normalizer.Form.NFKC).split(SPACE)) {
            if (out.size >= max - 2) break
            if (w.isNotEmpty()) word("▁$w", out)
        }
        return longArrayOf(BOS) + out.take(max - 2) + EOS
    }

    /** 낱말 하나를 점수 합이 가장 큰 조각들로 가른다(Viterbi) */
    private fun word(w: String, out: MutableList<Long>) {
        val n = w.length
        val best = FloatArray(n + 1) { Float.NEGATIVE_INFINITY }
        val from = IntArray(n + 1)
        val tok = IntArray(n + 1)
        best[0] = 0f
        for (s in 0 until n) {
            for (e in s + 1..minOf(n, s + maxLen)) {
                val id = ids[w.substring(s, e)]
                val sc = best[s] + (if (id != null) scores[id] else if (e == s + 1) unkScore else continue)
                if (sc > best[e]) { best[e] = sc; from[e] = s; tok[e] = id ?: UNK }
            }
        }
        val rev = ArrayList<Int>()
        var e = n
        while (e > 0) { rev.add(tok[e]); e = from[e] }
        var last = -1
        for (i in rev.indices.reversed()) {
            if (rev[i] != UNK || last != UNK) out.add(rev[i].toLong())      // 이어진 모르는 글자는 하나로
            last = rev[i]
        }
    }

    private companion object {
        const val BOS = 0L
        const val EOS = 2L
        const val UNK = 3
        val SPACE = Regex("\\s+")       // (?U) 는 안드로이드 정규식에 없다. NFKC 를 거치면 유니코드 공백은 거의 보통 공백이 된다
    }
}

/**
 * 뜻으로 찾기: 메시지를 폰 안에서 벡터로 바꿔 두고, 묻는 말과 가까운 것을 찾는다(본문이 밖으로 나가지 않는다).
 * 모델(model.onnx)과 vocab.txt 는 APK 에 없다 — `tools/rag_model.py push` 로 앱 폴더(files/rag/)에 넣는다.
 * ponytail: adb(run-as)로 넣으므로 디버그 판에서만 된다. 배포판에는 앱 안에서 파일을 고르거나 내려받는 길을 만든다.
 * 첨부는 이름만 넣는다(내용은 찾지 않는다).
 * ponytail: 한 통에 벡터 하나, 앞 256토큰만 — 긴 글의 뒷부분은 못 찾는다. 모자라면 글을 나눠 여러 벡터로.
 * 모델은 올리면 250MB 쯤 먹는다 — 1분 동안 쓰지 않으면 내린다(다음에 쓸 때 1초쯤 더 걸린다).
 */
@Singleton
class Rag @Inject constructor(@ApplicationContext ctx: Context, private val dao: MessageDao) {
    private val dir = File(ctx.filesDir, "rag")
    private val model = File(dir, "model.onnx")
    private val vocab = File(dir, "vocab.txt")
    private val one = Dispatchers.Default.limitedParallelism(1)     // 모델은 한 번에 하나만 돈다
    private val scope = CoroutineScope(SupervisorJob() + one)
    private val busy = Mutex()
    private var tok: Tokenizer? = null
    private var session: OrtSession? = null
    private var idle: Job? = null

    val ready: Boolean get() = model.exists() && vocab.exists()
    private val tag: Long get() = model.length()

    private val _left = MutableStateFlow(0)
    /** 아직 벡터로 못 바꾼 통 수 */
    val left: StateFlow<Int> = _left

    init {
        scope.launch { dao.count().collect { index() } }        // 메시지가 늘 때마다
    }

    /** 밀린 것을 바꾼다(이미 돌고 있으면 그냥 둔다) */
    fun kick() { scope.launch { index() } }

    private suspend fun index() {
        if (!ready || !busy.tryLock()) return
        try {
            while (true) {
                _left.value = dao.unindexedCount(tag)
                val batch = dao.unindexed(tag, 8)
                if (batch.isEmpty()) break
                for (m in batch) dao.putVec(VecEntity(m.box, m.key, tag, bytes(embed(passage(m)))))
            }
        } catch (e: Throwable) {
            // 모델이 깨졌거나 메모리가 모자람 — 다음 기회에 다시
            Log.w("Rag", "index", e)
        } finally {
            busy.unlock()
        }
    }

    /** 묻는 말과 뜻이 가까운 쪽지 번호, 가까운 것부터 */
    suspend fun search(box: String, q: String): List<Long> = withContext(one) {
        if (!ready) return@withContext emptyList()
        val qv = embed("query: $q")
        dao.vecs(box, tag).map { it.key to dot(qv, floats(it.v)) }.sortedByDescending { it.second }.take(TOP).map { it.first }
    }

    private fun embed(text: String): FloatArray {
        idle?.cancel()
        idle = scope.launch { delay(IDLE_MS); session?.close(); session = null; tok = null }
        val env = OrtEnvironment.getEnvironment()
        val s = session ?: env.createSession(model.path, OrtSession.SessionOptions()).also { session = it }
        val t = tok ?: vocab.useLines { Tokenizer(it) }.also { tok = it }
        val ids = t.encode(text, MAX_TOKENS)
        val shape = longArrayOf(1, ids.size.toLong())
        val feeds = mapOf("input_ids" to ids, "attention_mask" to LongArray(ids.size) { 1 }, "token_type_ids" to LongArray(ids.size))
            .filterKeys { it in s.inputNames }.mapValues { OnnxTensor.createTensor(env, LongBuffer.wrap(it.value), shape) }
        try {
            s.run(feeds).use { r ->
                @Suppress("UNCHECKED_CAST")
                val h = (r[0].value as Array<Array<FloatArray>>)[0]      // 토큰마다 한 줄 → 평균 내고 길이를 1로
                val v = FloatArray(h[0].size)
                for (row in h) for (i in v.indices) v[i] += row[i]
                val len = sqrt(dot(v, v))
                for (i in v.indices) v[i] /= len
                return v
            }
        } finally {
            feeds.values.forEach { it.close() }
        }
    }

    companion object {
        const val MAX_TOKENS = 256      // tools/rag_model.py 와 같아야 한다
        const val TOP = 20
        const val IDLE_MS = 60_000L

        /** 벡터로 바꿀 글: 제목·사람·첨부 이름·본문 */
        fun passage(m: MessageEntity): String =
            "passage: " + listOf(m.title, nameOf(m.sender), filesOf(m.filesJson).joinToString(" ") { it.name }, m.text).joinToString("\n")

        fun dot(a: FloatArray, b: FloatArray): Float { var s = 0f; for (i in a.indices) s += a[i] * b[i]; return s }
        fun bytes(v: FloatArray): ByteArray = ByteBuffer.allocate(v.size * 4).apply { asFloatBuffer().put(v) }.array()
        fun floats(b: ByteArray): FloatArray = FloatArray(b.size / 4).also { ByteBuffer.wrap(b).asFloatBuffer().get(it) }
    }
}
