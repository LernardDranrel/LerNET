package app.lernet.desktop.win32;

import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.WString;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.win32.StdCallLibrary;

/** File handles, process identity and local memory ownership. */
public interface Kernel32 extends StdCallLibrary {
    Kernel32 INSTANCE = Native.load("kernel32", Kernel32.class);

    int GetFileAttributesW(WString path);

    Pointer LocalFree(Pointer memory);

    Pointer OpenProcess(int access, int inherit, int pid);

    int QueryFullProcessImageNameW(Pointer process, int flags, Pointer name, IntByReference size);

    int CloseHandle(Pointer handle);

    int CreateDirectoryW(WString path, Pointer attributes);

    Pointer CreateFileW(
            WString path,
            int access,
            int share,
            Pointer attributes,
            int disposition,
            int flags,
            Pointer template);

    int WriteFile(Pointer handle, byte[] bytes, int size, IntByReference written, Pointer overlapped);

    boolean ProcessIdToSessionId(int process, IntByReference session);
}
