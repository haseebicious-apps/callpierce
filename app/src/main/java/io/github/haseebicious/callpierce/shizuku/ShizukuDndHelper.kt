package io.github.haseebicious.callpierce.shizuku

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import io.github.haseebicious.callpierce.BuildConfig
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku

enum class ShizukuStatus {
    NOT_RUNNING_OR_NOT_INSTALLED,
    PERMISSION_REQUIRED,
    READY,
}

/**
 * Strictly optional Shizuku helper. Every Shizuku API call is wrapped so devices without
 * Shizuku / kirizuku installed never throw or crash.
 */
object ShizukuDndHelper {

    const val REQUEST_CODE_SHIZUKU = 9104

    fun getStatus(): ShizukuStatus {
        val binderAlive = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        if (!binderAlive) return ShizukuStatus.NOT_RUNNING_OR_NOT_INSTALLED

        val granted = runCatching {
            if (Shizuku.isPreV11()) {
                false
            } else {
                Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
            }
        }.getOrDefault(false)

        return if (granted) ShizukuStatus.READY else ShizukuStatus.PERMISSION_REQUIRED
    }

    fun requestPermission(): Boolean {
        return runCatching {
            if (Shizuku.pingBinder() && !Shizuku.isPreV11()) {
                Shizuku.requestPermission(REQUEST_CODE_SHIZUKU)
                true
            } else {
                false
            }
        }.getOrDefault(false)
    }

    /**
     * Binds [ShizukuDndUserService], invokes `cmd notification set_dnd off`, and cleanly unbinds.
     */
    suspend fun clearManualDnd(context: Context): Result<String> {
        if (getStatus() != ShizukuStatus.READY) {
            return Result.failure(
                IllegalStateException("Shizuku is not running or permission not granted")
            )
        }

        val args = Shizuku.UserServiceArgs(
            ComponentName(context.packageName, ShizukuDndUserService::class.java.name)
        )
            .daemon(false)
            .processNameSuffix("shizuku_dnd")
            .debuggable(BuildConfig.DEBUG)
            .version(BuildConfig.VERSION_CODE)

        val deferred = CompletableDeferred<Boolean>()
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                val ok = runCatching {
                    val remote = IShizukuDndService.Stub.asInterface(service)
                    remote?.clearManualDnd() == true
                }.getOrDefault(false)
                deferred.complete(ok)
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                if (!deferred.isCompleted) deferred.complete(false)
            }
        }

        return try {
            Shizuku.bindUserService(args, connection)
            val cleared = withTimeoutOrNull(8_000L) { deferred.await() }
            if (cleared == true) {
                Result.success("Cleared manual DND via Shizuku UserService")
            } else {
                Result.failure(RuntimeException("Shizuku UserService failed or timed out clearing DND"))
            }
        } catch (t: Throwable) {
            Result.failure(t)
        } finally {
            runCatching { Shizuku.unbindUserService(args, connection, true) }
        }
    }
}
