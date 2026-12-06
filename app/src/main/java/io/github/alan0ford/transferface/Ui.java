/*
 * PillsTransfer - sends watch faces to the Xiaomi Smart Band 10 and 11.
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package io.github.alan0ford.transferface;

import android.app.Activity;
import android.content.Context;
import android.database.Cursor;
import android.graphics.Insets;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.view.View;
import android.view.WindowInsets;
import android.widget.TextView;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;

/** Small helpers shared by the screens. */
final class Ui {
    private Ui() {
    }

    /** Draws under the system bars and keeps the content clear of them (all Android versions). */
    static void edgeToEdge(final Activity activity, final View root) {
        activity.getWindow().setDecorFitsSystemWindows(false);
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            final Insets bars = insets.getInsets(WindowInsets.Type.systemBars()
                    | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return WindowInsets.CONSUMED;
        });
    }

    /** The title bar of the secondary screens (layout title_bar). */
    static void titleBar(final Activity activity, final int title) {
        ((TextView) activity.findViewById(R.id.title)).setText(title);
        activity.findViewById(R.id.back).setOnClickListener(v -> activity.finish());
    }

    /** Reads a document, refusing files above the limit. */
    static byte[] read(final Context context, final Uri uri, final long limit) throws IOException {
        try (InputStream in = context.getContentResolver().openInputStream(uri)) {
            if (in == null) {
                throw new IOException("no data");
            }
            final ByteArrayOutputStream out = new ByteArrayOutputStream();
            final byte[] buf = new byte[64 * 1024];
            long total = 0;
            int n;
            while ((n = in.read(buf)) >= 0) {
                total += n;
                if (total > limit) {
                    throw new IOException("> " + limit / (1024 * 1024) + " MB");
                }
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        }
    }

    /** The file name shown by the document provider, or the last part of the URI. */
    static String displayName(final Context context, final Uri uri) {
        try (Cursor c = context.getContentResolver().query(uri,
                new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst() && !c.isNull(0)) {
                return c.getString(0);
            }
        } catch (final RuntimeException ignored) {
            // some providers do not answer queries
        }
        final String last = uri.getLastPathSegment();
        return last == null ? uri.toString() : last;
    }
}
