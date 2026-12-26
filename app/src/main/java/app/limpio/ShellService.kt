package app.limpio

import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

/** Lo ejecuta Shizuku en un proceso aparte con permisos de ADB. */
class ShellService : IShellService.Stub() {

    override fun destroy() = exitProcess(0)

    // Se pide más espacio libre del que existe para que Android borre toda la caché.
    // El comando termina en 0 aunque no borre nada: el resultado se mide aparte.
    override fun trimCaches(): Int = run("pm", "trim-caches", "999999999999999", "internal").first

    override fun uninstall(pkg: String, user: Int): Int = run("pm", "uninstall", "--user", "$user", pkg).first

    override fun leftovers(root: String, installed: List<String>): String =
        listOf("data", "obb")
            .flatMap { leftoverFolders(File(root, "Android/$it"), installed.toSet()) }
            .joinToString("\n") { "${it.path}\t${it.folderSize()}" }

    override fun deleteLeftover(path: String): Boolean = isLeftoverPath(path) && File(path).deleteRecursively()

    override fun appFiles(root: String, pkg: String): String {
        require(isPackageName(pkg))
        return listAppFiles(File(root, "Android/data/$pkg")).encode()
    }

    override fun deleteAppFile(path: String): Boolean = isAppDataFile(path) && File(path).isFile && File(path).delete()

    // Android cierra Limpio al actualizarlo: setsid deja que el comando siga vivo para volver a abrirlo.
    override fun update(path: String, user: Int, reopen: Boolean): String {
        require(Regex("/storage/emulated/\\d+/Android/data/app\\.limpio/cache/limpio-[0-9.]+\\.apk").matches(path))
        val copy = "/data/local/tmp/limpio.apk"
        val log = File("/data/local/tmp/limpio.txt")
        val script = "cp $path $copy && pm install -r -i app.limpio --user $user $copy >$log 2>&1" +
            (if (reopen) " && am start --user $user -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n app.limpio/.MainActivity >/dev/null 2>&1" else "") +
            "; rm -f $copy"
        log.delete()
        val process = ProcessBuilder("setsid", "sh", "-c", script).start()
        if (!process.waitFor(45, TimeUnit.SECONDS)) return "tardó demasiado"
        return if (log.exists()) log.readText() else "no se pudo copiar"
    }

    override fun thermal(): String = run("dumpsys", "thermalservice").second

    private fun run(vararg command: String): Pair<Int, String> {
        val process = ProcessBuilder(*command).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().use { it.readText() }
        return process.waitFor() to output
    }
}
