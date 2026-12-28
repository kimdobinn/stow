package dev.stow.music.karaoke

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.providers.NNAPIFlags
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.DeadObjectException
import android.os.Process
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.security.MessageDigest
import java.util.EnumSet
import kotlin.coroutines.coroutineContext
import kotlin.math.log10
import kotlin.random.Random

/**
 * What takes the voice out: "Inst HQ 3", an MDX-Net model of the Ultimate Vocal Remover project, from
 * its own releases. The numbers are the ones UVR itself uses for it (its model_data.json, found by the
 * file's checksum); other places list other sizes for some of these files, and those sound clearly worse.
 */
object Remover {
    /** Points in each Fourier transform, how many of the frequencies the model looks at, and what its answer is turned up by. */
    const val POINTS = 6144
    const val BINS = 3072
    const val GAIN = 1.022f
    const val BYTES = 66_759_214L
    private const val FILE = "UVR-MDX-NET-Inst_HQ_3.onnx"
    private const val SHA_256 = "317554b07fe1ea5279a77f2b1520a41ea4b93432560c4ffd08792c30fddf9adc"
    private const val URL_FROM = "https://github.com/TRvlvr/model_repo/releases/download/all_public_uvr_models/$FILE"

    fun file(context: Context) = File(context.filesDir, "models/$FILE")
    fun isHere(context: Context) = file(context).length() == BYTES

    /** Downloads the model; it only gets its name once it's whole and the right file. */
    suspend fun download(context: Context, report: (Float) -> Unit) = withContext(Dispatchers.IO) {
        val file = file(context)
        file.parentFile?.mkdirs()
        val part = File(file.path + ".part")
        val connection = URL(URL_FROM).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            if (connection.responseCode != 200) throw IOException("The model's page answered ${connection.responseCode}")
            val digest = MessageDigest.getInstance("SHA-256")
            var at = 0L
            connection.inputStream.use { input ->
                part.outputStream().use { output ->
                    val buffer = ByteArray(128 * 1024)
                    while (true) {
                        coroutineContext.ensureActive()
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n); digest.update(buffer, 0, n)
                        at += n
                        report(at.toFloat() / BYTES)
                    }
                }
            }
            if (digest.digest().joinToString("") { "%02x".format(it) } != SHA_256) throw IOException("The model didn't download right")
            if (!part.renameTo(file)) throw IOException("Couldn't keep the model")
        } finally {
            connection.disconnect()
            part.delete()
        }
    }
}

/** The ways ONNX Runtime can run the model; which is fastest depends on the phone. (XNNPACK was no faster anywhere, and kept 2 GB.) */
enum class Way { CPU_4, CPU_6, NNAPI }

/** The model, ready to run. */
private class Runner(file: File, way: Way) : Net {
    private val environment = OrtEnvironment.getEnvironment()
    private val session: OrtSession
    private val size = Separator.CHANNELS * Remover.BINS * Separator.TIMES
    override val input: FloatBuffer = Separator.buffer(size)
    override val output: FloatBuffer = Separator.buffer(size)
    private val inputs: Map<String, OnnxTensor>
    private val outputs: Map<String, OnnxTensor>

    init {
        session = OrtSession.SessionOptions().use { options ->
            // The emulator on an M4 Mac says it has SME2 and then can't run it (illegal instruction).
            if (Build.HARDWARE == "ranchu") options.addConfigEntry("mlas.disable_kleidiai", "1")
            // Planned ahead, the memory for a run is about twice as much, and it's no faster.
            options.setMemoryPatternOptimization(false)
            options.setIntraOpNumThreads(if (way == Way.CPU_6) 6 else 4)
            if (way == Way.NNAPI) options.addNnapi(EnumSet.of(NNAPIFlags.USE_FP16, NNAPIFlags.CPU_DISABLED))
            environment.createSession(file.path, options)
        }
        val shape = longArrayOf(1, Separator.CHANNELS.toLong(), Remover.BINS.toLong(), Separator.TIMES.toLong())
        inputs = mapOf(session.inputNames.first() to OnnxTensor.createTensor(environment, input, shape))
        outputs = mapOf(session.outputNames.first() to OnnxTensor.createTensor(environment, output, shape))
    }

    override fun run() { session.run(inputs, outputs).close() }

    override fun close() {
        inputs.values.forEach { it.close() }
        outputs.values.forEach { it.close() }
        session.close()
    }
}

/**
 * Runs the model in a process of its own, ":remover": it needs about 1.4 GB while it works, and if the
 * phone hasn't got that, or a chip's driver crashes, the music goes on. The process ends right after.
 * A provider, as it can be asked and waited for in one line.
 */
class RemoverProcess : ContentProvider() {
    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        if (method == END) Process.killProcess(Process.myPid())
        val model = Remover.file(context!!)
        val way = Way.valueOf(arg!!)
        val from = File(extras!!.getString(FROM)!!); val to = File(extras.getString(TO)!!)
        return Bundle().apply {
            try {
                if (method == TIME) putDouble(SECONDS, time(model, way, to)) else separate(model, way, from, to)
            } catch (e: Throwable) {
                Log.w("StowMusic", "$method, $way", e)
                putString(PROBLEM, e.message?.lineSequence()?.first()?.take(160) ?: e.javaClass.simpleName)
            }
        }
    }

    /** Each part can be read from the file as soon as it's done. */
    private fun separate(model: File, way: Way, from: File, to: File) = Runner(model, way).use { net ->
        PcmWriter(to).use { writer ->
            Separator().separate(PcmFile(from), net) { left, right, count -> writer.write(left, right, count); writer.flush(); true }
        }
    }

    /** Seconds a piece takes. The first way, the plain processor, leaves its answer in `right` for the others to be compared with. */
    private fun time(model: File, way: Way, right: File): Double = Runner(model, way).use { net ->
        val random = Random(7)
        for (i in 0 until net.input.capacity()) net.input.put(i, (random.nextFloat() - 0.5f) * 8)
        // The first run also sets things up.
        net.run()
        val began = System.nanoTime(); net.run(); val seconds = (System.nanoTime() - began) / 1e9
        val answer = FloatArray(net.output.capacity()) { net.output.get(it) }
        if (way == Way.entries.first()) {
            right.writeBytes(ByteBuffer.allocate(answer.size * 4).order(ByteOrder.nativeOrder()).also { it.asFloatBuffer().put(answer) }.array())
        } else {
            val known = FloatArray(answer.size).also { ByteBuffer.wrap(right.readBytes()).order(ByteOrder.nativeOrder()).asFloatBuffer().get(it) }
            check(decibels(answer, known) < CLOSE_ENOUGH) { "gives a different answer" }
        }
        seconds
    }

    override fun onCreate() = true
    override fun query(uri: Uri, projection: Array<String>?, selection: String?, args: Array<String>?, sort: String?) = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, args: Array<String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<String>?) = 0

    /** The process ended by itself: out of memory, or a crash. */
    class Died : IOException("the process ended")

    companion object {
        private const val TIME = "time"
        private const val SEPARATE = "separate"
        private const val END = "end"
        private const val FROM = "from"
        private const val TO = "to"
        private const val SECONDS = "seconds"
        private const val PROBLEM = "problem"
        /** How far another way's answer may be from the plain processor's (dB; -30 is a thirtieth). */
        private const val CLOSE_ENOUGH = -30.0

        /** `from` without its voice, to `to`, which grows as it's done. Stopping the coroutine stops the process. */
        suspend fun separate(context: Context, way: Way, from: File, to: File) {
            val answer = ask(context, SEPARATE, way, from, to) ?: throw Died()
            answer.getString(PROBLEM)?.let { throw IOException(it) }
        }

        /** The fastest way on this phone, tried once (half a minute at most). */
        suspend fun fastest(context: Context, scratch: File, report: (Float) -> Unit): Way {
            val times = Way.entries.mapIndexed { i, way ->
                report(i.toFloat() / Way.entries.size)
                val answer = ask(context, TIME, way, scratch, scratch)
                val seconds = answer?.takeIf { it.containsKey(SECONDS) }?.getDouble(SECONDS)
                Log.i("StowMusic", "karaoke, $way: ${seconds ?: answer?.getString(PROBLEM) ?: "crashed"}")
                way to seconds
            }
            scratch.delete()
            return times.filter { it.second != null }.minByOrNull { it.second!! }?.first ?: throw Died()
        }

        /** Null when the process died. */
        private suspend fun ask(context: Context, method: String, way: Way, from: File, to: File): Bundle? = coroutineScope {
            val client = context.contentResolver.acquireUnstableContentProviderClient(context.packageName + ".remover") ?: return@coroutineScope null
            val answer = async(Dispatchers.IO) {
                try { client.call(method, way.name, Bundle().apply { putString(FROM, from.path); putString(TO, to.path) }) } catch (_: DeadObjectException) { null }
            }
            try { answer.await() } finally {
                withContext(NonCancellable + Dispatchers.IO) {
                    // The process ends without an answer, also in the middle of its work.
                    runCatching { client.call(END, null, null) }
                    client.close()
                    // Asked again at once, Android may still answer with the one that's ending.
                    delay(300)
                }
            }
        }

        /** How big the difference between two answers is next to the second. */
        fun decibels(a: FloatArray, b: FloatArray): Double {
            var off = 0.0; var all = 0.0
            for (i in a.indices) { val d = (a[i] - b[i]).toDouble(); off += d * d; all += b[i].toDouble() * b[i] }
            return if (off.isNaN()) Double.POSITIVE_INFINITY else 10 * log10(maxOf(off, 1e-20) / maxOf(all, 1e-20))
        }
    }
}
