package com.oasisfeng.island.settings;

import java.io.ByteArrayInputStream;
import java.security.GeneralSecurityException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.Arrays;
import java.util.Date;
import java.util.List;

/** Metadata for a certificate returned by the current profile's DevicePolicyManager. */
final class InstalledCaCertificate {
    final byte[] der;
    final String subject, issuer, fingerprint;
    final Date notBefore, notAfter;

    static InstalledCaCertificate fromDer(final byte[] der) throws GeneralSecurityException {
        final X509Certificate cert = (X509Certificate) CertificateFactory.getInstance("X.509")
                .generateCertificate(new ByteArrayInputStream(der));
        // The installed list may include legacy trust anchors that the new import rules reject.
        // Keep the exact DER returned by Android as the removal identity.
        return new InstalledCaCertificate(der, cert);
    }

    private InstalledCaCertificate(final byte[] der, final X509Certificate cert) throws GeneralSecurityException {
        this.der = der.clone();
        subject = cert.getSubjectX500Principal().getName();
        issuer = cert.getIssuerX500Principal().getName();
        fingerprint = WorkProfileCaCertificate.fingerprint(der);
        notBefore = cert.getNotBefore();
        notAfter = cert.getNotAfter();
    }

    static boolean contains(final List<byte[]> installed, final byte[] der) {
        for (final byte[] candidate : installed)
            if (Arrays.equals(candidate, der)) return true;
        return false;
    }
}
