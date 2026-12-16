package app.lernet.desktop.win32;

import com.sun.jna.Native;
import com.sun.jna.win32.StdCallLibrary;

/** Foreground activation of the existing instance. */
public interface User32 extends StdCallLibrary {
    User32 INSTANCE = Native.load("user32", User32.class);

    boolean AllowSetForegroundWindow(int process);
}
