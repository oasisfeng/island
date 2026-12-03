package com.oasisfeng.island.settings;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.Arrays;
import java.util.Locale;
import java.util.regex.Pattern;

/** Parse one CA certificate, not a key pair or a certificate bundle. */
final class WorkProfileCaCertificate {
    static final int MAX_BYTES = 1024 * 1024;
    private static final String BEGIN = "-----BEGIN CERTIFICATE-----";
    private static final String END = "-----END CERTIFICATE-----";
    private static final Pattern PEM = Pattern.compile(
            "\\A[ \\t\\r\\n]*-----BEGIN CERTIFICATE-----[ \\t\\r\\n]+"
            + "[A-Za-z0-9+/= \\t\\r\\n]+-----END CERTIFICATE-----[ \\t\\r\\n]*\\z");
    private static final char[] BASE64 =
            "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/".toCharArray();

    static X509Certificate read(final InputStream input) throws IOException, CertificateException {
        final ByteArrayOutputStream output = new ByteArrayOutputStream();
        final byte[] buffer = new byte[8192];
        int count;
        while ((count = input.read(buffer)) != -1) {
            if (count > MAX_BYTES - output.size()) throw new IOException("Certificate too large");
            output.write(buffer, 0, count);
        }
        final byte[] bytes = output.toByteArray();
        final CertificateFactory factory = CertificateFactory.getInstance("X.509");
        final X509Certificate cert = (X509Certificate) factory.generateCertificate(
                new ByteArrayInputStream(bytes));
        final byte[] der = cert.getEncoded();
        // Reject additional certificates, private keys, and trailing data. Compare PEM against
        // the canonical encoding without relying on java.util.Base64 (API 26).
        if (! Arrays.equals(bytes, der)) {
            final String text = new String(bytes, StandardCharsets.US_ASCII);
            if (! PEM.matcher(text).matches()) throw new CertificateException("Expected one certificate");
            final String body = text.substring(text.indexOf(BEGIN) + BEGIN.length(),
                    text.indexOf(END)).replaceAll("[ \\t\\r\\n]", "");
            if (! body.equals(base64(der))) throw new CertificateException("Invalid PEM encoding");
        }
        if (cert.getBasicConstraints() < 0) throw new CertificateException("Not a CA certificate");
        final boolean[] usage = cert.getKeyUsage();
        if (usage != null && (usage.length <= 5 || ! usage[5]))
            throw new CertificateException("Certificate cannot sign certificates");
        return cert;
    }

    // Only needed to compare canonical PEM; available on every supported Android version.
    private static String base64(final byte[] input) {
        final StringBuilder result = new StringBuilder((input.length + 2) / 3 * 4);
        for (int i = 0; i < input.length; i += 3) {
            final int a = input[i] & 0xff;
            final int b = i + 1 < input.length ? input[i + 1] & 0xff : 0;
            final int c = i + 2 < input.length ? input[i + 2] & 0xff : 0;
            result.append(BASE64[a >>> 2]).append(BASE64[((a & 3) << 4) | (b >>> 4)]);
            result.append(i + 1 < input.length ? BASE64[((b & 15) << 2) | (c >>> 6)] : '=');
            result.append(i + 2 < input.length ? BASE64[c & 63] : '=');
        }
        return result.toString();
    }

    static String fingerprint(final byte[] der) throws NoSuchAlgorithmException {
        final byte[] digest = MessageDigest.getInstance("SHA-256").digest(der);
        final StringBuilder text = new StringBuilder();
        for (final byte b : digest) {
            if (text.length() != 0) text.append(':');
            text.append(String.format(Locale.ROOT, "%02X", b & 0xff));
        }
        return text.toString();
    }

    private WorkProfileCaCertificate() {}
}
