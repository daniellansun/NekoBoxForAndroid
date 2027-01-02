package io.nekohasekai.sagernet.bg

import android.os.Build
import android.os.SystemClock
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import androidx.annotation.MainThread
import io.nekohasekai.sagernet.SagerNet
import io.nekohasekai.sagernet.ktx.Logs
import io.nekohasekai.sagernet.utils.Commandline
import kotlinx.coroutines.*
import libcore.Libcore
import java.io.File
import java.io.IOException
import java.io.InputStream
import kotlin.concurrent.thread

class GuardedProcessPool(private val onFatal: suspend (IOException) -> Unit) : CoroutineScope {
    companion object {
        /**
         * When null, [Guard] reads the process pid by reflection, which is how
         * API 23 and older devices signal a running child. Tests set this so the
         * desktop JVM never touches `java.lang.ProcessManager`.
         */
        @Volatile
        internal var pidReader: ((Process) -> Int)? = null

        @Volatile
        internal var processImplClassName: String = "java.lang.ProcessManager\$ProcessImpl"

        @Volatile
        internal var processFactory: (List<String>, Map<String, String>) -> Process = { cmd, env ->
            ProcessBuilder(cmd).directory(SagerNet.application.noBackupFilesDir).apply {
                environment().putAll(env)
            }.start()
        }

        @Volatile
        internal var sigtermWaitMs: Long = 500L

        @Volatile
        internal var destroyWaitMs: Long = 1000L

        private fun resolvePidField(): java.lang.reflect.Field {
            return Class.forName(processImplClassName).getDeclaredField("pid")
                .apply { isAccessible = true }
        }
    }

    private inner class Guard(
        private val cmd: List<String>,
        private val env: Map<String, String>
    ) {
        private lateinit var process: Process

        private fun streamLogger(input: InputStream, logger: (String) -> Unit) = try {
            input.reader().useLines { lines -> lines.forEach(logger) }
        } catch (_: IOException) {
        }    // ignore

        fun start() {
            process = processFactory(cmd, env)
        }

        @DelicateCoroutinesApi
        suspend fun looper(onRestartCallback: (suspend () -> Unit)?) {
            var running = true
            var restarted = false
            val cmdName = File(cmd.first()).nameWithoutExtension
            var currentExit = CompletableDeferred<Int>()
            try {
                while (true) {
                    val proc = process
                    val exitDeferred = currentExit
                    thread(name = "stderr-$cmdName", isDaemon = true) {
                        streamLogger(proc.errorStream) { Libcore.nekoLogPrintln("[$cmdName] $it") }
                    }
                    thread(name = "stdout-$cmdName", isDaemon = true) {
                        streamLogger(proc.inputStream) { Libcore.nekoLogPrintln("[$cmdName] $it") }
                        // Daemon: a stuck reader must not keep the process alive after the guard scope is gone.
                        exitDeferred.complete(proc.waitFor())
                    }
                    val startTime = SystemClock.elapsedRealtime()
                    if (restarted) {
                        onRestartCallback?.invoke()
                    }
                    val exitCode = exitDeferred.await()
                    running = false
                    when {
                        SystemClock.elapsedRealtime() - startTime < 1000 -> throw IOException(
                            "$cmdName exits too fast (exit code: $exitCode)"
                        )

                        exitCode == 128 + OsConstants.SIGKILL -> Logs.w("$cmdName was killed")
                        else -> Logs.w(IOException("$cmdName unexpectedly exits with code $exitCode"))
                    }
                    Logs.i("restart process: ${Commandline.toString(cmd)} (last exit code: $exitCode)")
                    start()
                    currentExit = CompletableDeferred()
                    running = true
                    restarted = true
                }
            } catch (e: IOException) {
                Logs.w("error occurred. stop guard: ${Commandline.toString(cmd)}")
                GlobalScope.launch(Dispatchers.Main) { onFatal(e) }
            } finally {
                if (running) withContext(NonCancellable) {  // clean-up cannot be cancelled
                    if (Build.VERSION.SDK_INT < 24) {
                        try {
                            val signalPid = pidReader?.invoke(process)
                                ?: (resolvePidField().get(process) as Int)
                            Os.kill(signalPid, OsConstants.SIGTERM)
                        } catch (e: ErrnoException) {
                            if (e.errno != OsConstants.ESRCH) Logs.w(e)
                        } catch (e: ReflectiveOperationException) {
                            Logs.w(e)
                        }
                        if (withTimeoutOrNull(sigtermWaitMs) { currentExit.await() } != null) return@withContext
                    }
                    process.destroy()                       // kill the process
                    if (Build.VERSION.SDK_INT >= 26) {
                        if (withTimeoutOrNull(destroyWaitMs) { currentExit.await() } != null) return@withContext
                        process.destroyForcibly()           // Force to kill the process if it's still alive
                    }
                    currentExit.await()
                }                                           // otherwise process already exited, nothing to be done
            }
        }
    }

    override val coroutineContext = Dispatchers.Main.immediate + Job()
    var processCount = 0
        private set

    @MainThread
    fun start(
        cmd: List<String>,
        env: MutableMap<String, String> = mutableMapOf(),
        onRestartCallback: (suspend () -> Unit)? = null
    ) {
        Logs.i("start process: ${Commandline.toString(cmd)}")
        Guard(cmd, env).apply {
            start() // if start fails, IOException will be thrown directly
            launch { looper(onRestartCallback) }
        }
        processCount += 1
    }

    @MainThread
    fun close(scope: CoroutineScope) {
        cancel()
        coroutineContext[Job]!!.also { job -> scope.launch { job.cancelAndJoin() } }
    }
}
