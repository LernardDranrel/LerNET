package app.lernet.desktop.protection

import app.lernet.desktop.win32.IpHelper
import com.sun.jna.WString
import com.sun.jna.ptr.LongByReference

/** Reads the current LUID of a network adapter by its Windows alias. Read-only. */
internal object WindowsAdapterLuid {
    private val api: IpHelper get() = IpHelper.INSTANCE

    fun byAlias(alias: String): Long? {
        val luid = LongByReference()
        return if (api.ConvertInterfaceAliasToLuid(WString(alias), luid) == 0) luid.value.takeIf { it != 0L } else null
    }
}
