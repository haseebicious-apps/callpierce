package io.github.haseebicious.callpierce.shizuku

import kotlin.system.exitProcess

/**
 * Tiny Shizuku UserService running in Shizuku's ADB/shell UID so power users on Android 15+
 * can optionally clear manually enabled DND during Scheduled Morning Un-Mute.
 *
 * Avoids deprecated/private `Shizuku.newProcess`.
 */
class ShizukuDndUserService : IShizukuDndService.Stub() {

    override fun destroy() {
        exitProcess(0)
    }

    override fun clearManualDnd(): Boolean {
        return try {
            val process = ProcessBuilder("cmd", "notification", "set_dnd", "off")
                .redirectErrorStream(true)
                .start()
            val exitCode = process.waitFor()
            exitCode == 0
        } catch (_: Throwable) {
            false
        }
    }
}
