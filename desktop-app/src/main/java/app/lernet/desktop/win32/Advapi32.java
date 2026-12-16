package app.lernet.desktop.win32;

import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.WString;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.ptr.PointerByReference;
import com.sun.jna.win32.StdCallLibrary;

/** Service management and file security descriptors. */
public interface Advapi32 extends StdCallLibrary {
    Advapi32 INSTANCE = Native.load("advapi32", Advapi32.class);

    Pointer OpenSCManagerW(Pointer machine, Pointer database, int access);

    Pointer OpenServiceW(Pointer manager, WString name, int access);

    int CloseServiceHandle(Pointer handle);

    int QueryServiceConfigW(Pointer service, Pointer data, int size, IntByReference needed);

    int ChangeServiceConfigW(
            Pointer service,
            int type,
            int start,
            int error,
            WString binary,
            Pointer group,
            Pointer tag,
            Pointer dependencies,
            WString account,
            WString password,
            WString display);

    Pointer CreateServiceW(
            Pointer manager,
            WString name,
            WString display,
            int access,
            int type,
            int start,
            int error,
            WString binary,
            Pointer group,
            Pointer tag,
            Pointer dependencies,
            WString account,
            WString password);

    int StartServiceW(Pointer service, int count, Pointer arguments);

    int QueryServiceStatusEx(Pointer service, int level, Pointer status, int size, IntByReference needed);

    int ControlService(Pointer service, int control, Pointer status);

    int DeleteService(Pointer service);

    int ConvertStringSecurityDescriptorToSecurityDescriptorW(
            WString text,
            int revision,
            PointerByReference descriptor,
            Pointer size);

    int SetFileSecurityW(WString path, int information, Pointer descriptor);

    int GetFileSecurityW(WString path, int information, Pointer descriptor, int size, IntByReference needed);

    int ConvertSecurityDescriptorToStringSecurityDescriptorW(
            Pointer descriptor,
            int revision,
            int information,
            PointerByReference text,
            Pointer length);
}
