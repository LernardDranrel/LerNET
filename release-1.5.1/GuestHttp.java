import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URL;
import java.nio.charset.StandardCharsets;

public final class GuestHttp {
    public static void main(String[] args) throws Exception {
        HttpURLConnection request = (HttpURLConnection) new URL("http://192.0.2.77/").openConnection(Proxy.NO_PROXY);
        request.setConnectTimeout(6000);
        request.setReadTimeout(6000);
        try {
            if (request.getResponseCode() != 200) throw new IllegalStateException("HTTP " + request.getResponseCode());
            try (InputStream input = request.getInputStream()) {
                ByteArrayOutputStream reply = new ByteArrayOutputStream();
                byte[] buffer = new byte[512];
                int count;
                while ((count = input.read(buffer)) != -1) reply.write(buffer, 0, count);
                System.out.println(new String(reply.toByteArray(), StandardCharsets.US_ASCII));
            }
        } finally {
            request.disconnect();
        }
    }
}
