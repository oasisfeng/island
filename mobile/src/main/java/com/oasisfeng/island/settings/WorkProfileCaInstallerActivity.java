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
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import com.oasisfeng.island.mobile.R;

import java.io.IOException;
import java.io.InputStream;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** User-initiated CA management in the profile that owns this activity. */
public class WorkProfileCaInstallerActivity extends Activity {
    private static final int PICK_CERT = 1, CONFIRM_CREDENTIAL = 2;
    private static final String PICKING = "picking";
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final List<InstalledCaCertificate> entries = new ArrayList<>();
    private boolean busy, picking, awaitingCredential;
    private byte[] selected;
    private boolean removing;
    private AlertDialog confirmationDialog;
    private Button installButton, refreshButton;
    private TextView status;
    private ListView list;
    private ArrayAdapter<String> adapter;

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
        if (! canInstall(this)) { unavailable(); return; }
        setTitle(R.string.ca_manage_title);
        final LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        final int padding = Math.round(16 * getResources().getDisplayMetrics().density);
        content.setPadding(padding, padding, padding, padding);

        final TextView description = new TextView(this);
        description.setText(R.string.ca_manage_description);
        content.addView(description);
        installButton = new Button(this);
        installButton.setText(R.string.ca_install_title);
        installButton.setFilterTouchesWhenObscured(true);
        installButton.setOnClickListener(v -> pickCertificate());
        content.addView(installButton);
        refreshButton = new Button(this);
        refreshButton.setText(R.string.ca_refresh);
        refreshButton.setOnClickListener(v -> refresh());
        content.addView(refreshButton);
        status = new TextView(this);
        status.setAccessibilityLiveRegion(android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE);
        content.addView(status);
        list = new ListView(this);
        adapter = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, new ArrayList<String>());
        list.setAdapter(adapter);
        list.setOnItemClickListener((parent, view, position, id) -> {
            if (! busy && position >= 0 && position < entries.size()) showInstalled(entries.get(position));
        });
        content.addView(list, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        setContentView(content);

        // A pending file picker may be restored, but destructive-operation consent never is.
        picking = state != null && state.getBoolean(PICKING);
        if (picking) {
            setBusy(true);
            status.setText(R.string.ca_loading);
        }
    }

    @Override protected void onResume() {
        super.onResume();
        if (! alive()) return;
        if (! canInstall(this)) { unavailable(); return; }
        if (! busy) refresh();
    }

    @Override protected void onSaveInstanceState(final Bundle state) {
        super.onSaveInstanceState(state);
        state.putBoolean(PICKING, picking);
    }

    private boolean alive() { return ! isFinishing() && ! isDestroyed(); }

    private void setBusy(final boolean value) {
        busy = value;
        installButton.setEnabled(! value);
        refreshButton.setEnabled(! value);
        list.setEnabled(! value);
    }

    private void refresh() {
        if (! alive()) return;
        if (! canInstall(this)) { unavailable(); return; }
        selected = null;
        removing = false;
        awaitingCredential = false;
        picking = false;
        setBusy(true);
        entries.clear();
        adapter.clear();
        status.setText(R.string.ca_loading);
        worker.execute(() -> {
            try {
                if (! canInstall(this)) throw new SecurityException();
                final DevicePolicyManager dpm = getSystemService(DevicePolicyManager.class);
                final List<InstalledCaCertificate> certificates = new ArrayList<>();
                for (final byte[] der : dpm.getInstalledCaCerts(admin(this)))
                    certificates.add(InstalledCaCertificate.fromDer(der));
                certificates.sort(Comparator.comparing((InstalledCaCertificate cert) -> cert.subject)
                        .thenComparing(cert -> cert.fingerprint));
                runOnUiThread(() -> {
                    if (! alive()) return;
                    if (! canInstall(this)) { unavailable(); return; }
                    entries.addAll(certificates);
                    for (final InstalledCaCertificate cert : certificates)
                        adapter.add(cert.subject + "\n" + cert.fingerprint);
                    status.setText(entries.isEmpty() ? getString(R.string.ca_empty)
                            : getResources().getQuantityString(R.plurals.ca_count, entries.size(), entries.size()));
                    setBusy(false);
                });
            } catch (final GeneralSecurityException | RuntimeException e) {
                runOnUiThread(() -> {
                    if (! alive()) return;
                    if (! canInstall(this)) { unavailable(); return; }
                    status.setText(R.string.ca_list_failed);
                    setBusy(false);
                });
            }
        });
    }

    private void pickCertificate() {
        if (busy) return;
        if (! canInstall(this)) { unavailable(); return; }
        final Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
        setBusy(true);
        try {
            picking = true;
            startActivityForResult(picker, PICK_CERT);
        } catch (final ActivityNotFoundException | SecurityException e) {
            reportAndRefresh(R.string.ca_install_failed);
        }
    }

    @Override protected void onActivityResult(final int request, final int result, final Intent data) {
        super.onActivityResult(request, result, data);
        if (! alive()) return;
        if (request == PICK_CERT && picking) {
            picking = false;
            if (result != RESULT_OK || data == null || data.getData() == null) { refresh(); return; }
            final Uri uri = data.getData();
            if (! "content".equals(uri.getScheme()) || ! canInstall(this)) {
                reportAndRefresh(R.string.ca_install_failed); return;
            }
            status.setText(R.string.ca_loading);
            worker.execute(() -> readCertificate(uri));
        } else if (request == CONFIRM_CREDENTIAL && awaitingCredential) {
            awaitingCredential = false;
            if (result == RESULT_OK && selected != null) applySelected(); else refresh();
        }
    }

    private void readCertificate(final Uri uri) {
        try (InputStream input = getContentResolver().openInputStream(uri)) {
            if (input == null) throw new IOException("Unable to open certificate");
            final InstalledCaCertificate cert = InstalledCaCertificate.fromDer(
                    WorkProfileCaCertificate.read(input).getEncoded());
            runOnUiThread(() -> {
                if (! alive()) return;
                if (! canInstall(this)) { unavailable(); return; }
                showConfirmation(cert, false);
            });
        } catch (final IOException | GeneralSecurityException | RuntimeException e) {
            runOnUiThread(() -> reportAndRefresh(R.string.ca_install_invalid));
        }
    }

    private void showInstalled(final InstalledCaCertificate cert) {
        if (! canInstall(this)) { unavailable(); return; }
        setBusy(true);
        showConfirmation(cert, true);
    }

    private void showConfirmation(final InstalledCaCertificate cert, final boolean remove) {
        selected = cert.der.clone();
        removing = remove;
        final java.text.DateFormat dates = java.text.DateFormat.getDateTimeInstance();
        final String details = getString(R.string.ca_details, cert.subject, cert.issuer,
                dates.format(cert.notBefore), dates.format(cert.notAfter), cert.fingerprint);
        final String message = details + "\n\n" + getString(remove ? R.string.ca_remove_warning : R.string.ca_install_warning);
        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(remove ? R.string.ca_details_title : R.string.ca_install_title)
                .setMessage(message)
                .setNegativeButton(android.R.string.cancel, (d, w) -> refresh())
                .setPositiveButton(remove ? R.string.ca_remove_action : R.string.ca_install_action, (d, w) -> confirmCredential())
                .setOnCancelListener(d -> refresh()).create();
        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setFilterTouchesWhenObscured(true));
        confirmationDialog = dialog;
        dialog.show();
    }

    private void confirmCredential() {
        if (! canInstall(this) || selected == null) { unavailable(); return; }
        final KeyguardManager keyguard = getSystemService(KeyguardManager.class);
        if (keyguard == null) { reportAndRefresh(R.string.ca_operation_failed); return; }
        try {
            final Intent confirm = keyguard.createConfirmDeviceCredentialIntent(null, null);
            if (confirm != null) {
                awaitingCredential = true;
                startActivityForResult(confirm, CONFIRM_CREDENTIAL);
            } else if (! keyguard.isDeviceSecure()) applySelected();
            else reportAndRefresh(R.string.ca_operation_failed);
        } catch (final ActivityNotFoundException | SecurityException e) {
            reportAndRefresh(R.string.ca_operation_failed);
        }
    }

    private void applySelected() {
        final byte[] der = selected;
        final boolean remove = removing;
        selected = null; // Consume confirmation once.
        if (der == null) { refresh(); return; }
        status.setText(R.string.ca_loading);
        worker.execute(() -> {
            int message = remove ? R.string.ca_remove_failed : R.string.ca_install_failed;
            try {
                if (canInstall(this)) {
                    final DevicePolicyManager dpm = getSystemService(DevicePolicyManager.class);
                    final ComponentName admin = admin(this);
                    if (remove) {
                        // Only remove a certificate still present in the current user's CA list.
                        // A matching subject or a system-trusted certificate is not sufficient.
                        if (! InstalledCaCertificate.contains(dpm.getInstalledCaCerts(admin), der))
                            message = R.string.ca_remove_already;
                        else {
                            dpm.uninstallCaCert(admin, der);
                            if (! InstalledCaCertificate.contains(dpm.getInstalledCaCerts(admin), der))
                                message = R.string.ca_remove_success;
                        }
                    } else if (dpm.hasCaCertInstalled(admin, der)) message = R.string.ca_install_already;
                    else if (dpm.installCaCert(admin, der)
                            && InstalledCaCertificate.contains(dpm.getInstalledCaCerts(admin), der))
                        message = R.string.ca_install_success;
                }
            } catch (final RuntimeException ignored) { /* Report failure, not success. */ }
            final int result = message;
            runOnUiThread(() -> reportAndRefresh(result));
        });
    }

    private void reportAndRefresh(final int message) {
        if (! alive()) return;
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
        refresh();
    }

    private void unavailable() {
        if (! alive()) return;
        Toast.makeText(this, R.string.ca_unavailable, Toast.LENGTH_LONG).show();
        finish();
    }

    @Override protected void onDestroy() {
        selected = null;
        if (confirmationDialog != null) confirmationDialog.dismiss();
        worker.shutdownNow();
        super.onDestroy();
    }
}
