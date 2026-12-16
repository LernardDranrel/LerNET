package app.lernet.log

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.system.OsConstants
import androidx.annotation.RequiresApi
import app.lernet.engine.log.PreviousExit

/** Read only our own exit code and its timestamp. Never open an ANR trace or inspect other packages. */
internal fun lastProcessExit(context: Context?, markedAt: Long, now: Long = System.currentTimeMillis()): PreviousExit {
    if (context == null || Build.VERSION.SDK_INT < 30 || markedAt !in 1..now) return PreviousExit.UNKNOWN
    return runCatching {
        val records = context.getSystemService(ActivityManager::class.java)
            .getHistoricalProcessExitReasons(context.packageName, 0, 5)
        val record = records.firstOrNull {
            it.processName == context.packageName && it.timestamp in markedAt..now
        } ?: return@runCatching PreviousExit.UNKNOWN
        classifyExit(record.reason, record.status)
    }.getOrDefault(PreviousExit.UNKNOWN)
}

@RequiresApi(30)
internal fun classifyExit(reason: Int, status: Int) = when (reason) {
    ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_CRASH_NATIVE, ApplicationExitInfo.REASON_ANR,
    ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> PreviousExit.FAILURE
    ApplicationExitInfo.REASON_SIGNALED -> when (status) {
        OsConstants.SIGABRT, OsConstants.SIGSEGV, OsConstants.SIGBUS,
        OsConstants.SIGFPE, OsConstants.SIGILL -> PreviousExit.FAILURE
        else -> PreviousExit.UNKNOWN
    }
    ApplicationExitInfo.REASON_USER_REQUESTED, ApplicationExitInfo.REASON_USER_STOPPED,
    ApplicationExitInfo.REASON_PERMISSION_CHANGE, ApplicationExitInfo.REASON_EXIT_SELF,
    ApplicationExitInfo.REASON_LOW_MEMORY -> PreviousExit.ROUTINE
    else -> if (Build.VERSION.SDK_INT >= 34 &&
        (
            reason == ApplicationExitInfo.REASON_PACKAGE_UPDATED ||
                reason == ApplicationExitInfo.REASON_PACKAGE_STATE_CHANGE
            )
    ) {
        PreviousExit.ROUTINE
    } else {
        PreviousExit.UNKNOWN
    }
}
