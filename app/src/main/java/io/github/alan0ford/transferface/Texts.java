/*
 * PillsTransfer - sends watch faces to the Xiaomi Smart Band 10 and 11.
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package io.github.alan0ford.transferface;

import android.content.Context;

import java.util.Locale;

import io.github.alan0ford.transferface.core.BinCheck;
import io.github.alan0ford.transferface.core.Session;
import io.github.alan0ford.transferface.core.SessionException;

/** Turns the language-neutral results of the core into text in the phone's language. */
final class Texts {
    private Texts() {
    }

    static String step(final Context c, final Session.Step step, final String detail) {
        switch (step) {
            case CONNECTED:
                return c.getString(R.string.step_connected);
            case PROTOCOL:
                return c.getString(R.string.step_protocol, detail);
            case AUTHENTICATING:
                return c.getString(R.string.step_authenticating);
            case AUTHENTICATED:
                return c.getString(R.string.step_authenticated);
            case LISTING:
                return c.getString(R.string.step_listing);
            case REMOVING_OLD:
                return c.getString(R.string.step_removing, detail);
            case INSTALLING:
                return c.getString(R.string.step_installing, detail);
            case UPLOADING:
                return c.getString(R.string.step_uploading, detail);
            case WAITING_BAND:
                return c.getString(R.string.step_waiting);
            case ACTIVATING:
                return c.getString(R.string.step_activating);
            case DONE:
                return c.getString(R.string.step_done);
            default:
                return step.name();
        }
    }

    static String error(final Context c, final SessionException e) {
        final String d = e.detail;
        switch (e.code) {
            case CONNECTION_LOST:
                return c.getString(R.string.err_connection_lost);
            case NO_SESSION:
                return c.getString(R.string.err_no_session);
            case WRONG_KEY:
                return "1".equals(d) || d.isEmpty() ? c.getString(R.string.err_wrong_key)
                        : c.getString(R.string.err_wrong_keys, d);
            case AUTH_REFUSED:
                return c.getString(R.string.err_auth_refused, d);
            case TIMEOUT:
                return c.getString(R.string.err_timeout, d);
            case NO_ACK:
                return c.getString(R.string.err_no_ack, d);
            case ALREADY_PRESENT:
                return c.getString(R.string.err_already_present, d);
            case NOT_REMOVABLE:
                return c.getString(R.string.err_not_removable, d);
            case INSTALL_REFUSED:
                return c.getString(R.string.err_install_refused, d);
            case UPLOAD_REFUSED:
                return c.getString(R.string.err_upload_refused, d);
            case NOT_IN_LIST:
                return c.getString(R.string.err_not_in_list);
            case PROTOCOL:
                return c.getString(R.string.err_protocol, d);
            case CANCELLED:
                return c.getString(R.string.err_cancelled);
            default:
                return e.getMessage();
        }
    }

    static String problem(final Context c, final BinCheck.Issue i) {
        final String d = i.detail;
        switch (i.problem) {
            case NOT_WATCHFACE:
                return c.getString(R.string.bin_not_watchface);
            case ZIP_FILE:
                return c.getString(R.string.bin_zip);
            case TOO_SMALL:
                return c.getString(R.string.bin_too_small, d);
            case TOO_BIG:
                return c.getString(R.string.bin_too_big, d);
            case NO_FACES:
                return c.getString(R.string.bin_no_faces);
            case TOO_MANY_FACES:
                return c.getString(R.string.bin_too_many_faces, d);
            case NO_ID:
                return c.getString(R.string.bin_no_id);
            case BAD_ID:
                return c.getString(R.string.bin_bad_id);
            case NAME_OUTSIDE:
                return c.getString(R.string.bin_name_outside);
            case HEADERS_OUTSIDE:
                return c.getString(R.string.bin_headers_outside);
            case BAD_COUNT:
                return c.getString(R.string.bin_bad_count, d);
            case TABLE_OUTSIDE:
                return c.getString(R.string.bin_table_outside, d);
            case BLOCK_OUTSIDE:
                return c.getString(R.string.bin_block_outside, d);
            case PREVIEW_OUTSIDE:
                return c.getString(R.string.bin_preview_outside, d);
            case UNKNOWN_FORMAT:
                return c.getString(R.string.bin_unknown_format, d);
            case NOT_ZERO_AT_24:
                return c.getString(R.string.bin_not_zero_24, d);
            case UNUSUAL_MENU:
                return c.getString(R.string.bin_unusual_menu, d);
            case ID_NOT_NUMERIC:
                return c.getString(R.string.bin_id_not_numeric, d);
            case OFFICIAL_ID:
                return c.getString(R.string.bin_official_id, d);
            case EMPTY_AOD:
                return c.getString(R.string.bin_empty_aod, d);
            default:
                return i.problem.name();
        }
    }

    /** "287 KB", "1,2 MB" with the phone's decimal separator. */
    static String size(final long bytes) {
        if (bytes < 1024 * 1024) {
            return String.format(Locale.getDefault(), "%d KB", (bytes + 512) / 1024);
        }
        return String.format(Locale.getDefault(), "%.1f MB", bytes / (1024.0 * 1024.0));
    }
}
