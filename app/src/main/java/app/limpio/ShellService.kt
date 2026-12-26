package app.limpio

import java.io.File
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

    override fun thermal(): String = run("dumpsys", "thermalservice").second

    private fun run(vararg command: String): Pair<Int, String> {
        val process = ProcessBuilder(*command).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().use { it.readText() }
        return process.waitFor() to output
    }
}
