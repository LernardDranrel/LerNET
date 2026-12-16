package app.lernet.desktop.win32;

import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.WString;
import com.sun.jna.platform.win32.BaseTSD.SIZE_T;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.ptr.LongByReference;
import com.sun.jna.win32.StdCallLibrary;

/** Read-only interface identity and selected routes. */
public interface IpHelper extends StdCallLibrary {
    IpHelper INSTANCE = Native.load("iphlpapi", IpHelper.class);

    int GetBestInterfaceEx(Pointer destination, IntByReference interfaceIndex);

    int ConvertInterfaceIndexToLuid(int interfaceIndex, LongByReference luid);

    int ConvertInterfaceLuidToAlias(LongByReference luid, Pointer alias, SIZE_T length);

    int ConvertInterfaceAliasToLuid(WString alias, LongByReference luid);
}
