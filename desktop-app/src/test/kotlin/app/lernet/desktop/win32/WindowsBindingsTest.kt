package app.lernet.desktop.win32

import app.lernet.desktop.ControlSecretPolicy
import app.lernet.desktop.protection.ServiceFilePolicy
import com.sun.jna.NativeLibrary
import com.sun.jna.Platform
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WindowsBindingsTest {
    @Test fun everyBindingHasAnExactExportOnWindows() {
        val libraries = mapOf(
            "advapi32" to Advapi32::class.java,
            "kernel32" to Kernel32::class.java,
            "iphlpapi" to IpHelper::class.java,
            "user32" to User32::class.java,
            "fwpuclnt" to Fwpuclnt::class.java,
        )
        for ((dll, binding) in libraries) {
            val names = binding.declaredMethods.map { it.name }
            assertTrue(names.isNotEmpty() && names.distinct().size == names.size)
            if (Platform.isWindows()) {
                // Resolve symbols only. This test must never change the host's network or Windows services.
                val library = NativeLibrary.getInstance(dll)
                names.forEach { assertNotNull(library.getFunction(it)) }
            }
        }
    }

    @Test fun duplicateTrusteesAndUnexpectedTextCannotDisappearDuringParsing() {
        val mandatory = "(A;;FA;;;SY)(A;;FA;;;BA)"
        val users = "(A;;FRFX;;;BU)"
        for (extra in listOf("junk", "(A;;FA;;;S-1-5-18)", "(A;;FA;id;;BA)", "(A;;FA;;;BU)", "()")) {
            val mixed = "O:BAD:P$mandatory$extra"
            assertFalse(ControlSecretPolicy.isProtectedDescriptor(mixed, directory = false))
            assertFalse(ServiceFilePolicy.isProtectedDescriptor(mixed + users))
        }
    }
}
