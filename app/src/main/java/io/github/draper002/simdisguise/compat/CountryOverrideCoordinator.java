// Adapted for SimDisguise from JHR-deve/Nrfr-Android17 v1.0.1. See NOTICE.
package io.github.draper002.simdisguise.compat;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.os.IBinder;
import android.telephony.SubscriptionManager;
import android.telephony.TelephonyManager;

import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/** Serial, per-SIM operations with per-subscription snapshots and verified restoration. */
public final class CountryOverrideCoordinator {
    private static final String PREFS = "country_restore_v1";
    private static final long BIND_TIMEOUT_SECONDS = 10L;
    private static final Object OPERATION_LOCK = new Object();

    private CountryOverrideCoordinator() {}

    public static boolean hasSnapshot(Context context, int subId) {
        if (!SubscriptionManager.isValidSubscriptionId(subId)) return false;
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        return prefs.contains("iso_" + subId) && prefs.contains("numeric_" + subId);
    }

    /** The value the Restore button will write, or null when it cannot be determined safely. */
    public static String restoreTarget(Context context, int subId, String operatorNumeric) {
        if (!SubscriptionManager.isValidSubscriptionId(subId)
                || operatorNumeric == null || !operatorNumeric.matches("[0-9]{5,6}")) {
            return null;
        }
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String savedIso = prefs.getString("iso_" + subId, null);
        String savedNumeric = prefs.getString("numeric_" + subId, null);
        if ((savedIso == null) != (savedNumeric == null)
                || (savedNumeric != null && !savedNumeric.equals(operatorNumeric))) {
            return null;
        }
        try {
            return resolveRestoreIso(operatorNumeric, savedIso);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    public static String apply(Context context, int subId, String countryIso, Transport transport) throws Exception {
        synchronized (OPERATION_LOCK) {
            requireSubId(subId);
            String target = requireIso(countryIso);
            TelephonyManager phone = phoneFor(context, subId);
            String current = requireIso(phone.getSimCountryIso());
            String numeric = requireNumeric(phone.getSimOperator());
            SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            String originalKey = "iso_" + subId;
            String numericKey = "numeric_" + subId;
            String savedNumeric = prefs.getString(numericKey, null);
            if (prefs.contains(originalKey) != prefs.contains(numericKey)) {
                throw new IllegalStateException("Incomplete country restore snapshot");
            }
            if (savedNumeric != null && !savedNumeric.equals(numeric)) {
                throw new IllegalStateException("SIM identity changed; refusing to overwrite its restore snapshot");
            }
            // The reported ISO may already be spoofed by this or another app. For mainland China
            // MCCs, the unmodified operator numeric gives us the physical SIM's country instead.
            String original = resolveRestoreIso(numeric, current);
            if (!prefs.contains(originalKey) && !prefs.edit()
                    .putString(originalKey, original)
                    .putString(numericKey, numeric)
                    .commit()) {
                throw new IllegalStateException("Could not save the original country before writing");
            }
            String result = withService(context,
                    () -> transport.exchange("apply", subId, target, numeric));
            verifyReportedCountry(phone, target);
            return result;
        }
    }

    public static String restore(Context context, int subId, Transport transport) throws Exception {
        synchronized (OPERATION_LOCK) {
            requireSubId(subId);
            SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            String originalKey = "iso_" + subId;
            String numericKey = "numeric_" + subId;
            String original = prefs.getString(originalKey, null);
            String savedNumeric = prefs.getString(numericKey, null);
            TelephonyManager phone = phoneFor(context, subId);
            String numeric = requireNumeric(phone.getSimOperator());
            if ((original == null) != (savedNumeric == null)) {
                throw new IllegalStateException("Incomplete country restore snapshot");
            }
            if (savedNumeric != null && !savedNumeric.equals(numeric)) {
                throw new IllegalStateException("SIM identity changed; refusing to restore another card's snapshot");
            }
            String target = resolveRestoreIso(numeric, original);
            if (target == null) {
                throw new IllegalStateException("No reliable country for this SIM; nothing was changed");
            }
            String result;
            // A display name may need to be restored even if the country is unchanged.
            if (original == null && target.equalsIgnoreCase(phone.getSimCountryIso())) {
                result = "SIM country is already " + target;
            } else {
                result = withService(context,
                        () -> transport.exchange("restore", subId, target, numeric));
                verifyReportedCountry(phone, target);
            }
            if (!prefs.edit().remove(originalKey).remove(numericKey).commit()) {
                throw new IllegalStateException("Country was restored but local snapshot cleanup failed");
            }
            return result;
        }
    }

    public interface Transport {
        String exchange(String action, int subId, String iso, String numeric) throws Exception;
    }
    private interface ServiceCall { String run() throws Exception; }

    private static String withService(Context context, ServiceCall call) throws Exception {
        Context app = context.getApplicationContext();
        CountDownLatch hostReady = new CountDownLatch(1);
        AtomicReference<IBinder> hostBinder = new AtomicReference<>();
        ServiceConnection hostConnection = new ServiceConnection() {
            @Override public void onServiceConnected(ComponentName name, IBinder binder) {
                hostBinder.set(binder);
                hostReady.countDown();
            }
            @Override public void onServiceDisconnected(ComponentName name) { hostBinder.set(null); }
        };
        if (!app.bindService(new Intent(app, InstrumentationHostService.class),
                hostConnection, Context.BIND_AUTO_CREATE)) {
            throw new IllegalStateException("Could not start the instrumentation host");
        }
        try {
            if (!hostReady.await(BIND_TIMEOUT_SECONDS, TimeUnit.SECONDS) ||
                    hostBinder.get() == null || !hostBinder.get().pingBinder()) {
                throw new IllegalStateException("Instrumentation host did not become ready");
            }
            return call.run();
        } finally {
            app.unbindService(hostConnection);
        }
    }

    private static void verifyReportedCountry(TelephonyManager phone, String expected)
            throws InterruptedException {
        for (int attempt = 0; attempt < 8; attempt++) {
            if (expected.equalsIgnoreCase(phone.getSimCountryIso())) return;
            Thread.sleep(250L);
        }
        throw new IllegalStateException("CarrierConfig command completed, but SIM country did not become "
                + expected + "; restore snapshot was retained");
    }

    private static TelephonyManager phoneFor(Context context, int subId) {
        TelephonyManager manager = context.getSystemService(TelephonyManager.class);
        if (manager == null) throw new IllegalStateException("TelephonyManager unavailable");
        return manager.createForSubscriptionId(subId);
    }

    private static void requireSubId(int subId) {
        if (!SubscriptionManager.isValidSubscriptionId(subId)) {
            throw new IllegalArgumentException("Invalid subscription ID: " + subId);
        }
    }

    static String requireIso(String iso) {
        String normalized = iso == null ? "" : iso.trim().toLowerCase(Locale.ROOT);
        if (!normalized.matches("[a-z]{2}")) {
            throw new IllegalArgumentException("Country ISO must have exactly two letters");
        }
        return normalized;
    }

    static String requireNumeric(String numeric) {
        if (numeric == null || !numeric.matches("[0-9]{5,6}")) {
            throw new IllegalStateException("Real SIM operator numeric is unavailable");
        }
        return numeric;
    }

    /** Only assert a physical country for MCCs verified by this compatibility build. */
    static String resolveRestoreIso(String operatorNumeric, String savedIso) {
        String numeric = requireNumeric(operatorNumeric);
        String mcc = numeric.substring(0, 3);
        if ("460".equals(mcc)) return "cn";
        return savedIso == null ? null : requireIso(savedIso);
    }
}
