import java.net.HttpURLConnection;
import java.net.URI;

public final class HealthProbe {
    public static void main(String[] args) throws Exception {
        var connection = (HttpURLConnection) URI.create(
                "http://127.0.0.1:8080/actuator/health").toURL().openConnection();
        connection.setInstanceFollowRedirects(false);
        connection.setConnectTimeout(1500);
        connection.setReadTimeout(2500);
        int status;
        try {
            status = connection.getResponseCode();
        } finally {
            connection.disconnect();
        }
        if (status != 200) System.exit(1);
    }
}
