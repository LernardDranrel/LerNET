import app.lernet.desktop.WindowsRouteInspector;
import app.lernet.desktop.WindowsTunnelHealth;
import app.lernet.engine.RunMode;
import java.net.InetAddress;

class VerifyWindowsTun {
    public static void main(String[] args) {
        var result = WindowsTunnelHealth.INSTANCE.check(args[0], RunMode.FULL_VPN, 5000,
            url -> WindowsRouteInspector.INSTANCE.check(url, host -> {
                try { return InetAddress.getAllByName(host); }
                catch (Exception e) { throw new IllegalStateException(e); }
            }), null);
        if (result.getRouteConflict() || result.getLatencyMs() == null) {
            throw new IllegalStateException("TUN route or HTTP check failed: " + result.getError());
        }
        System.out.println("Windows routed the application request through LerNET and received HTTP 204.");
    }
}
