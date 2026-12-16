import app.lernet.desktop.WindowsRouteInspector;
import app.lernet.desktop.WindowsTunnelHealth;
import app.lernet.engine.RunMode;
import java.io.DataInputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;

/** The fixture terminates the single test request locally. It cannot forward a request to another host. */
class VerifyWindowsTun {
    private static void require(boolean value, String message) {
        if (!value) throw new IllegalStateException(message);
    }

    private static void respond(ServerSocket server, SSLContext tls, String target) throws Exception {
        try (Socket conn = server.accept()) {
            conn.setSoTimeout(10_000);
            var input = new DataInputStream(conn.getInputStream());
            var output = conn.getOutputStream();
            require(input.readUnsignedByte() == 5, "Expected SOCKS5");
            int count = input.readUnsignedByte();
            boolean anonymous = false;
            for (int i = 0; i < count; ++i) anonymous |= input.readUnsignedByte() == 0;
            require(anonymous, "Unexpected authentication");
            output.write(new byte[]{5, 0});
            require(Arrays.equals(input.readNBytes(3), new byte[]{5, 1, 0}), "Unexpected SOCKS command");
            String host = switch (input.readUnsignedByte()) {
                case 1 -> InetAddress.getByAddress(input.readNBytes(4)).getHostAddress();
                case 3 -> new String(input.readNBytes(input.readUnsignedByte()), StandardCharsets.US_ASCII);
                default -> throw new IOException("Unexpected address family");
            };
            require(target.equals(host) && input.readUnsignedShort() == 443, "Unexpected test destination");
            output.write(new byte[]{5, 0, 0, 1, 127, 0, 0, 1, 0, 0});

            try (var socket = (SSLSocket) tls.getSocketFactory().createSocket(conn, "127.0.0.1", conn.getPort(), false)) {
                socket.setUseClientMode(false);
                socket.setSoTimeout(10_000);
                socket.startHandshake();
                var request = new StringBuilder();
                var encrypted = socket.getInputStream();
                while (request.length() < 8192) {
                    int next = encrypted.read();
                    if (next < 0) break;
                    request.append((char) next);
                    if (next == '\n' && request.toString().endsWith("\r\n\r\n")) break;
                }
                String headers = request.toString();
                require(headers.startsWith("HEAD /health HTTP/1.1\r\n") && headers.endsWith("\r\n\r\n")
                    && headers.contains("\r\nHost: " + target + "\r\n"), "Wrong HTTPS request");
                socket.getOutputStream().write(
                    "HTTP/1.1 204 No Content\r\nConnection: close\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
                socket.getOutputStream().flush();
            }
        }
    }

    public static void main(String[] args) throws Exception {
        require(args.length == 3 && ("--loopback".equals(args[0]) || "--tun".equals(args[0])), "Expected mode, port and test store");
        boolean local = "--loopback".equals(args[0]);
        String target = local ? "127.0.0.1" : "198.51.100.47";
        var address = InetAddress.getByName(target);
        var loop = InetAddress.getByName("127.0.0.1");
        // The freshly generated fixture certificate is trusted only by this client. Host verification stays on.
        var keys = KeyStore.getInstance("PKCS12");
        char[] password = "temporary-fixture".toCharArray();
        try (var stream = Files.newInputStream(Path.of(args[2]))) { keys.load(stream, password); }
        var manager = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        manager.init(keys, password);
        var trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        trust.init(keys);
        var tls = SSLContext.getInstance("TLS");
        tls.init(manager.getKeyManagers(), trust.getTrustManagers(), null);
        var testTrust = (X509TrustManager) trust.getTrustManagers()[0];
        try (var server = new ServerSocket(Integer.parseInt(args[1]), 1, loop)) {
            server.setSoTimeout(12_000);
            var proof = new FutureTask<Void>(() -> { respond(server, tls, target); return null; });
            var thread = new Thread(proof, "test-https");
            thread.setDaemon(true);
            thread.start();
            var result = WindowsTunnelHealth.INSTANCE.check("https://" + target + "/health", RunMode.FULL_VPN, 5000,
                addresses -> {
                    require(addresses.equals(List.of(address)), "The route check inspected other addresses");
                    return local ? null : WindowsRouteInspector.INSTANCE.check(addresses);
                }, null, client -> {
                    var builder = client.newBuilder().sslSocketFactory(tls.getSocketFactory(), testTrust);
                    if (local) builder.proxy(new Proxy(Proxy.Type.SOCKS, new InetSocketAddress(loop, server.getLocalPort())));
                    return builder.addInterceptor(chain -> {
                        try { return chain.proceed(chain.request()); }
                        catch (IOException | RuntimeException e) {
                            e.printStackTrace();
                            throw e;
                        }
                    }).build();
                }, host -> {
                    require(target.equals(host), "Unexpected host");
                    try { return Arrays.asList(InetAddress.getAllByName(host)); }
                    catch (IOException e) { throw new IllegalStateException(e); }
                });
            if (proof.isDone()) proof.get();
            require(!result.getRouteConflict() && result.getLatencyMs() != null && Integer.valueOf(204).equals(result.getHttpStatus()),
                    "Route or HTTPS check failed: " + result.getError());
            proof.get(3, TimeUnit.SECONDS);
            System.out.println(local ? "Loopback TLS fixture passed without TUN or route inspection."
                                     : "Windows routed the application HTTPS request through LerNET and received 204.");
        }
    }
}
