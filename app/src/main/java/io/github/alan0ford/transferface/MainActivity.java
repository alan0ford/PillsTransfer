/*
 * PillsTransfer - sends watch faces to the Xiaomi Smart Band 10 and 11.
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package io.github.alan0ford.transferface;

import android.Manifest;
import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothSocket;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.view.WindowManager;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.ImageView;
import android.widget.PopupMenu;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import java.io.IOException;
import java.security.SecureRandom;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

import io.github.alan0ford.transferface.core.BinCheck;
import io.github.alan0ford.transferface.core.Hex;
import io.github.alan0ford.transferface.core.Messages;
import io.github.alan0ford.transferface.core.Preview;
import io.github.alan0ford.transferface.core.Session;
import io.github.alan0ford.transferface.core.SessionException;

/** The only working screen: band, file, Mi Fitness, send, log. */
public final class MainActivity extends Activity {
    private static final int REQ_PERMISSION = 1;
    private static final int REQ_PICK_BIN = 2;
    private static final UUID SERIAL_PORT = UUID.fromString("00001101-0000-1000-8000-00805f9b34fb");
    private static final String[] MI_FITNESS = {"com.xiaomi.wearable", "com.mi.health"};
    private static final int MAX_LOG_LINES = 600;

    private Store store;
    private Spinner bandSpinner;
    private TextView bandStatus;
    private TextView fileInfo;
    private TextView fileCheck;
    private TextView miFitStatus;
    private TextView status;
    private TextView logView;
    private Button permissionButton;
    private Button keysButton;
    private Button pickButton;
    private Button miFitButton;
    private Button sendButton;
    private ImageView preview;
    private CheckBox optDetails;
    private ProgressBar progress;
    private ScrollView scroll;

    private final List<BluetoothDevice> devices = new ArrayList<>();
    private Uri fileUri;
    private boolean filePersistent;
    private byte[] fileBytes;
    private BinCheck.Result fileResult;
    private String fileName = "";
    private final List<LogLine> log = new ArrayList<>();
    private volatile Worker worker;

    private static final class LogLine {
        final String text;
        final boolean debug;

        LogLine(final String text, final boolean debug) {
            this.text = text;
            this.debug = debug;
        }
    }

    // ------------------------------------------------------------------ life cycle

    @Override
    protected void onCreate(final Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.activity_main);
        Ui.edgeToEdge(this, findViewById(R.id.root));
        store = new Store(this);

        bandSpinner = findViewById(R.id.band_spinner);
        bandStatus = findViewById(R.id.band_status);
        permissionButton = findViewById(R.id.permission_button);
        keysButton = findViewById(R.id.keys_button);
        pickButton = findViewById(R.id.pick_button);
        fileInfo = findViewById(R.id.file_info);
        fileCheck = findViewById(R.id.file_check);
        preview = findViewById(R.id.preview);
        miFitStatus = findViewById(R.id.mifit_status);
        miFitButton = findViewById(R.id.mifit_button);
        sendButton = findViewById(R.id.send_button);
        progress = findViewById(R.id.progress);
        status = findViewById(R.id.status);
        optDetails = findViewById(R.id.opt_details);
        logView = findViewById(R.id.log);
        scroll = findViewById(R.id.scroll);

        optDetails.setChecked(store.option("details", false));
        optDetails.setOnCheckedChangeListener((b, on) -> {
            store.setOption("details", on);
            renderLog();
        });

        findViewById(R.id.menu).setOnClickListener(this::showMenu);
        permissionButton.setOnClickListener(v -> requestBluetoothPermission());
        keysButton.setOnClickListener(v -> startActivity(new Intent(this, KeysActivity.class)));
        pickButton.setOnClickListener(v -> pickFile());
        miFitButton.setOnClickListener(v -> openMiFitness());
        sendButton.setOnClickListener(v -> onSendPressed());
        findViewById(R.id.copy_log).setOnClickListener(v -> copyLog());
        updateSendButton();
        bandSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(final AdapterView<?> parent, final View view, final int pos, final long id) {
                if (pos >= 0 && pos < devices.size()) {
                    store.setLastDevice(devices.get(pos).getAddress());
                }
                showKeyStatus();
            }

            @Override
            public void onNothingSelected(final AdapterView<?> parent) {
                showKeyStatus();
            }
        });

        if (!handleIntent(getIntent())) {
            final String last = store.lastFile();
            if (!last.isEmpty()) {
                loadFile(Uri.parse(last), true, false);
            }
        }
        if (!hasBluetoothPermission()) {
            requestBluetoothPermission();
        }
    }

    @Override
    protected void onNewIntent(final Intent intent) {
        super.onNewIntent(intent);
        handleIntent(intent);
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshDevices();
        refreshMiFitness();
    }

    @Override
    protected void onDestroy() {
        if (isFinishing() && worker != null) {
            worker.cancel();
        }
        super.onDestroy();
    }

    private void showMenu(final View anchor) {
        final PopupMenu menu = new PopupMenu(this, anchor);
        menu.getMenu().add(0, 1, 0, R.string.menu_import);
        menu.getMenu().add(0, 2, 1, R.string.menu_keys);
        menu.getMenu().add(0, 3, 2, R.string.menu_instructions);
        menu.setOnMenuItemClickListener(item -> {
            switch (item.getItemId()) {
                case 1:
                    startActivity(new Intent(this, KeysActivity.class).putExtra(KeysActivity.EXTRA_IMPORT, true));
                    return true;
                case 2:
                    startActivity(new Intent(this, KeysActivity.class));
                    return true;
                case 3:
                    startActivity(new Intent(this, InstructionsActivity.class));
                    return true;
                default:
                    return false;
            }
        });
        menu.show();
    }

    // ------------------------------------------------------------------ band

    private boolean hasBluetoothPermission() {
        return checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED;
    }

    private void requestBluetoothPermission() {
        requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT}, REQ_PERMISSION);
    }

    @Override
    public void onRequestPermissionsResult(final int requestCode, final String[] permissions, final int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == REQ_PERMISSION) {
            refreshDevices();
        }
    }

    private BluetoothAdapter adapter() {
        final BluetoothManager m = getSystemService(BluetoothManager.class);
        return m == null ? null : m.getAdapter();
    }

    private void refreshDevices() {
        devices.clear();
        final List<String> labels = new ArrayList<>();
        final BluetoothAdapter adapter = adapter();
        permissionButton.setVisibility(View.GONE);
        if (!hasBluetoothPermission()) {
            permissionButton.setVisibility(View.VISIBLE);
        } else if (adapter != null && adapter.isEnabled()) {
            try {
                final Set<BluetoothDevice> bonded = adapter.getBondedDevices();
                if (bonded != null) {
                    devices.addAll(bonded);
                }
                Collections.sort(devices, (a, b) -> {
                    final boolean xa = name(a).startsWith("Xiaomi Smart Band");
                    final boolean xb = name(b).startsWith("Xiaomi Smart Band");
                    if (xa != xb) {
                        return xa ? -1 : 1;
                    }
                    return name(a).compareToIgnoreCase(name(b));
                });
                for (final BluetoothDevice d : devices) {
                    labels.add(name(d));
                }
            } catch (final SecurityException e) {
                devices.clear();
                labels.clear();
            }
        }
        final ArrayAdapter<String> a = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, labels);
        a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        bandSpinner.setAdapter(a);
        final String last = store.lastDevice();
        for (int i = 0; i < devices.size(); i++) {
            if (devices.get(i).getAddress().equals(last)) {
                bandSpinner.setSelection(i);
            }
        }
        showKeyStatus();
    }

    private String name(final BluetoothDevice d) {
        try {
            final String n = d.getName();
            return n == null ? d.getAddress() : n;
        } catch (final SecurityException e) {
            return d.getAddress();
        }
    }

    private BluetoothDevice selectedDevice() {
        final int pos = bandSpinner.getSelectedItemPosition();
        return pos >= 0 && pos < devices.size() ? devices.get(pos) : null;
    }

    private void showKeyStatus() {
        final BluetoothAdapter adapter = adapter();
        if (!hasBluetoothPermission()) {
            setText(bandStatus, getString(R.string.band_permission_needed), R.color.warn);
            return;
        }
        if (adapter == null || !adapter.isEnabled()) {
            setText(bandStatus, getString(R.string.bluetooth_off), R.color.warn);
            return;
        }
        final BluetoothDevice d = selectedDevice();
        if (d == null) {
            setText(bandStatus, getString(R.string.band_none), R.color.warn);
            return;
        }
        final Store.KeyEntry k = store.keyFor(name(d), d.getAddress());
        if (k == null) {
            setText(bandStatus, getString(R.string.key_missing), R.color.warn);
        } else {
            setText(bandStatus, getString(R.string.key_found, getString(R.string.keys_entry, k.label, k.tail())), R.color.ok);
        }
    }

    // ------------------------------------------------------------------ Mi Fitness

    private String miFitnessPackage() {
        for (final String p : MI_FITNESS) {
            try {
                getPackageManager().getPackageInfo(p, 0);
                return p;
            } catch (final PackageManager.NameNotFoundException ignored) {
                // try the next one
            }
        }
        return null;
    }

    private void refreshMiFitness() {
        final String pkg = miFitnessPackage();
        if (pkg == null) {
            setText(miFitStatus, getString(R.string.mifit_missing), R.color.text_soft);
            miFitButton.setVisibility(View.GONE);
            return;
        }
        miFitButton.setVisibility(View.VISIBLE);
        final boolean granted = getPackageManager().checkPermission(Manifest.permission.BLUETOOTH_CONNECT, pkg)
                == PackageManager.PERMISSION_GRANTED;
        if (granted) {
            setText(miFitStatus, getString(R.string.mifit_connected), R.color.warn);
        } else {
            setText(miFitStatus, getString(R.string.mifit_detached), R.color.ok);
        }
    }

    private void openMiFitness() {
        final String pkg = miFitnessPackage();
        if (pkg != null) {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", pkg, null)));
        }
    }

    // ------------------------------------------------------------------ file

    private boolean handleIntent(final Intent intent) {
        if (intent == null) {
            return false;
        }
        Uri uri = null;
        if (Intent.ACTION_VIEW.equals(intent.getAction())) {
            uri = intent.getData();
        } else if (Intent.ACTION_SEND.equals(intent.getAction())) {
            uri = streamExtra(intent);
        }
        if (uri == null) {
            return false;
        }
        loadFile(uri, false, true);
        return true;
    }

    @SuppressWarnings("deprecation")
    private static Uri streamExtra(final Intent intent) {
        if (Build.VERSION.SDK_INT >= 33) {
            return intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri.class);
        }
        return intent.getParcelableExtra(Intent.EXTRA_STREAM);
    }

    private void pickFile() {
        final Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        startActivityForResult(i, REQ_PICK_BIN);
    }

    @Override
    protected void onActivityResult(final int requestCode, final int resultCode, final Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PICK_BIN && resultCode == RESULT_OK && data != null && data.getData() != null) {
            final Uri uri = data.getData();
            boolean persistent = false;
            try {
                getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                persistent = true;
            } catch (final SecurityException ignored) {
                // the file can be used now, but not after a restart
            }
            loadFile(uri, persistent, true);
        }
    }

    /** Reads and checks a file in the background. */
    private void loadFile(final Uri uri, final boolean persistent, final boolean report) {
        new Thread(() -> {
            byte[] bytes = null;
            String problem = null;
            try {
                bytes = Ui.read(this, uri, BinCheck.MAX_SIZE);
            } catch (final IOException | SecurityException e) {
                problem = String.valueOf(e.getMessage());
            }
            final String name = Ui.displayName(this, uri);
            final byte[] b = bytes;
            final Bitmap image = b == null ? null : previewOf(b);
            final String p = problem;
            runOnUiThread(() -> {
                if (b == null) {
                    if (persistent && uri.toString().equals(store.lastFile()) && !report) {
                        store.setLastFile("");   // the remembered file is gone
                        return;
                    }
                    setText(fileInfo, getString(R.string.err_file_unreadable, p), R.color.error);
                    fileCheck.setVisibility(View.GONE);
                    preview.setVisibility(View.GONE);
                    fileBytes = null;
                    fileResult = null;
                    updateSendButton();
                    return;
                }
                fileUri = uri;
                filePersistent = persistent;
                store.setLastFile(persistent ? uri.toString() : "");
                showFile(name, b, BinCheck.check(b), image);
            });
        }, "PillsTransfer-file").start();
    }

    /** The first face's preview as a bitmap, or null when the file has none that can be read. */
    private static Bitmap previewOf(final byte[] bin) {
        try {
            final Preview p = Preview.of(bin);
            if (p == null || p.width <= 0 || p.height <= 0) {
                return null;
            }
            return Bitmap.createBitmap(p.argb, p.width, p.height, Bitmap.Config.ARGB_8888);
        } catch (final RuntimeException e) {
            return null;
        }
    }

    private void showFile(final String name, final byte[] bytes, final BinCheck.Result r, final Bitmap image) {
        fileName = name;
        fileBytes = bytes;
        fileResult = r;
        if (image != null) {
            preview.setImageBitmap(image);
            preview.setVisibility(View.VISIBLE);
        } else {
            preview.setImageDrawable(null);
            preview.setVisibility(View.GONE);
        }
        final String faceName = r.translatedName ? getString(R.string.file_name_translated) : r.name;
        final String title = faceName.isEmpty() ? name : faceName + "  (" + name + ")";
        setText(fileInfo, r.ok() || !r.id.isEmpty()
                ? getString(R.string.file_info, title, r.id.isEmpty() ? "?" : r.id, Texts.size(r.size),
                String.format(Locale.ROOT, "%04X", r.format), r.faces)
                : name, R.color.text);
        final StringBuilder sb = new StringBuilder();
        if (r.issues.isEmpty()) {
            sb.append(getString(R.string.check_ok));
        } else {
            sb.append(getString(r.ok() ? R.string.check_warnings : R.string.check_errors));
            for (final BinCheck.Issue i : r.issues) {
                sb.append("\n• ").append(Texts.problem(this, i));
            }
        }
        setText(fileCheck, sb.toString(), !r.ok() ? R.color.error : r.issues.isEmpty() ? R.color.ok : R.color.warn);
        fileCheck.setVisibility(View.VISIBLE);
        updateSendButton();
    }

    /** Step 2 can start only after a file has passed the check in step 1. */
    private void updateSendButton() {
        sendButton.setEnabled(worker != null || (fileBytes != null && fileResult != null && fileResult.ok()));
    }

    // ------------------------------------------------------------------ sending

    private void onSendPressed() {
        if (worker != null) {
            worker.cancel();
            return;
        }
        final BluetoothAdapter adapter = adapter();
        if (!hasBluetoothPermission()) {
            requestBluetoothPermission();
            return;
        }
        if (adapter == null || !adapter.isEnabled()) {
            fail(getString(R.string.bluetooth_off));
            return;
        }
        final BluetoothDevice device = selectedDevice();
        if (device == null) {
            fail(getString(R.string.err_no_device));
            return;
        }
        final Store.KeyEntry key = store.keyFor(name(device), device.getAddress());
        if (key == null) {
            fail(getString(R.string.err_no_key));
            return;
        }
        if (fileBytes == null || fileResult == null) {
            fail(getString(R.string.err_no_file));
            return;
        }
        final Session.Options options = new Session.Options();   // the band activates a new face itself
        log.clear();
        final List<byte[]> keys = new ArrayList<>();
        final List<String> keyTexts = new ArrayList<>();
        for (final Store.KeyEntry e : store.keysFor(name(device), device.getAddress())) {
            final byte[] k = Hex.parse(e.key);
            if (k != null && k.length == 16) {
                keys.add(k);
                keyTexts.add(e.key);
            }
        }
        worker = new Worker(device, name(device), keys, keyTexts, options,
                filePersistent ? fileUri : null, fileName, fileBytes);
        setBusy(true);
        worker.start();
    }

    private void setBusy(final boolean busy) {
        sendButton.setText(busy ? R.string.cancel_button : R.string.send_button);
        pickButton.setEnabled(!busy);
        keysButton.setEnabled(!busy);
        bandSpinner.setEnabled(!busy);
        progress.setVisibility(busy ? View.VISIBLE : View.GONE);
        progress.setProgress(0);
        updateSendButton();
        if (busy) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
    }

    private void fail(final String text) {
        setText(status, text, R.color.error);
        addLog("✗ " + text, false);
    }

    /** Connects and runs the session on its own thread. */
    private final class Worker extends Thread implements Session.Listener {
        private final BluetoothDevice device;
        private final String deviceName;
        private final List<byte[]> keys;
        private final List<String> keyTexts;
        private final Session.Options options;
        private final Uri reread;
        private final String name;
        private final byte[] checked;
        private byte[] bytes;
        private volatile BluetoothSocket socket;
        private volatile Session session;
        private volatile boolean cancelled;

        Worker(final BluetoothDevice device, final String deviceName, final List<byte[]> keys,
               final List<String> keyTexts, final Session.Options options,
               final Uri reread, final String name, final byte[] bytes) {
            super("PillsTransfer-send");
            this.device = device;
            this.deviceName = deviceName;
            this.keys = keys;
            this.keyTexts = keyTexts;
            this.options = options;
            this.reread = reread;
            this.name = name;
            this.bytes = bytes;
            this.checked = bytes;
        }

        void cancel() {
            cancelled = true;
            final Session s = session;
            if (s != null) {
                s.cancel();
            }
            closeSocket();
        }

        private void closeSocket() {
            final BluetoothSocket s = socket;
            if (s != null) {
                try {
                    s.close();
                } catch (final IOException ignored) {
                    // closing anyway
                }
            }
        }

        @Override
        public void run() {
            boolean ok = false;
            try {
                // the file may have been compiled again since it was chosen
                if (reread != null) {
                    try {
                        bytes = Ui.read(MainActivity.this, reread, BinCheck.MAX_SIZE);
                    } catch (final IOException | SecurityException e) {
                        post(getString(R.string.err_file_unreadable, String.valueOf(e.getMessage())), R.color.error, false);
                        return;
                    }
                    if (!Arrays.equals(bytes, checked)) {
                        // compiled again since step 1: show the new check and let the user look first
                        final byte[] b = bytes;
                        final BinCheck.Result fresh = BinCheck.check(b);
                        final Bitmap image = previewOf(b);
                        runOnUiThread(() -> showFile(name, b, fresh, image));
                        post(getString(fresh.ok() ? R.string.file_changed : R.string.err_file_bad),
                                fresh.ok() ? R.color.warn : R.color.error, false);
                        return;
                    }
                }
                final BinCheck.Result check = BinCheck.check(bytes);
                if (!check.ok()) {
                    post(getString(R.string.err_file_bad), R.color.error, false);
                    return;
                }
                post(getString(R.string.status_connecting, deviceName), R.color.text, false);
                final BluetoothSocket s;
                try {
                    s = device.createRfcommSocketToServiceRecord(SERIAL_PORT);
                    socket = s;
                    s.connect();
                } catch (final IOException | SecurityException e) {
                    onDebug("connect: " + e.getMessage());
                    post(getString(cancelled ? R.string.err_cancelled : R.string.status_connect_failed),
                            R.color.error, false);
                    return;
                }
                if (cancelled) {
                    throw new SessionException(SessionException.Code.CANCELLED, "");
                }
                final String lang = Locale.getDefault().getLanguage();
                final Session.PhoneInfo phone = new Session.PhoneInfo(Build.VERSION.SDK_INT, Build.MODEL,
                        (lang.length() >= 2 ? lang.substring(0, 2) : "EN").toUpperCase(Locale.ROOT));
                session = new Session(s.getInputStream(), s.getOutputStream(), keys, phone, options, this,
                        new SecureRandom());
                try {
                    session.install(bytes, check.id);
                } finally {
                    final int used = session.keyUsed();
                    if (used >= 0) {
                        store.setGoodKey(device.getAddress(), keyTexts.get(used));
                        runOnUiThread(MainActivity.this::showKeyStatus);
                    }
                }
                ok = true;
            } catch (final SessionException e) {
                post(cancelled ? getString(R.string.err_cancelled) : Texts.error(MainActivity.this, e),
                        R.color.error, false);
            } catch (final IOException | RuntimeException e) {
                post(getString(R.string.err_unexpected, String.valueOf(e)), R.color.error, false);
            } finally {
                closeSocket();
                final boolean done = ok;
                runOnUiThread(() -> {
                    worker = null;
                    setBusy(false);
                    refreshMiFitness();
                    if (done) {
                        setText(status, getString(R.string.step_done) + "\n" + getString(R.string.done_reminder), R.color.ok);
                        addLog("→ " + getString(R.string.done_reminder), false);
                    }
                });
            }
        }

        @Override
        public void onStep(final Session.Step step, final String detail) {
            post(Texts.step(MainActivity.this, step, detail), step == Session.Step.DONE ? R.color.ok : R.color.text, true);
        }

        @Override
        public void onProgress(final int percent) {
            runOnUiThread(() -> progress.setProgress(percent));
        }

        @Override
        public void onFaces(final List<Messages.WatchfaceInfo> faces) {
            final StringBuilder sb = new StringBuilder();
            for (final Messages.WatchfaceInfo f : faces) {
                if (sb.length() > 0) {
                    sb.append(", ");
                }
                sb.append(f.name.isEmpty() ? f.id : f.name);
                if (f.active) {
                    sb.append(" ★");
                }
            }
            final String text = getString(R.string.faces_on_band, sb.toString());
            runOnUiThread(() -> addLog(text, false));
        }

        @Override
        public void onDebug(final String line) {
            runOnUiThread(() -> addLog(line, true));
        }

        /** Shows a line in the status and in the log. */
        private void post(final String text, final int color, final boolean step) {
            runOnUiThread(() -> {
                setText(status, text, color);
                addLog((color == R.color.error ? "✗ " : step ? "" : "· ") + text, false);
            });
        }
    }

    // ------------------------------------------------------------------ log

    /** Copies the whole log, technical details included, so it can be pasted in a message. */
    private void copyLog() {
        final StringBuilder sb = new StringBuilder();
        for (final LogLine l : log) {
            sb.append(l.debug ? "   " : "").append(l.text).append('\n');
        }
        final ClipboardManager cm = getSystemService(ClipboardManager.class);
        if (cm == null || sb.length() == 0) {
            return;
        }
        cm.setPrimaryClip(ClipData.newPlainText("PillsTransfer log", sb.toString()));
        if (Build.VERSION.SDK_INT < 33) {   // from Android 13 the system shows its own notice
            Toast.makeText(this, R.string.log_copied, Toast.LENGTH_SHORT).show();
        }
    }

    private void addLog(final String text, final boolean debug) {
        final String time = new SimpleDateFormat("HH:mm:ss", Locale.ROOT).format(new Date());
        log.add(new LogLine(time + "  " + text, debug));
        while (log.size() > MAX_LOG_LINES) {
            log.remove(0);
        }
        renderLog();
    }

    private void renderLog() {
        final boolean details = optDetails.isChecked();
        final StringBuilder sb = new StringBuilder();
        for (final LogLine l : log) {
            if (!l.debug || details) {
                if (sb.length() > 0) {
                    sb.append('\n');
                }
                sb.append(l.debug ? "   " : "").append(l.text);
            }
        }
        logView.setText(sb.toString());
        if (worker != null) {
            scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
        }
    }

    private void setText(final TextView view, final String text, final int color) {
        view.setText(text);
        view.setTextColor(getColor(color));
    }
}
