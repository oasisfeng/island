package com.oasisfeng.island.settings;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.KeyguardManager;
import android.app.admin.DevicePolicyManager;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.UserManager;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ProgressBar;
import android.widget.Toast;

import com.oasisfeng.island.mobile.R;

import java.io.IOException;
import java.io.InputStream;
import java.security.GeneralSecurityException;
import java.security.cert.X509Certificate;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** A user-initiated CA installation in the profile that owns this activity. */
public class WorkProfileCaInstallerActivity extends Activity {
    private static final int PICK_CERT = 1, CONFIRM_CREDENTIAL = 2;
    private static final String PICKING = "picking";
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private boolean picking;
    private byte[] selected;
    private AlertDialog confirmationDialog;

    private static ComponentName admin(final Context context) {
        // The receiver belongs to the engine module; the complete APK contains both modules.
        return new ComponentName(context.getPackageName(), "com.oasisfeng.island.IslandDeviceAdminReceiver");
    }

    public static boolean canInstall(final Context context) {
        final DevicePolicyManager dpm = context.getSystemService(DevicePolicyManager.class);
        final UserManager users = context.getSystemService(UserManager.class);
        if (dpm == null || users == null) return false;
        try {
            if (! dpm.isProfileOwnerApp(context.getPackageName())) return false;
            final ComponentName admin = admin(context);
            return dpm.isAdminActive(admin) && dpm.isManagedProfile(admin)
                    && users.isUserUnlocked() && ! users.hasUserRestriction(UserManager.DISALLOW_CONFIG_CREDENTIALS);
        } catch (final SecurityException | IllegalArgumentException e) { return false; }
    }

    @Override protected void onCreate(final Bundle state) {
        super.onCreate(state);
        if (! canInstall(this)) { finishWith(R.string.ca_install_failed); return; }
        setTitle(R.string.ca_install_title);
        final FrameLayout content = new FrameLayout(this);
        content.addView(new ProgressBar(this), new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        setContentView(content);
        if (state != null) {
            // Restore an outstanding picker request only. Never restore installation consent.
            picking = state.getBoolean(PICKING);
            if (! picking) finish();
            return;
        }
        final Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
        try {
            picking = true;
            startActivityForResult(picker, PICK_CERT);
        } catch (final ActivityNotFoundException | SecurityException e) {
            finishWith(R.string.ca_install_failed);
        }
    }

    @Override protected void onSaveInstanceState(final Bundle state) {
        super.onSaveInstanceState(state);
        state.putBoolean(PICKING, picking);
    }

    @Override protected void onActivityResult(final int request, final int result, final Intent data) {
        super.onActivityResult(request, result, data);
        if (request == PICK_CERT) {
            picking = false;
            if (result != RESULT_OK || data == null || data.getData() == null) { finish(); return; }
            final Uri uri = data.getData();
            if (! "content".equals(uri.getScheme()) || ! canInstall(this)) {
                finishWith(R.string.ca_install_failed); return;
            }
            worker.execute(() -> readCertificate(uri));
        } else if (request == CONFIRM_CREDENTIAL) {
            if (result == RESULT_OK && selected != null) installSelected(); else finish();
        }
    }

    private void readCertificate(final Uri uri) {
        try (InputStream input = getContentResolver().openInputStream(uri)) {
            if (input == null) throw new IOException("Unable to open certificate");
            final X509Certificate cert = WorkProfileCaCertificate.read(input);
            final byte[] der = cert.getEncoded();
            final String subject = cert.getSubjectX500Principal().getName();
            final String fingerprint = WorkProfileCaCertificate.fingerprint(der);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (! canInstall(this)) { finishWith(R.string.ca_install_failed); return; }
                selected = der;
                final AlertDialog dialog = new AlertDialog.Builder(this)
                        .setTitle(R.string.ca_install_title)
                        .setMessage(getString(R.string.ca_install_confirm, subject, fingerprint))
                        .setNegativeButton(android.R.string.cancel, (d, w) -> finish())
                        .setPositiveButton(R.string.ca_install_action, (d, w) -> confirmCredential())
                        .setOnCancelListener(d -> finish()).create();
                dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                        .setFilterTouchesWhenObscured(true));
                confirmationDialog = dialog;
                dialog.show();
            });
        } catch (final IOException | GeneralSecurityException | RuntimeException e) {
            runOnUiThread(() -> finishWith(R.string.ca_install_invalid));
        }
    }

    private void confirmCredential() {
        if (! canInstall(this) || selected == null) { finishWith(R.string.ca_install_failed); return; }
        final KeyguardManager keyguard = getSystemService(KeyguardManager.class);
        if (keyguard == null) { finishWith(R.string.ca_install_failed); return; }
        try {
            final Intent confirm = keyguard.createConfirmDeviceCredentialIntent(null, null);
            if (confirm != null) startActivityForResult(confirm, CONFIRM_CREDENTIAL);
            else if (! keyguard.isDeviceSecure()) installSelected();
            else finishWith(R.string.ca_install_failed);
        } catch (final ActivityNotFoundException | SecurityException e) {
            finishWith(R.string.ca_install_failed);
        }
    }

    private void installSelected() {
        final byte[] der = selected;
        selected = null; // Consume confirmation once.
        if (der == null) { finish(); return; }
        worker.execute(() -> {
            int message = R.string.ca_install_failed;
            try {
                if (canInstall(this)) {
                    final DevicePolicyManager dpm = getSystemService(DevicePolicyManager.class);
                    final ComponentName admin = admin(this);
                    if (dpm.hasCaCertInstalled(admin, der)) message = R.string.ca_install_already;
                    else if (dpm.installCaCert(admin, der) && dpm.hasCaCertInstalled(admin, der))
                        message = R.string.ca_install_success;
                }
            } catch (final RuntimeException ignored) { /* Report failure, not success. */ }
            final int result = message;
            runOnUiThread(() -> finishWith(result));
        });
    }

    private void finishWith(final int message) {
        if (isFinishing() || isDestroyed()) return;
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
        finish();
    }

    @Override protected void onDestroy() {
        selected = null;
        if (confirmationDialog != null) confirmationDialog.dismiss();
        worker.shutdownNow();
        super.onDestroy();
    }
}
