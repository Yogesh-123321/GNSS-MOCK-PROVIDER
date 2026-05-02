package com.example.gnssmockprovider;

import android.Manifest;
import android.app.PendingIntent;
import android.bluetooth.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.hardware.usb.*;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.util.Base64;
import android.util.Log;
import android.widget.*;
import android.view.View;
import android.widget.LinearLayout;
import androidx.appcompat.app.AppCompatActivity;

import com.hoho.android.usbserial.driver.*;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.util.*;
import android.database.Cursor;
import android.net.Uri;
import com.example.gnssmockprovider.network.DeviceService;
import com.example.gnssmockprovider.network.RetrofitClient;

import retrofit2.Call;
import retrofit2.Callback;
import retrofit2.Response;
public class MainActivity extends AppCompatActivity {

    private static final String ACTION_USB_PERMISSION = "com.example.USB_PERMISSION";

    // UI
    Button btnScan, btnConnect, btnDisconnect;
    ListView deviceList;
    TextView txtConnection, txtFix, txtSat, txtLat, txtLon;
    ImageView btnHelp;

    // Bluetooth
    BluetoothAdapter bluetoothAdapter;
    ArrayList<String> deviceNames = new ArrayList<>();
    ArrayList<BluetoothDevice> deviceObjects = new ArrayList<>();
    ArrayAdapter<String> adapter;
    BluetoothDevice selectedDevice;
    BluetoothSocket socket;
    InputStream inputStream;
    Thread readThread;

    // USB
    UsbSerialPort usbPort;

    // State
    private boolean isDeviceConnected = false;

    // NTRIP
    private String ntripHost;
    private int ntripPort;
    private String ntripMount;
    private String ntripUser;
    private String ntripPass;
    private Socket ntripSocket;
    private OutputStream ntripOut;
    private InputStream ntripIn;
    private long lastGgaTime = 0;
    Button btnNtripConnect;
    TextView txtNtripStatus;
    private static final int REQUEST_BT_PERMISSION = 1;
    EditText etHost, etPort, etMount, etUser, etPass;
    LinearLayout ntripConfigLayout;
    private int tapCount = 0;
    private long firstTapTime = 0;
    private android.os.Handler ntripHandler = new android.os.Handler();
    private boolean isNtripConnected = false;
    // ===================== UI STATE =====================
    private void scheduleReconnect() {
        ntripHandler.postDelayed(() -> {
            Log.d("NTRIP", "Reconnecting...");

            txtNtripStatus.setText("NTRIP: RECONNECTING...");
            txtNtripStatus.setTextColor(0xFFFFA000);

            startNtripClient();

        }, 3000); // retry after 3 sec
    }
    private void updateConnectionUI(boolean connected) {
        isDeviceConnected = connected;

        btnConnect.setEnabled(!connected);
        btnDisconnect.setEnabled(connected);
        btnScan.setEnabled(!connected);

        btnConnect.setAlpha(connected ? 0.5f : 1f);
        btnDisconnect.setAlpha(connected ? 1f : 0.5f);
    }

    // ===================== ON CREATE =====================

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        startMockService();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(
                    usbReceiver,
                    new IntentFilter(ACTION_USB_PERMISSION),
                    Context.RECEIVER_NOT_EXPORTED
            );
        } else {
            registerReceiver(usbReceiver, new IntentFilter(ACTION_USB_PERMISSION));
        }

        btnScan = findViewById(R.id.btnScan);
        btnConnect = findViewById(R.id.btnConnect);
        btnDisconnect = findViewById(R.id.btnDisconnect);

        txtConnection = findViewById(R.id.txtConnection);
        txtFix = findViewById(R.id.txtFix);
        txtSat = findViewById(R.id.txtSat);
        txtLat = findViewById(R.id.txtLat);
        txtLon = findViewById(R.id.txtLon);
        btnHelp = findViewById(R.id.btnHelp);
        deviceList = findViewById(R.id.deviceList);

        bluetoothAdapter = BluetoothAdapter.getDefaultAdapter();

        adapter = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, deviceNames);
        deviceList.setAdapter(adapter);

        updateConnectionUI(false);

        btnScan.setOnClickListener(v -> scanDevices());
        btnConnect.setOnClickListener(v -> connectBluetooth());
        btnDisconnect.setOnClickListener(v -> disconnectBluetooth());
        btnHelp.setOnClickListener(v -> showTutorial());
        findViewById(R.id.tvContact).setOnClickListener(v -> {
            Intent intent = new Intent(Intent.ACTION_SENDTO);
            intent.setData(Uri.parse("mailto:se@technotrendz.co.in"));
            startActivity(intent);
        });
        ntripConfigLayout = findViewById(R.id.ntripConfigLayout);
        btnNtripConnect = findViewById(R.id.btnNtripConnect);
        txtNtripStatus = findViewById(R.id.txtNtripStatus);
        btnNtripConnect.setOnClickListener(v -> {
            if (!loadNtripConfig()) return;

            txtNtripStatus.setText("NTRIP: CONNECTING...");
            txtNtripStatus.setTextColor(0xFFFFA000); // orange

            startNtripClient();
        });
        View.OnClickListener tapListener = v -> {

            long currentTime = System.currentTimeMillis();

            // Reset if too slow (>2 sec gap)
            if (currentTime - firstTapTime > 2000) {
                tapCount = 0;
                firstTapTime = currentTime;
            }

            tapCount++;

            // 🔥 5 TAP → SHOW
            if (tapCount == 5) {
                ntripConfigLayout.setVisibility(View.VISIBLE);
                tapCount = 0;
            }
        };

        txtLat.setOnClickListener(tapListener);
        txtLon.setOnClickListener(tapListener);
        View.OnClickListener doubleTapListener = new View.OnClickListener() {
            long lastTap = 0;

            @Override
            public void onClick(View v) {
                long now = System.currentTimeMillis();

                if (now - lastTap < 300) {
                    // 🔥 DOUBLE TAP DETECTED
                    ntripConfigLayout.setVisibility(View.GONE);
                }

                lastTap = now;
            }
        };
        txtLat.setOnClickListener(v -> {
            tapListener.onClick(v);
            doubleTapListener.onClick(v);
        });

        txtLon.setOnClickListener(v -> {
            tapListener.onClick(v);
            doubleTapListener.onClick(v);
        });
        etHost = findViewById(R.id.etHost);
        etPort = findViewById(R.id.etPort);
        etMount = findViewById(R.id.etMount);
        etUser = findViewById(R.id.etUser);
        etPass = findViewById(R.id.etPass);
        SharedPreferences prefs = getSharedPreferences("ntrip", MODE_PRIVATE);

        etHost.setText(prefs.getString("host", ""));
        etPort.setText(String.valueOf(prefs.getInt("port", 2101)));
        etMount.setText(prefs.getString("mount", ""));
        etUser.setText(prefs.getString("user", ""));
        etPass.setText(prefs.getString("pass", ""));
        deviceList.setOnItemClickListener((p, v, pos, id) -> {
            selectedDevice = deviceObjects.get(pos);
            Toast.makeText(this, "Selected: " + selectedDevice.getName(), Toast.LENGTH_SHORT).show();
        });

        requestLocationPermission();
        autoConnectNtrip();
        String token = getTokenFromViewer();
    }

    @Override
    protected void onResume() {
        super.onResume();
        detectUsbDevices();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();

        try {
            unregisterReceiver(usbReceiver);
        } catch (Exception ignored) {}

        Log.d("MAIN_ACTIVITY", "onDestroy called");
    }

    // ===================== USB =====================

    private void detectUsbDevices() {
        UsbManager usbManager = (UsbManager) getSystemService(Context.USB_SERVICE);

        for (UsbDevice device : usbManager.getDeviceList().values()) {
            if (usbManager.hasPermission(device)) {
                connectUsbDevice(device);
            } else {
                requestUsbPermission(device);
            }
            break;
        }
    }

    private void requestUsbPermission(UsbDevice device) {
        UsbManager usbManager = (UsbManager) getSystemService(Context.USB_SERVICE);

        PendingIntent pi = PendingIntent.getBroadcast(
                this, 0,
                new Intent(ACTION_USB_PERMISSION).setPackage(getPackageName()),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        usbManager.requestPermission(device, pi);
    }

    private final BroadcastReceiver usbReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (ACTION_USB_PERMISSION.equals(intent.getAction())) {
                UsbDevice device = intent.getParcelableExtra(UsbManager.EXTRA_DEVICE);
                if (intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)) {
                    connectUsbDevice(device);
                }
            }
        }
    };

    private void connectUsbDevice(UsbDevice device) {
        UsbManager manager = (UsbManager) getSystemService(Context.USB_SERVICE);
        UsbSerialDriver driver = UsbSerialProber.getDefaultProber().probeDevice(device);
        if (driver == null) return;

        UsbDeviceConnection connection = manager.openDevice(device);
        if (connection == null) return;

        usbPort = driver.getPorts().get(0);

        try {
            usbPort.open(connection);
            usbPort.setParameters(115200, 8, 1, 0);

            runOnUiThread(() -> {
                txtConnection.setText("USB CONNECTED");
                txtConnection.setTextColor(0xFF2196F3);
                updateConnectionUI(true);
            });
            if (!loadNtripConfig()) return;

//            startNtripClient();
            startUsbReading();
        } catch (Exception ignored) {}
    }

    private void startUsbReading() {
        new Thread(() -> {
            byte[] buffer = new byte[1024];
            StringBuilder sb = new StringBuilder();

            while (true) {
                try {
                    int len = usbPort.read(buffer, 1000);
                    if (len > 0) {
                        sb.append(new String(buffer, 0, len));

                        int idx;
                        while ((idx = sb.indexOf("\n")) != -1) {
                            String line = sb.substring(0, idx).trim();
                            sb.delete(0, idx + 1);
                            processNMEA(line);
                        }
                    }
                } catch (Exception e) {
                    runOnUiThread(() -> {
                        txtConnection.setText("USB DISCONNECTED");
                        updateConnectionUI(false);
                    });
                    break;
                }
            }
        }).start();
    }

    // ===================== BLUETOOTH =====================

    private void scanDevices() {
        if (!hasBluetoothPermission()) {
            requestBluetoothPermission();
            return;
        }

        deviceNames.clear();
        deviceObjects.clear();

        for (BluetoothDevice d : bluetoothAdapter.getBondedDevices()) {
            if (d.getName() != null && d.getName().startsWith("TECHNO")) {
                deviceNames.add(d.getName());
                deviceObjects.add(d);
            }
        }

        adapter.notifyDataSetChanged();
    }

    private void connectBluetooth() {
        if (selectedDevice == null) return;

        if (!loadNtripConfig()) return;   // 🔥 ADD THIS

        new Thread(() -> {
            try {
                BluetoothSocket tmp = selectedDevice.createRfcommSocketToServiceRecord(
                        UUID.fromString("00001101-0000-1000-8000-00805F9B34FB"));

                tmp.connect();
                socket = tmp;
                inputStream = socket.getInputStream();

                runOnUiThread(() -> {
                    txtConnection.setText("BT CONNECTED");
                    txtConnection.setTextColor(0xFF2196F3);
                    updateConnectionUI(true);
                });
                String token = getTokenFromViewer();

                if (token != null) {

                    Map<String, String> body = new HashMap<>();
                    body.put("deviceId", selectedDevice.getName());
                    body.put("deviceName", selectedDevice.getName());

                    DeviceService api = RetrofitClient.getInstance().create(DeviceService.class);

                    api.connectDevice("Bearer " + token, body)
                            .enqueue(new Callback<Void>() {
                                @Override
                                public void onResponse(Call<Void> call, Response<Void> response) {
                                    Log.d("DEVICE_CONNECT", "Backend connected");
                                }

                                @Override
                                public void onFailure(Call<Void> call, Throwable t) {
                                    Log.e("DEVICE_CONNECT", "Fail: " + t.getMessage());
                                }
                            });
                }

                startReading();
//                startNtripClient();   // now uses dynamic config
                startReading();

            } catch (Exception ignored) {}
        }).start();
    }

    private void startReading() {
        new Thread(() -> {
            byte[] buffer = new byte[1024];
            StringBuilder sb = new StringBuilder();

            while (true) {
                try {
                    int bytes = inputStream.read(buffer);
                    sb.append(new String(buffer, 0, bytes));

                    int idx;
                    while ((idx = sb.indexOf("\n")) != -1) {
                        String line = sb.substring(0, idx).trim();
                        Log.d("NMEA_THREAD", line);
                        sb.delete(0, idx + 1);
                        processNMEA(line);
                    }
                } catch (Exception e) {
                    break;
                }
            }
        }).start();
    }

    private void disconnectBluetooth() {

        String token = getTokenFromViewer();

        if (token != null && selectedDevice != null) {

            Map<String, String> body = new HashMap<>();
            body.put("deviceId", selectedDevice.getName());

            DeviceService api = RetrofitClient.getInstance().create(DeviceService.class);

            api.disconnectDevice("Bearer " + token, body)
                    .enqueue(new Callback<Void>() {
                        @Override
                        public void onResponse(Call<Void> call, Response<Void> response) {
                            Log.d("DEVICE_DISCONNECT", "Backend disconnected");
                        }

                        @Override
                        public void onFailure(Call<Void> call, Throwable t) {
                            Log.e("DEVICE_DISCONNECT", "Fail");
                        }
                    });
        }

        try {
            if (socket != null) socket.close();
        } catch (Exception ignored) {}

        runOnUiThread(() -> {
            txtConnection.setText("DISCONNECTED");
            txtConnection.setTextColor(0xFFFF5252);
            updateConnectionUI(false);
        });
    }

    // ===================== NTRIP =====================

    private void startNtripClient() {
        new Thread(() -> {
            try {
                ntripSocket = new Socket(ntripHost, ntripPort);
                ntripOut = ntripSocket.getOutputStream();
                ntripIn = ntripSocket.getInputStream();

                String auth = Base64.encodeToString(
                        (ntripUser + ":" + ntripPass).getBytes(),
                        Base64.NO_WRAP
                );

                String req = "GET /" + ntripMount + " HTTP/1.0\r\n" +
                        "Authorization: Basic " + auth + "\r\n\r\n";

                ntripOut.write(req.getBytes());
                ntripOut.flush();

                startRtcmReader();
                runOnUiThread(() -> {
                    txtNtripStatus.setText("NTRIP: CONNECTED");
                    txtNtripStatus.setTextColor(0xFF4CAF50); // green
                    isNtripConnected = true;
                });
            } catch (Exception e) {
                Log.e("NTRIP", "Fail", e);
                runOnUiThread(() -> {
                    txtNtripStatus.setText("NTRIP: FAILED");
                    txtNtripStatus.setTextColor(0xFFFF5252); // red
                    isNtripConnected = false;
                    scheduleReconnect();
                });
            }
        }).start();
    }

    private void startRtcmReader() {
        new Thread(() -> {
            byte[] buffer = new byte[1024];

            while (true) {
                try {
                    int len = ntripIn.read(buffer);
                    if (len > 0) sendRtcmToDevice(buffer, len);
                }
                catch (Exception e) {
                    Log.e("NTRIP", "Connection lost");

                    isNtripConnected = false;

                    runOnUiThread(() -> {
                        txtNtripStatus.setText("NTRIP: DISCONNECTED");
                        txtNtripStatus.setTextColor(0xFFFF5252);
                    });

                    scheduleReconnect();
                    break;
                }
            }
        }).start();
    }

    private void sendRtcmToDevice(byte[] data, int len) {
        try {
            if (socket != null && socket.isConnected()) {
                socket.getOutputStream().write(data, 0, len);
            }
            if (usbPort != null) {
                usbPort.write(data, 1000);
            }
        } catch (Exception ignored) {}
    }

    private void sendGgaToNtrip(String gga) {
        try {
            long now = System.currentTimeMillis();
            if (now - lastGgaTime < 1000) return;

            lastGgaTime = now;

            if (ntripOut != null) {
                ntripOut.write((gga + "\r\n").getBytes());
                ntripOut.flush();
            }
        } catch (Exception ignored) {}
    }

    // ===================== NMEA =====================
    private boolean isValidGGA(String[] p) {
        if (p.length < 10) return false;

        if (p[2].isEmpty() || p[3].isEmpty()) return false;

        if (!p[3].equals("N") && !p[3].equals("S")) return false;
        if (!p[5].equals("E") && !p[5].equals("W")) return false;

        return true;
    }

    private int safeParseInt(String val) {
        try {
            return Integer.parseInt(val);
        } catch (Exception e) {
            return -1;
        }
    }
    private void processNMEA(String line) {

        if (!(line.startsWith("$GPGGA") || line.startsWith("$GNGGA"))) return;

        String[] p = line.split(",");
        Log.d("RAW_NMEA", line);
        // ✅ VALIDATION FIRST (CRITICAL)
        if (!isValidGGA(p)) {
            Log.e("NMEA", "❌ Corrupted skipped: " + line);
            return;
        }

        sendGgaToNtrip(line);

        try {
            double lat = convertToDecimal(p[2], p[3]);
            double lon = convertToDecimal(p[4], p[5]);

            // ✅ FILTER INVALID COORDINATES
            if (lat == 0 || lon == 0 || Math.abs(lat) < 1 || Math.abs(lon) < 1) {
                Log.e("NMEA", "❌ Invalid coords skipped");
                return;
            }

            int fix = safeParseInt(p[6]);
            int sat = safeParseInt(p[7]);

            // ✅ FILTER INVALID FIX
            if (fix < 0 || fix > 5) {
                Log.e("NMEA", "❌ Invalid fix skipped: " + fix);
                return;
            }

            sendToMockService(lat, lon);

            runOnUiThread(() -> {
                txtFix.setText("FIX: " + fix);
                txtSat.setText("SAT: " + sat);
                txtLat.setText(String.format("Lat: %.6f", lat));
                txtLon.setText(String.format("Lon: %.6f", lon));
            });

        } catch (Exception e) {
            Log.e("NMEA", "❌ Parse error: " + line);
        }
    }

    private double convertToDecimal(String value, String direction) {
        double val = Double.parseDouble(value);
        int deg = (int)(val / 100);
        double min = val - (deg * 100);
        double dec = deg + (min / 60.0);
        if (direction.equals("S") || direction.equals("W")) dec *= -1;
        return dec;
    }

    // ===================== MOCK =====================

    private void sendToMockService(double lat, double lon) {

        MockLocationService.latestLat = lat;
        MockLocationService.latestLon = lon;

        Log.d("MOCK_SEND", "Updated static coordinates");
    }

    private void startMockService() {

        Intent intent = new Intent(this, MockLocationService.class);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent);
        } else {
            startService(intent);
        }
    }

    // ===================== PERMISSIONS =====================

    private void requestLocationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M &&
                checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                        != PackageManager.PERMISSION_GRANTED) {

            requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION}, 200);
        }
    }

    private boolean hasBluetoothPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)
                    == PackageManager.PERMISSION_GRANTED;
        }
        return true;
    }

    private void requestBluetoothPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT}, 1);
        }
    }
    private boolean loadNtripConfig() {
        try {
            ntripHost = etHost.getText().toString().trim();
            ntripMount = etMount.getText().toString().trim();
            ntripUser = etUser.getText().toString().trim();
            ntripPass = etPass.getText().toString().trim();

            String portStr = etPort.getText().toString().trim();
            if (portStr.isEmpty()) {
                Toast.makeText(this, "Enter port", Toast.LENGTH_SHORT).show();
                return false;
            }

            ntripPort = Integer.parseInt(portStr);

            if (ntripHost.isEmpty() || ntripMount.isEmpty()) {
                Toast.makeText(this, "Enter NTRIP details", Toast.LENGTH_SHORT).show();
                return false;
            }
            SharedPreferences prefs = getSharedPreferences("ntrip", MODE_PRIVATE);
            prefs.edit()
                    .putString("host", ntripHost)
                    .putInt("port", ntripPort)
                    .putString("mount", ntripMount)
                    .putString("user", ntripUser)
                    .putString("pass", ntripPass)
                    .apply();
            return true;

        } catch (Exception e) {
            Toast.makeText(this, "Invalid NTRIP config", Toast.LENGTH_SHORT).show();
            return false;
        }
    }
    private void autoConnectNtrip() {
        SharedPreferences prefs = getSharedPreferences("ntrip", MODE_PRIVATE);

        String host = prefs.getString("host", "");

        if (host.isEmpty()) {
            Log.d("NTRIP", "No saved config, skipping auto connect");
            return;
        }

        ntripHost = host;
        ntripPort = prefs.getInt("port", 2101);
        ntripMount = prefs.getString("mount", "");
        ntripUser = prefs.getString("user", "");
        ntripPass = prefs.getString("pass", "");

        txtNtripStatus.setText("NTRIP: AUTO CONNECTING...");
        txtNtripStatus.setTextColor(0xFFFFA000);

        startNtripClient();
    }
    private String getTokenFromViewer() {
        Log.e("RTK_TOKEN", "METHOD CALLED");   // 🔥 ADD THIS

        try {
            Uri uri = Uri.parse("content://com.technotrendz.inavixviewer.tokenprovider/token");

            Cursor cursor = getContentResolver().query(uri, null, null, null, null);

            if (cursor != null && cursor.moveToFirst()) {
                String token = cursor.getString(0);
                cursor.close();

                Log.e("RTK_TOKEN", "Received token: " + token);
                return token;
            }

            Log.e("RTK_TOKEN", "Cursor null or empty");

        } catch (Exception e) {
            Log.e("RTK_TOKEN", "Error: " + e.getMessage());
        }

        return null;
    }
    private void showTutorial() {

        String tutorial =
                "INAVIX RTK QUICK GUIDE\n\n" +

                        "1. Enable Mock Location\n" +
                        "• Developer Options → Select Mock Location App → Inavix RTK\n\n" +

                        "2. Connect GNSS Device\n" +
                        "• Bluetooth: Scan → Select TECHNO device → Connect\n" +
                        "• USB: Connect OTG cable\n\n" +

                        "3. Configure NTRIP\n" +
                        "• Tap latitude/longitude 5 times to OPEN NTRIP settings\n" +
                        "• Double tap latitude/longitude to CLOSE NTRIP settings\n\n" +

                        "4. RTK Status\n" +
                        "• FIX 4 = RTK FIX\n" +
                        "• FIX 5 = FLOAT\n\n" +

                        "5. Open Maps/Survey Apps\n" +
                        "• Google Maps, SW Maps, QField etc.\n\n" +

                        "6. Troubleshooting\n" +
                        "• No FIX → Check internet/NTRIP\n" +
                        "• No movement → Reconnect GNSS\n" +
                        "• USB issue → Reconnect cable";

        ScrollView scrollView = new ScrollView(this);

        TextView tv = new TextView(this);

        tv.setText(tutorial);

        tv.setPadding(50, 50, 50, 50);

        tv.setTextSize(16);

        tv.setLineSpacing(12f, 1.1f);

        tv.setTextColor(0xFFFFFFFF);
        scrollView.addView(tv);
        androidx.appcompat.app.AlertDialog dialog =
                new androidx.appcompat.app.AlertDialog.Builder(this)
                        .setTitle("📘 Inavix RTK Guide")
                        .setView(scrollView)
                        .setPositiveButton("OK", null)
                        .create();

        dialog.show();

        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(
                    new android.graphics.drawable.ColorDrawable(0xFF000000)
            );
        }
    }
}