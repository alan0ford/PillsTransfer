/*
 * PillsTransfer - sends watch faces to the Xiaomi Smart Band 10 and 11.
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package io.github.alan0ford.transferface;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import io.github.alan0ford.transferface.core.Hex;
import io.github.alan0ford.transferface.core.KeyImport;

/** The band keys: import from the Mi Fitness log zip, enter by hand, delete. */
public final class KeysActivity extends Activity {
    static final String EXTRA_IMPORT = "import";
    private static final int REQ_ZIP = 1;

    private Store store;
    private LinearLayout list;
    private TextView importStatus;
    private Button importButton;

    @Override
    protected void onCreate(final Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.activity_keys);
        Ui.edgeToEdge(this, findViewById(R.id.root));
        Ui.titleBar(this, R.string.keys_title);
        store = new Store(this);
        list = findViewById(R.id.key_list);
        importStatus = findViewById(R.id.import_status);
        importButton = findViewById(R.id.import_button);
        importButton.setOnClickListener(v -> pickZip());
        findViewById(R.id.manual_button).setOnClickListener(v -> enterByHand());
        render();
        if (state == null && getIntent().getBooleanExtra(EXTRA_IMPORT, false)) {
            pickZip();
        }
    }

    private void pickZip() {
        final Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        startActivityForResult(i, REQ_ZIP);
    }

    @Override
    protected void onActivityResult(final int requestCode, final int resultCode, final Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_ZIP && resultCode == RESULT_OK && data != null && data.getData() != null) {
            importFrom(data.getData());
        }
    }

    private void importFrom(final Uri uri) {
        importButton.setEnabled(false);
        show(getString(R.string.keys_reading), R.color.text);
        new Thread(() -> {
            List<KeyImport.Found> found = null;
            String problem = null;
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                if (in == null) {
                    throw new IOException("no data");
                }
                found = KeyImport.scan(in);
            } catch (final IOException | RuntimeException e) {
                problem = String.valueOf(e.getMessage());
            }
            final List<KeyImport.Found> f = found;
            final String p = problem;
            runOnUiThread(() -> {
                importButton.setEnabled(true);
                if (f == null) {
                    show(getString(R.string.keys_read_error, p), R.color.error);
                    return;
                }
                if (f.isEmpty()) {
                    show(getString(R.string.keys_not_found), R.color.error);
                    return;
                }
                final List<String> names = new ArrayList<>();
                for (final KeyImport.Found k : f) {
                    final Store.KeyEntry e = new Store.KeyEntry();
                    e.label = k.label();
                    e.model = k.model;
                    e.did = k.did;
                    e.macTail = k.macTail;
                    e.key = k.key;
                    store.putKey(e);
                    names.add(e.label);
                }
                show(getString(R.string.keys_found, String.join(", ", names)) + "\n"
                        + getString(R.string.keys_zip_warning), R.color.ok);
                render();
            });
        }, "PillsTransfer-import").start();
    }

    private void enterByHand() {
        final LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        final int pad = Math.round(20 * getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad / 2, pad, 0);
        final EditText name = new EditText(this);
        name.setHint(R.string.keys_manual_name);
        name.setSingleLine(true);
        final EditText key = new EditText(this);
        key.setHint(R.string.keys_manual_key);
        key.setSingleLine(true);
        key.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        box.addView(name);
        box.addView(key);
        final AlertDialog dialog = new AlertDialog.Builder(this, android.R.style.Theme_Material_Light_Dialog_Alert)
                .setTitle(R.string.keys_manual)
                .setView(box)
                .setPositiveButton(R.string.ok, null)
                .setNegativeButton(R.string.cancel, null)
                .create();
        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            final byte[] k = Hex.parse(key.getText().toString());
            if (k == null || k.length != 16) {
                key.setError(getString(R.string.keys_manual_bad));
                return;
            }
            final Store.KeyEntry e = new Store.KeyEntry();
            e.label = name.getText().toString().trim();
            if (e.label.isEmpty()) {
                e.label = "Xiaomi Smart Band";
            }
            e.key = Hex.of(k).toLowerCase(Locale.ROOT);
            store.putKey(e);
            show(getString(R.string.keys_found, e.label), R.color.ok);
            render();
            dialog.dismiss();
        }));
        dialog.show();
    }

    private void render() {
        list.removeAllViews();
        final List<Store.KeyEntry> keys = store.keys();
        if (keys.isEmpty()) {
            final TextView none = new TextView(this);
            none.setText(R.string.keys_none);
            none.setTextColor(getColor(R.color.text_soft));
            none.setTextSize(15);
            list.addView(none);
            return;
        }
        for (final Store.KeyEntry e : keys) {
            final LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            final TextView label = new TextView(this);
            final StringBuilder text = new StringBuilder(getString(R.string.keys_entry, e.label, e.tail()));
            if (!e.model.isEmpty()) {
                text.append("\n").append(e.model);
            }
            label.setText(text);
            label.setTextColor(getColor(R.color.text));
            label.setTextSize(15);
            row.addView(label, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            final Button delete = new Button(this, null, 0, R.style.TF_Button);
            delete.setText(R.string.keys_delete);
            delete.setTextColor(getColor(R.color.error));
            delete.setOnClickListener(v -> new AlertDialog.Builder(this, android.R.style.Theme_Material_Light_Dialog_Alert)
                    .setMessage(getString(R.string.keys_delete_confirm, e.label))
                    .setPositiveButton(R.string.keys_delete, (d, w) -> {
                        store.removeKey(e.key);
                        render();
                    })
                    .setNegativeButton(R.string.cancel, null)
                    .show());
            row.addView(delete);
            list.addView(row);
        }
    }

    private void show(final String text, final int color) {
        importStatus.setText(text);
        importStatus.setTextColor(getColor(color));
        importStatus.setVisibility(View.VISIBLE);
    }
}
