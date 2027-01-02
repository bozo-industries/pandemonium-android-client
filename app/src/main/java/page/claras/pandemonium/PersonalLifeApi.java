package page.claras.pandemonium;

import android.content.Context;
import android.webkit.CookieManager;
import android.webkit.WebSettings;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.UUID;
import org.json.JSONObject;

final class PersonalLifeApi {
    enum Operation {
        TODAY("today"), COMPLETE("complete"), SCALE_SUGGEST("scale.suggest"), SCALE_SAVE("scale.save"),
        SCALE_HISTORY("scale.history"), REWARDS("rewards"), REDEEM("redeem"), RECONCILE("reconcile");
        final String method;
        Operation(String name) { method = "personalLife." + name; }
    }

    static final class Error extends IOException {
        final int status;
        Error(int status) { this.status = status; }
    }

    static JSONObject call(Context context, Operation operation, JSONObject params) throws Exception {
        return call(context, operation, params, null);
    }

    static JSONObject call(Context context, Operation operation, JSONObject params, String expectedClient) throws Exception {
        String cookie = CookieManager.getInstance().getCookie(SessionManager.ORIGIN);
        if (SessionManager.cookieValue(cookie, SessionManager.SESSION) == null
                || SessionManager.cookieValue(cookie, SessionManager.CLIENT) == null
                || (expectedClient != null && !expectedClient.equals(ScaleSync.clientBinding(cookie)))) throw new Error(401);
        String id = UUID.randomUUID().toString();
        byte[] body = new JSONObject().put("jsonrpc", "2.0").put("protocolVersion", 1)
            .put("id", id).put("method", operation.method).put("params", params).toString().getBytes(StandardCharsets.UTF_8);
        if (body.length > 260 * 1024) throw new Error(413);
        HttpURLConnection connection = (HttpURLConnection) new URL(SessionManager.ORIGIN + "/api/android/personal-life").openConnection();
        try {
            connection.setInstanceFollowRedirects(false);
            connection.setUseCaches(false);
            connection.setConnectTimeout(5_000);
            connection.setReadTimeout(35_000);
            connection.setRequestMethod("POST");
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            connection.setRequestProperty("Accept", "application/json");
            connection.setRequestProperty("X-Pandemonium-Client", "android");
            connection.setRequestProperty("User-Agent", WebSettings.getDefaultUserAgent(context));
            connection.setRequestProperty("Cookie", cookie);
            connection.setDoOutput(true);
            connection.setFixedLengthStreamingMode(body.length);
            try (OutputStream output = connection.getOutputStream()) { output.write(body); }
            int status = connection.getResponseCode();
            if (status != 200) throw new Error(status);
            String type = connection.getContentType();
            if (type == null || !type.split(";", 2)[0].trim().toLowerCase(Locale.ROOT).equals("application/json")) {
                throw new IOException("Unexpected Personal Life response");
            }
            try (InputStream input = connection.getInputStream()) {
                return readResult(input, id);
            }
        } finally {
            connection.disconnect();
        }
    }

    static JSONObject readResult(InputStream input, String id) throws Exception {
        JSONObject envelope = new JSONObject(new String(PersonalLifePhoto.readBounded(input, 384 * 1024), StandardCharsets.UTF_8));
        if (!id.equals(envelope.optString("id")) || !"2.0".equals(envelope.optString("jsonrpc"))
                || envelope.optInt("protocolVersion") != 1) {
            throw new IOException("Unexpected Personal Life envelope");
        }
        JSONObject error = envelope.optJSONObject("error");
        if (error != null) {
            JSONObject data = error.optJSONObject("data");
            throw new Error(data == null ? 500 : data.optInt("status", 500));
        }
        return envelope.getJSONObject("result");
    }
}
