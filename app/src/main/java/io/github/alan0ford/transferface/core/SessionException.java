/*
 * PillsTransfer - sends watch faces to the Xiaomi Smart Band 10 and 11.
 * SPDX-License-Identifier: AGPL-3.0-or-later
 */
package io.github.alan0ford.transferface.core;

/** Why a session stopped. The app turns the code into a message in the phone's language. */
public final class SessionException extends Exception {
    private static final long serialVersionUID = 1L;

    public enum Code {
        /** The serial connection closed or failed. */
        CONNECTION_LOST,
        /** No answer to the protocol 2 session request. */
        NO_SESSION,
        /** The band's proof does not match the key: wrong key for this band. */
        WRONG_KEY,
        /** The band refused the handshake. */
        AUTH_REFUSED,
        /** No answer to a command (detail: type/subtype). */
        TIMEOUT,
        /** The band did not acknowledge a frame (detail: sequence). */
        NO_ACK,
        /** A face with the same id is on the band and replacing is off. */
        ALREADY_PRESENT,
        /** A face with the same id is on the band and cannot be removed. */
        NOT_REMOVABLE,
        /** The band refused the install (detail: status). */
        INSTALL_REFUSED,
        /** The band refused the upload (detail: error number). */
        UPLOAD_REFUSED,
        /** Upload finished but the face is not in the band's list. */
        NOT_IN_LIST,
        /** Unexpected data. */
        PROTOCOL,
        CANCELLED
    }

    public final Code code;
    public final String detail;

    public SessionException(final Code code, final String detail) {
        super(code + (detail == null || detail.isEmpty() ? "" : ": " + detail));
        this.code = code;
        this.detail = detail == null ? "" : detail;
    }
}
