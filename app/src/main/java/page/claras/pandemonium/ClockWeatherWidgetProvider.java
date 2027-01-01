package page.claras.pandemonium;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.View;
import android.widget.RemoteViews;

public final class ClockWeatherWidgetProvider extends AppWidgetProvider {
    @Override public void onUpdate(Context context, AppWidgetManager manager, int[] ids) {
        for (int id : ids) update(context, manager, id, manager.getAppWidgetOptions(id));
        if (ids.length > 0) ClockWeatherJob.schedule(context);
    }

    @Override public void onAppWidgetOptionsChanged(Context context, AppWidgetManager manager, int id, Bundle options) {
        update(context, manager, id, options);
    }

    @Override public void onDisabled(Context context) {
        ClockWeatherJob.cancel(context);
    }

    static int[] ids(Context context) {
        return HomeWidgetProvider.ids(context, ClockWeatherWidgetProvider.class);
    }

    static long now() {
        return System.currentTimeMillis() / 1000;
    }

    static void updateAll(Context context) {
        AppWidgetManager manager = AppWidgetManager.getInstance(context);
        for (int id : ids(context)) update(context, manager, id, manager.getAppWidgetOptions(id));
    }

    private static void update(Context context, AppWidgetManager manager, int id, Bundle options) {
        manager.updateAppWidget(id, views(context, options, now(),
            ClockWeatherData.saved(context, ClockWeatherData.City.REGENSBURG),
            ClockWeatherData.saved(context, ClockWeatherData.City.FUCECCHIO)));
    }

    static RemoteViews views(Context context, Bundle options, long now,
        ClockWeatherData.Reading regensburg, ClockWeatherData.Reading fucecchio) {
        RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.widget_clock_weather);
        int height = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 140);
        int width = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 280);
        if ((height > 0 && height < 145) || (width > 0 && width < 235)) {
            int margin = dp(context, 14);
            int vertical = dp(context, 3);
            views.setViewPadding(R.id.clock_weather_background, margin, vertical, margin, vertical);
            views.setTextViewTextSize(R.id.clock_weather_time, TypedValue.COMPLEX_UNIT_SP, 33);
            views.setTextViewTextSize(R.id.clock_weather_date, TypedValue.COMPLEX_UNIT_SP, 12);
            views.setTextViewTextSize(R.id.clock_weather_left_temperature, TypedValue.COMPLEX_UNIT_SP, 19);
            views.setTextViewTextSize(R.id.clock_weather_right_temperature, TypedValue.COMPLEX_UNIT_SP, 19);
        }
        renderCity(context, views, now, regensburg, R.string.clock_weather_regensburg,
            R.id.clock_weather_left, R.id.clock_weather_left_temperature, R.id.clock_weather_left_icon,
            R.id.clock_weather_left_saved);
        renderCity(context, views, now, fucecchio, R.string.clock_weather_fucecchio,
            R.id.clock_weather_right, R.id.clock_weather_right_temperature, R.id.clock_weather_right_icon,
            R.id.clock_weather_right_saved);
        Intent source = new Intent(Intent.ACTION_VIEW, Uri.parse(ClockWeatherData.ATTRIBUTION_URL));
        views.setOnClickPendingIntent(R.id.clock_weather_source, PendingIntent.getActivity(context, 0, source,
            PendingIntent.FLAG_IMMUTABLE));
        return views;
    }

    private static int dp(Context context, int value) {
        return Math.round(context.getResources().getDisplayMetrics().density * value);
    }

    private static void renderCity(Context context, RemoteViews views, long now, ClockWeatherData.Reading reading,
        int name, int container, int temperature, int icon, int saved) {
        String city = context.getString(name);
        if (reading == null || !reading.available(now)) {
            views.setTextViewText(temperature, context.getString(R.string.clock_weather_missing));
            views.setViewVisibility(icon, View.GONE);
            views.setViewVisibility(saved, View.GONE);
            views.setContentDescription(container, context.getString(R.string.clock_weather_no_reading, city));
            return;
        }
        Condition condition = Condition.of(reading.code());
        int image = condition == Condition.CLEAR && !reading.day() ? R.drawable.weather_moon : condition.image;
        int degrees = (int) Math.round(reading.celsius());
        boolean isSaved = reading.saved(now);
        views.setTextViewText(temperature, context.getString(R.string.clock_weather_temperature, degrees));
        views.setViewVisibility(icon, image == 0 || isSaved ? View.GONE : View.VISIBLE);
        if (image != 0) views.setImageViewResource(icon, image);
        views.setViewVisibility(saved, isSaved ? View.VISIBLE : View.GONE);
        String spokenDegrees = context.getResources().getQuantityString(R.plurals.clock_weather_degrees,
            Math.abs(degrees), degrees);
        views.setContentDescription(container, context.getString(isSaved ? R.string.clock_weather_saved_reading
            : R.string.clock_weather_reading, city, context.getString(condition.label), spokenDegrees));
    }

    private enum Condition {
        CLEAR(R.drawable.weather_sun, R.string.clock_weather_clear),
        PARTLY_CLOUDY(R.drawable.weather_partly_cloudy, R.string.clock_weather_partly_cloudy),
        CLOUDY(R.drawable.weather_cloud, R.string.clock_weather_cloudy),
        FOG(R.drawable.weather_fog, R.string.clock_weather_fog),
        RAIN(R.drawable.weather_rain, R.string.clock_weather_rain),
        SNOW(R.drawable.weather_snow, R.string.clock_weather_snow),
        STORM(R.drawable.weather_storm, R.string.clock_weather_storm),
        UNKNOWN(0, R.string.clock_weather_unknown);

        final int image;
        final int label;

        Condition(int image, int label) {
            this.image = image;
            this.label = label;
        }

        static Condition of(int code) {
            return switch (code) {
                case 0 -> CLEAR;
                case 1, 2 -> PARTLY_CLOUDY;
                case 3 -> CLOUDY;
                case 45, 48 -> FOG;
                case 51, 53, 55, 56, 57, 61, 63, 65, 66, 67, 80, 81, 82 -> RAIN;
                case 71, 73, 75, 77, 85, 86 -> SNOW;
                case 95, 96, 99 -> STORM;
                default -> UNKNOWN;
            };
        }
    }
}
