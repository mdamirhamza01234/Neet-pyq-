package com.neetpyq.app;

import android.Manifest;
import android.app.Activity;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;

import androidx.annotation.NonNull;
import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.work.Constraints;
import androidx.work.ExistingPeriodicWorkPolicy;
import androidx.work.NetworkType;
import androidx.work.PeriodicWorkRequest;
import androidx.work.WorkManager;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.TimeUnit;

/**
 * Background update check. Every few hours (even when the app is closed) it asks GitHub Releases for
 * the newest "build-N" release and, if N is higher than this APK's build number, shows a notification.
 * The build number and repo are written into res/values/update_info.xml by the GitHub workflow.
 */
public class UpdateChecker {
    static final String CHANNEL = "app_updates";
    static final String PREFS = "update_checker";

    /** Call once from MainActivity.onCreate. Never throws. */
    public static void init(Activity a) {
        try {
            createChannel(a);
            if (Build.VERSION.SDK_INT >= 33
                    && a.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                a.requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 4711);
            }
            Constraints net = new Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build();
            PeriodicWorkRequest req = new PeriodicWorkRequest.Builder(CheckWorker.class, 6, TimeUnit.HOURS)
                    .setConstraints(net).build();
            WorkManager.getInstance(a.getApplicationContext())
                    .enqueueUniquePeriodicWork("skc-update-check", ExistingPeriodicWorkPolicy.KEEP, req);
        } catch (Throwable ignored) {
        }
    }

    static void createChannel(Context c) {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(CHANNEL, "App updates", NotificationManager.IMPORTANCE_HIGH);
            ch.setDescription("Naye app update ki notification");
            NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.createNotificationChannel(ch);
        }
    }

    static String res(Context c, String name) {
        int id = c.getResources().getIdentifier(name, "string", c.getPackageName());
        return id == 0 ? "" : c.getString(id);
    }

    public static class CheckWorker extends Worker {
        public CheckWorker(@NonNull Context context, @NonNull WorkerParameters params) {
            super(context, params);
        }

        @NonNull
        @Override
        public Result doWork() {
            try {
                Context c = getApplicationContext();
                String repo = res(c, "update_repo");
                int mine = Integer.parseInt(res(c, "update_build").trim());
                if (repo.isEmpty() || mine <= 0) return Result.success();

                HttpURLConnection con = (HttpURLConnection) new URL("https://api.github.com/repos/" + repo + "/releases/latest").openConnection();
                con.setConnectTimeout(15000);
                con.setReadTimeout(15000);
                con.setRequestProperty("Accept", "application/vnd.github+json");
                con.setRequestProperty("User-Agent", "skc-physics-app");
                if (con.getResponseCode() != 200) return Result.success();
                StringBuilder sb = new StringBuilder();
                try (BufferedReader r = new BufferedReader(new InputStreamReader(con.getInputStream(), "UTF-8"))) {
                    String line;
                    while ((line = r.readLine()) != null) sb.append(line);
                }
                JSONObject rel = new JSONObject(sb.toString());
                String tag = rel.optString("tag_name", "");
                String digits = tag.replaceAll("[^0-9]", "");
                if (digits.isEmpty()) return Result.success();
                int latest = Integer.parseInt(digits);

                SharedPreferences sp = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
                if (latest <= mine || latest <= sp.getInt("notified", 0)) return Result.success();

                String url = rel.optString("html_url", "https://github.com/" + repo + "/releases");
                JSONArray assets = rel.optJSONArray("assets");
                if (assets != null) {
                    for (int i = 0; i < assets.length(); i++) {
                        JSONObject as = assets.getJSONObject(i);
                        if (as.optString("name", "").toLowerCase().endsWith(".apk")) {
                            url = as.optString("browser_download_url", url);
                            break;
                        }
                    }
                }

                createChannel(c);
                Intent open = c.getPackageManager().getLaunchIntentForPackage(c.getPackageName());
                if (open == null) open = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
                open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
                PendingIntent pi = PendingIntent.getActivity(c, latest, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
                NotificationCompat.Builder nb = new NotificationCompat.Builder(c, CHANNEL)
                        .setSmallIcon(android.R.drawable.stat_sys_download_done)
                        .setContentTitle("Naya update aaya hai!")
                        .setContentText("NEET PYQ - build " + latest + " ready. Tap karke app kholo aur update karo.")
                        .setStyle(new NotificationCompat.BigTextStyle().bigText("NEET PYQ - build " + latest + " ready hai. Tap karke app kholo aur update karo."))
                        .setPriority(NotificationCompat.PRIORITY_HIGH)
                        .setAutoCancel(true)
                        .setContentIntent(pi);
                try {
                    NotificationManagerCompat.from(c).notify(7001, nb.build());
                    sp.edit().putInt("notified", latest).apply();
                } catch (SecurityException ignored) {
                    /* notification permission not granted - we will try again next run */
                }
            } catch (Throwable ignored) {
            }
            return Result.success();
        }
    }
}
