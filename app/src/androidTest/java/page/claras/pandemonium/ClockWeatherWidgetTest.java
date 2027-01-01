package page.claras.pandemonium;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.appwidget.AppWidgetManager;
import android.content.Context;
import android.os.Bundle;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextClock;
import android.widget.TextView;

import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Test;

public final class ClockWeatherWidgetTest {
    private static final long NOW = 1798812000L;

    @Test public void decodesSeparateCityReadingsAndRejectsAnInvalidNeighbor() throws Exception {
        String regensburg = place(49, 12.1, "2.4", 3, 0);
        String fucecchio = place(43.7, 10.8, "11", 2, 1);
        var readings = ClockWeatherData.parse("[" + regensburg + "," + fucecchio + "]", NOW);
        assertEquals(2.4, readings.get(ClockWeatherData.City.REGENSBURG).celsius(), 0.001);
        assertFalse(readings.get(ClockWeatherData.City.REGENSBURG).day());
        assertEquals(11, readings.get(ClockWeatherData.City.FUCECCHIO).celsius(), 0.001);

        var partial = ClockWeatherData.parse("[" + regensburg + "," + place(43.7, 10.8, "null", 2, 1) + "]", NOW);
        assertNotNull(partial.get(ClockWeatherData.City.REGENSBURG));
        assertNull(partial.get(ClockWeatherData.City.FUCECCHIO));
        assertTrue(ClockWeatherData.parse("[" + fucecchio + "," + regensburg + "]", NOW).isEmpty());
    }

    @Test public void rendersActualRemoteViewsWithOneClockAndPerCityStaleness() {
        var instrumentation = InstrumentationRegistry.getInstrumentation();
        Context context = instrumentation.getTargetContext();
        instrumentation.runOnMainSync(() -> {
            var fresh = new ClockWeatherData.Reading(-2.2, 3, false, NOW);
            var saved = new ClockWeatherData.Reading(11, 2, true, NOW - ClockWeatherData.FRESH_SECONDS - 1);
            Bundle size = new Bundle();
            size.putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 212);
            size.putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 120);
            View widget = ClockWeatherWidgetProvider.views(context, size, NOW, fresh, saved)
                .apply(context, new FrameLayout(context));
            TextClock time = widget.findViewById(R.id.clock_weather_time);
            TextClock date = widget.findViewById(R.id.clock_weather_date);
            assertEquals("HH:mm", time.getFormat12Hour());
            assertEquals("HH:mm", time.getFormat24Hour());
            assertEquals("Europe/Berlin", time.getTimeZone());
            assertEquals(time.getTimeZone(), date.getTimeZone());
            assertEquals(context.getString(R.string.clock_weather_temperature, -2), label(widget, R.id.clock_weather_left_temperature));
            assertEquals(context.getString(R.string.clock_weather_temperature, 11), label(widget, R.id.clock_weather_right_temperature));
            assertEquals(View.GONE, widget.findViewById(R.id.clock_weather_left_saved).getVisibility());
            assertEquals(View.VISIBLE, widget.findViewById(R.id.clock_weather_right_saved).getVisibility());
            assertEquals(View.GONE, widget.findViewById(R.id.clock_weather_right_icon).getVisibility());

            float density = context.getResources().getDisplayMetrics().density;
            int width = Math.round(density * 212), height = Math.round(density * 120);
            widget.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
            widget.layout(0, 0, width, height);
            assertTrue(widget.findViewById(R.id.clock_weather_source).getBottom() <= height);

            View expired = ClockWeatherWidgetProvider.views(context, size, NOW + ClockWeatherData.KEEP_SECONDS + 1, fresh, null)
                .apply(context, new FrameLayout(context));
            assertEquals(context.getString(R.string.clock_weather_missing), label(expired, R.id.clock_weather_left_temperature));
            assertEquals(context.getString(R.string.clock_weather_missing), label(expired, R.id.clock_weather_right_temperature));
            assertEquals(View.GONE, expired.findViewById(R.id.clock_weather_right_icon).getVisibility());
        });
    }

    private static String label(View widget, int id) {
        return ((TextView) widget.findViewById(id)).getText().toString();
    }

    private static String place(double latitude, double longitude, String temperature, int code, int day) {
        return "{\"latitude\":" + latitude + ",\"longitude\":" + longitude + ",\"current\":{\"time\":" + NOW
            + ",\"temperature_2m\":" + temperature + ",\"weather_code\":" + code + ",\"is_day\":" + day + "}}";
    }
}
