/*
 * PillsTransfer - sends watch faces to the Xiaomi Smart Band 10 and 11.
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package io.github.alan0ford.transferface;

import android.app.Activity;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.text.Html;
import android.widget.TextView;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/** Instructions, disclaimer and licence (res/raw/instructions.html, one per language). */
public final class InstructionsActivity extends Activity {
    @Override
    protected void onCreate(final Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.activity_instructions);
        Ui.edgeToEdge(this, findViewById(R.id.root));
        Ui.titleBar(this, R.string.instructions_title);
        ((TextView) findViewById(R.id.text)).setText(Html.fromHtml(readRaw(), Html.FROM_HTML_MODE_COMPACT));
        String version = "?";
        try {
            version = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (final PackageManager.NameNotFoundException ignored) {
            // cannot happen for our own package
        }
        ((TextView) findViewById(R.id.version)).setText(getString(R.string.about_version, version));
    }

    private String readRaw() {
        try (InputStream in = getResources().openRawResource(R.raw.instructions)) {
            final ByteArrayOutputStream out = new ByteArrayOutputStream();
            final byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) >= 0) {
                out.write(buf, 0, n);
            }
            return out.toString(StandardCharsets.UTF_8.name());
        } catch (final IOException e) {
            return String.valueOf(e.getMessage());
        }
    }
}
