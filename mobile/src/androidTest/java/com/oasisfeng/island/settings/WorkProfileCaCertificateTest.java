package com.oasisfeng.island.settings;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.Arrays;
import java.util.Collections;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.fail;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class WorkProfileCaCertificateTest {
    // Public, self-signed test fixtures; no private key is shipped.
    private static final String CA = "-----BEGIN CERTIFICATE-----\n"
            + "MIIBqTCCAU+gAwIBAgIUOw/oEF5dHiwduRLdxwBmy/Ol24swCgYIKoZIzj0EAwIw\n"
            + "ITEfMB0GA1UEAwwWSXNsYW5kIENBIHRlc3QgZml4dHVyZTAgFw0yNjEyMDMwOTM4\n"
            + "NTJaGA8yMTI2MTEwOTA5Mzg1MlowITEfMB0GA1UEAwwWSXNsYW5kIENBIHRlc3Qg\n"
            + "Zml4dHVyZTBZMBMGByqGSM49AgEGCCqGSM49AwEHA0IABFbakODrEXWUHZAyEhE0\n"
            + "g12NGb9SxBpqau927pEXEnBAi5b/O/29FS7OfwqyRZIdaQJJuKZur5Rb/gnCwikR\n"
            + "zGqjYzBhMB0GA1UdDgQWBBQ2gjhtPBOgdmOIKKTOu4jGxNzbazAfBgNVHSMEGDAW\n"
            + "gBQ2gjhtPBOgdmOIKKTOu4jGxNzbazAPBgNVHRMBAf8EBTADAQH/MA4GA1UdDwEB\n"
            + "/wQEAwIBBjAKBggqhkjOPQQDAgNIADBFAiB/yaXtsAHVBrBl8WX/0pI/bDmTbcQz\n"
            + "oyz9mBB70z1FcwIhAJgqPSNxEF1RO2XM9fj3C2Gn/Wgl9uQOoarUVJriSzsh\n"
            + "-----END CERTIFICATE-----\n";
    private static final String LEAF = "-----BEGIN CERTIFICATE-----\n"
            + "MIIBmjCCAUCgAwIBAgIUNpvx/4mTmkUCQOBqjOJvgAKpte0wCgYIKoZIzj0EAwIw\n"
            + "IzEhMB8GA1UEAwwYSXNsYW5kIGxlYWYgdGVzdCBmaXh0dXJlMCAXDTI2MTIwMzA5\n"
            + "Mzg1MloYDzIxMjYxMTA5MDkzODUyWjAjMSEwHwYDVQQDDBhJc2xhbmQgbGVhZiB0\n"
            + "ZXN0IGZpeHR1cmUwWTATBgcqhkjOPQIBBggqhkjOPQMBBwNCAAToFbyCFN13A6mR\n"
            + "HcPegR8csrOC914TEzKFwcNF+mg5gOFFS9CZqXSFKZZwthgN6hkrd/8qgOewDpjE\n"
            + "nWpOlceKo1AwTjAdBgNVHQ4EFgQU4VTmTN4D0rjma06/AloaDKPRoWowHwYDVR0j\n"
            + "BBgwFoAU4VTmTN4D0rjma06/AloaDKPRoWowDAYDVR0TAQH/BAIwADAKBggqhkjO\n"
            + "PQQDAgNIADBFAiEAzq3yOe2sSKjyM1yGExPEYueSbqGFRuBSp7bABeq51ewCIAZ0\n"
            + "YznJX/eTTggQ25bqVjRqT/oeZT+EdQd6EnBvSD3+\n"
            + "-----END CERTIFICATE-----\n";

    private static X509Certificate parse(final byte[] bytes) throws Exception {
        return WorkProfileCaCertificate.read(new ByteArrayInputStream(bytes));
    }

    @Test public void acceptsPemAndDer() throws Exception {
        final byte[] der = parse(CA.getBytes(StandardCharsets.US_ASCII)).getEncoded();
        assertArrayEquals(der, parse(der).getEncoded());
    }

    @Test public void rejectsLeaf() throws Exception {
        reject(LEAF.getBytes(StandardCharsets.US_ASCII));
    }

    @Test public void rejectsBundle() throws Exception {
        reject((CA + CA).getBytes(StandardCharsets.US_ASCII));
        final byte[] der = parse(CA.getBytes(StandardCharsets.US_ASCII)).getEncoded();
        final byte[] trailing = Arrays.copyOf(der, der.length + 1);
        reject(trailing);
    }

    @Test public void rejectsInvalidAndOversizedData() throws Exception {
        reject(new byte[]{1, 2, 3});
        reject(new byte[WorkProfileCaCertificate.MAX_BYTES + 1]);
    }

    @Test public void installedCertificateDetailsAndExactIdentity() throws Exception {
        final X509Certificate certificate = parse(CA.getBytes(StandardCharsets.US_ASCII));
        final byte[] der = certificate.getEncoded();
        final InstalledCaCertificate entry = InstalledCaCertificate.fromDer(der);
        assertEquals(certificate.getSubjectX500Principal().getName(), entry.subject);
        assertEquals(certificate.getIssuerX500Principal().getName(), entry.issuer);
        assertEquals(certificate.getNotBefore(), entry.notBefore);
        assertEquals(certificate.getNotAfter(), entry.notAfter);
        assertEquals(WorkProfileCaCertificate.fingerprint(der), entry.fingerprint);
        assertTrue(InstalledCaCertificate.contains(Collections.singletonList(der), entry.der));
        assertFalse(InstalledCaCertificate.contains(Collections.emptyList(), entry.der));
        final byte[] other = der.clone();
        other[other.length - 1] ^= 1;
        assertFalse(InstalledCaCertificate.contains(Collections.singletonList(other), entry.der));
        der[0] ^= 1; // The stored selection must not alias the caller's buffer.
        assertFalse(Arrays.equals(der, entry.der));
    }

    private static void reject(final byte[] bytes) throws Exception {
        try { parse(bytes); fail("Expected a certificate parsing failure"); }
        catch (final IOException | CertificateException expected) { /* expected */ }
    }
}
