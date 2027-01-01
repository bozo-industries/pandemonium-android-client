package page.claras.pandemonium;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.net.Network;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import java.io.IOException;
import java.util.EnumMap;

import org.json.JSONException;

public final class ClockWeatherJob extends JobService {
    static final int REFRESH = 42212;
    private final Handler main = new Handler(Looper.getMainLooper());
    private JobParameters active;

    static void schedule(Context context) {
        JobScheduler scheduler = context.getSystemService(JobScheduler.class);
        if (scheduler.getPendingJob(REFRESH) == null) {
            scheduler.schedule(new JobInfo.Builder(REFRESH, new ComponentName(context, ClockWeatherJob.class))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).build());
        }
    }

    static void cancel(Context context) {
        context.getSystemService(JobScheduler.class).cancel(REFRESH);
    }

    @Override public boolean onStartJob(JobParameters params) {
        if (ClockWeatherWidgetProvider.ids(this).length == 0) return false;
        active = params;
        Network network = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P ? params.getNetwork() : null;
        new Thread(() -> request(params, network), "clock-weather-refresh").start();
        return true;
    }

    private void request(JobParameters params, Network network) {
        EnumMap<ClockWeatherData.City, ClockWeatherData.Reading> result;
        try {
            result = ClockWeatherData.fetch(network, ClockWeatherWidgetProvider.now());
        } catch (IOException | JSONException ignored) {
            result = new EnumMap<>(ClockWeatherData.City.class);
        }
        var readings = result;
        main.post(() -> {
            if (active != params) return;
            active = null;
            if (ClockWeatherWidgetProvider.ids(this).length > 0) {
                ClockWeatherData.save(this, readings, ClockWeatherWidgetProvider.now());
                ClockWeatherWidgetProvider.updateAll(this);
            }
            jobFinished(params, false);
        });
    }

    @Override public boolean onStopJob(JobParameters params) {
        if (active == params) active = null;
        return true;
    }
}
