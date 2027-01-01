package page.claras.pandemonium;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Network;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.EnumMap;

import javax.net.ssl.HttpsURLConnection;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

final class ClockWeatherData {
    static final String ATTRIBUTION_URL = "https://open-meteo.com/";
    static final long FRESH_SECONDS = 90 * 60L;
    static final long KEEP_SECONDS = 6 * 60 * 60L;
    private static final long FUTURE_TOLERANCE_SECONDS = 15 * 60L;
    private static final int MAX_RESPONSE_BYTES = 8192;
    private static final String FORECAST_URL = "https://api.open-meteo.com/v1/forecast"
        + "?latitude=49.0134,43.7326&longitude=12.1016,10.8074"
        + "&current=temperature_2m,is_day,weather_code&temperature_unit=celsius&timeformat=unixtime";

    enum City {
        REGENSBURG(49.0134, 12.1016), FUCECCHIO(43.7326, 10.8074);

        final double latitude;
        final double longitude;

        City(double latitude, double longitude) {
            this.latitude = latitude;
            this.longitude = longitude;
        }
    }

    record Reading(double celsius, int code, boolean day, long observedAt) {
        boolean available(long now) {
            return observedAt > 0 && observedAt <= now + FUTURE_TOLERANCE_SECONDS
                && observedAt >= now - KEEP_SECONDS;
        }

        boolean saved(long now) {
            return observedAt < now - FRESH_SECONDS;
        }

        JSONObject toJson() throws JSONException {
            return new JSONObject().put("temperature_2m", celsius).put("weather_code", code)
                .put("is_day", day ? 1 : 0).put("time", observedAt);
        }
    }

    static EnumMap<City, Reading> fetch(Network network, long now) throws IOException, JSONException {
        URL url = new URL(FORECAST_URL);
        HttpsURLConnection connection = (HttpsURLConnection) (network == null
            ? url.openConnection() : network.openConnection(url));
        try {
            connection.setInstanceFollowRedirects(false);
            connection.setUseCaches(false);
            connection.setConnectTimeout(5000);
            connection.setReadTimeout(5000);
            connection.setRequestProperty("Accept", "application/json");
            if (connection.getResponseCode() != HttpsURLConnection.HTTP_OK) {
                throw new IOException("Weather service unavailable");
            }
            try (InputStream input = connection.getInputStream()) {
                return parse(readBody(input), now);
            }
        } finally {
            connection.disconnect();
        }
    }

    private static String readBody(InputStream input) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[1024];
        for (int count; (count = input.read(buffer)) != -1;) {
            if (output.size() + count > MAX_RESPONSE_BYTES) throw new IOException("Weather response too large");
            output.write(buffer, 0, count);
        }
        return new String(output.toByteArray(), StandardCharsets.UTF_8);
    }

    static EnumMap<City, Reading> parse(String body, long now) throws JSONException {
        EnumMap<City, Reading> readings = new EnumMap<>(City.class);
        JSONArray response = new JSONArray(body);
        if (response.length() != City.values().length) return readings;
        for (City city : City.values()) {
            try {
                JSONObject place = response.getJSONObject(city.ordinal());
                // Forecast models report the nearest grid point, which need not equal the query.
                if (Math.abs(number(place, "latitude").doubleValue() - city.latitude) > 0.6
                    || Math.abs(number(place, "longitude").doubleValue() - city.longitude) > 0.6) continue;
                Reading reading = decode(place.getJSONObject("current"));
                if (reading.available(now)) readings.put(city, reading);
            } catch (JSONException ignored) {
                // A missing observation for one city must not hide the other city's weather.
            }
        }
        return readings;
    }

    private static Reading decode(JSONObject current) throws JSONException {
        double temperature = number(current, "temperature_2m").doubleValue();
        long observedAt = wholeNumber(current, "time");
        long code = wholeNumber(current, "weather_code");
        long day = wholeNumber(current, "is_day");
        if (temperature < -100 || temperature > 65 || code < 0 || code > 99 || (day != 0 && day != 1)) {
            throw new JSONException("Invalid weather reading");
        }
        return new Reading(temperature, (int) code, day == 1, observedAt);
    }

    private static Number number(JSONObject json, String key) throws JSONException {
        Object value = json.get(key);
        if (value instanceof Number number && Double.isFinite(number.doubleValue())) return number;
        throw new JSONException("Invalid weather number");
    }

    private static long wholeNumber(JSONObject json, String key) throws JSONException {
        Number value = number(json, key);
        if (value.doubleValue() == value.longValue()) return value.longValue();
        throw new JSONException("Invalid weather integer");
    }

    static Reading saved(Context context, City city) {
        String value = cache(context).getString(city.name(), null);
        if (value == null) return null;
        try {
            return decode(new JSONObject(value));
        } catch (JSONException ignored) {
            return null;
        }
    }

    static void save(Context context, EnumMap<City, Reading> readings, long now) {
        SharedPreferences.Editor editor = cache(context).edit();
        readings.forEach((city, reading) -> {
            Reading previous = saved(context, city);
            if (previous != null && previous.available(now) && previous.observedAt() > reading.observedAt()) return;
            try {
                editor.putString(city.name(), reading.toJson().toString());
            } catch (JSONException ignored) {
                // Values were validated before entering the cache.
            }
        });
        editor.apply();
    }

    private static SharedPreferences cache(Context context) {
        return context.getSharedPreferences("clock_weather", Context.MODE_PRIVATE);
    }
}
