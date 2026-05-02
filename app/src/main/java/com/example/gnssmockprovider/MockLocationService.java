package com.example.gnssmockprovider;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.location.Location;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.SystemClock;

import androidx.core.app.NotificationCompat;

import com.google.android.gms.location.FusedLocationProviderClient;
import com.google.android.gms.location.LocationServices;
import android.app.AlarmManager;
import android.app.PendingIntent;
import android.util.Log;

public class MockLocationService extends Service {
    public static double latestLat = 28.6139;
    public static double latestLon = 77.2090;
    private FusedLocationProviderClient fusedClient;
    private static final String CHANNEL_ID = "mock_channel";

    private Handler handler = new Handler();

    // 🔥 Replace these with live GNSS values later
    private double currentLat = 28.6139;
    private double currentLon = 77.2090;

    private final Runnable mockRunnable = new Runnable() {
        @Override
        public void run() {
            injectLocation(latestLat, latestLon);
            handler.postDelayed(this, 1000); // ✅ 1 Hz update
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();

        fusedClient = LocationServices.getFusedLocationProviderClient(this);

        createNotificationChannel();

        Notification notification = new NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle("Mock GNSS Running")
                .setContentText("Injecting location...")
                .setSmallIcon(android.R.drawable.ic_menu_mylocation)
                .setOngoing(true)
                .build();

        startForeground(1, notification);

        try {
            fusedClient.setMockMode(true); // 🔥 Enable mock mode
        } catch (Exception e) {
            e.printStackTrace();
        }

        // 🔥 START CONTINUOUS MOCKING
        handler.post(mockRunnable);
    }
    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY;
    }
    private Location lastLocation = null;

    private void injectLocation(double lat, double lon) {
        try {
            Location loc = new Location("gps");

            loc.setLatitude(lat);
            loc.setLongitude(lon);
            loc.setAccuracy(1f);
            loc.setTime(System.currentTimeMillis());
            loc.setElapsedRealtimeNanos(SystemClock.elapsedRealtimeNanos());

            if (lastLocation != null) {
                float distance = lastLocation.distanceTo(loc);
                float speed = distance / 1f;
                loc.setSpeed(speed);
                loc.setBearing(lastLocation.bearingTo(loc));
            } else {
                loc.setSpeed(5f);
                loc.setBearing(0f);
            }

            lastLocation = loc;

            android.util.Log.d("MOCK", "Injecting: " + lat + ", " + lon);

            // 🔥 CRITICAL FIX
            Log.d("MOCK", "Injecting: " + lat + ", " + lon);

            fusedClient.setMockLocation(loc)
                    .addOnSuccessListener(a ->
                            android.util.Log.d("MOCK", "✅ Injected"))
                    .addOnFailureListener(e ->
                            android.util.Log.e("MOCK", "❌ Inject fail: " + e.getMessage()));

        } catch (Exception e) {
            e.printStackTrace();
        }
    }


    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID,
                    "Mock Location",
                    NotificationManager.IMPORTANCE_LOW
            );

            NotificationManager manager = getSystemService(NotificationManager.class);
            if (manager != null) {
                manager.createNotificationChannel(channel);
            }
        }
    }

    @Override
    public void onDestroy() {

        handler.removeCallbacks(mockRunnable);

        try {
            fusedClient.setMockMode(false);
        } catch (Exception ignored) {}

        super.onDestroy();
    }
    @Override
    public void onTaskRemoved(Intent rootIntent) {

        Intent restartServiceIntent =
                new Intent(getApplicationContext(), MockLocationService.class);

        restartServiceIntent.setPackage(getPackageName());

        PendingIntent restartServicePendingIntent =
                PendingIntent.getService(
                        this,
                        1001,
                        restartServiceIntent,
                        PendingIntent.FLAG_ONE_SHOT |
                                PendingIntent.FLAG_IMMUTABLE
                );

        AlarmManager alarmManager =
                (AlarmManager) getSystemService(ALARM_SERVICE);

        if (alarmManager != null) {

            alarmManager.set(
                    AlarmManager.ELAPSED_REALTIME,
                    SystemClock.elapsedRealtime() + 1000,
                    restartServicePendingIntent
            );
        }

        super.onTaskRemoved(rootIntent);
    }
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}