package app.lernet.desktop.win32;

import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.WString;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.ptr.LongByReference;
import com.sun.jna.ptr.PointerByReference;
import com.sun.jna.win32.StdCallLibrary;

/** Windows Filtering Platform management. All version suffixes are part of the export name. */
public interface Fwpuclnt extends StdCallLibrary {
    Fwpuclnt INSTANCE = Native.load("fwpuclnt", Fwpuclnt.class);

    int FwpmEngineOpen0(Pointer server, int authn, Pointer identity, Pointer session, PointerByReference handle);

    int FwpmEngineClose0(Pointer handle);

    int FwpmTransactionBegin0(Pointer handle, int flags);

    int FwpmTransactionCommit0(Pointer handle);

    int FwpmTransactionAbort0(Pointer handle);

    int FwpmProviderAdd0(Pointer handle, Pointer provider, Pointer security);

    int FwpmProviderGetByKey0(Pointer handle, Pointer key, PointerByReference result);

    int FwpmSubLayerAdd0(Pointer handle, Pointer sublayer, Pointer security);

    int FwpmSubLayerGetByKey0(Pointer handle, Pointer key, PointerByReference result);

    int FwpmFilterAdd0(Pointer handle, Pointer filter, Pointer security, LongByReference id);

    int FwpmFilterDeleteByKey0(Pointer handle, Pointer key);

    int FwpmFilterCreateEnumHandle0(Pointer handle, Pointer template, PointerByReference enumeration);

    int FwpmFilterEnum0(
            Pointer handle,
            Pointer enumeration,
            int count,
            PointerByReference entries,
            IntByReference returned);

    int FwpmFilterDestroyEnumHandle0(Pointer handle, Pointer enumeration);

    int FwpmGetAppIdFromFileName0(WString path, PointerByReference result);

    void FwpmFreeMemory0(PointerByReference memory);
}
