package app.limpio

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku

const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"

enum class ShizukuState { NO_INSTALADO, APAGADO, SIN_PERMISO, LISTO }

/** Conexión con Shizuku, que ejecuta [ShellService] con permisos de ADB. */
object Shell {
    private val mutex = Mutex()

    fun state(context: Context): ShizukuState = when {
        Shizuku.pingBinder() ->
            if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) ShizukuState.LISTO
            else ShizukuState.SIN_PERMISO
        isInstalled(context, SHIZUKU_PACKAGE) -> ShizukuState.APAGADO
        else -> ShizukuState.NO_INSTALADO
    }

    /** En segundo plano, Shizuku tarda un momento en conectarse con la app. */
    suspend fun await() {
        val ready = CompletableDeferred<Unit>()
        val listener = Shizuku.OnBinderReceivedListener { ready.complete(Unit) }
        Shizuku.addBinderReceivedListenerSticky(listener)
        withTimeoutOrNull(15_000) { ready.await() }
        Shizuku.removeBinderReceivedListener(listener)
    }

    suspend fun <T> use(context: Context, block: (IShellService) -> T): T = mutex.withLock {
        withContext(Dispatchers.IO) {
            val args = Shizuku.UserServiceArgs(ComponentName(context, ShellService::class.java))
                .daemon(false)
                .processNameSuffix("shell")
                .tag("shell")
                .version(7)
            val binder = CompletableDeferred<IBinder>()
            val connection = object : ServiceConnection {
                override fun onServiceConnected(name: ComponentName, service: IBinder) {
                    binder.complete(service)
                }

                override fun onServiceDisconnected(name: ComponentName) = Unit
            }
            Shizuku.bindUserService(args, connection)
            try {
                block(IShellService.Stub.asInterface(withTimeout(20_000) { binder.await() }))
            } finally {
                if (Shizuku.pingBinder()) Shizuku.unbindUserService(args, connection, true)
            }
        }
    }
}

fun isInstalled(context: Context, pkg: String) = try {
    context.packageManager.getPackageInfo(pkg, 0)
    true
} catch (_: PackageManager.NameNotFoundException) {
    false
}
