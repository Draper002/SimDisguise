package io.github.draper002.simdisguise.compat;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.PersistableBundle;
import android.telephony.CarrierConfigManager;
import java.util.Objects;

/**
 * Only the app's default process owns these preferences. The UI process reads the
 * system configuration directly. Keep the original pair of values for each SIM.
 */
public final class CarrierDisplay {
    private static final String ENABLED = CarrierConfigManager.KEY_CARRIER_NAME_OVERRIDE_BOOL;
    private static final String TEXT = CarrierConfigManager.KEY_CARRIER_NAME_STRING;
    private final boolean override;
    private final String name;

    private CarrierDisplay(boolean override, String name) {
        this.override = override;
        this.name = name;
    }

    @SuppressWarnings("deprecation")
    private static CarrierDisplay read(CarrierConfigManager manager, int id) {
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                CarrierDisplay state = decode(manager.getConfigForSubId(id, ENABLED, TEXT), true);
                if (state != null) return state;
            }
            // A filtered bundle can omit a null-valued name. Read both originals
            // from the same full configuration, never combine two snapshots.
            return decode(manager.getConfigForSubId(id), false);
        } catch (SecurityException denied) {
            throw new IllegalStateException("Display config unavailable", denied);
        }
    }

    @SuppressWarnings("deprecation")
    private static CarrierDisplay decode(PersistableBundle values, boolean subset) {
        if (values == null) throw new IllegalStateException("Display config unavailable");
        // Inspect raw types to avoid interpreting malformed values as false or null.
        return decodeFields(subset, CarrierConfigManager.isConfigForIdentifiedCarrier(values),
                values.get(ENABLED), values.containsKey(TEXT), values.get(TEXT));
    }

    /** Null requests one full read, and only for an identified but incomplete subset. */
    static CarrierDisplay decodeFields(boolean subset, boolean identified, Object enabled,
                                       boolean hasName, Object text) {
        if (!identified || (enabled != null && !(enabled instanceof Boolean))
                || (text != null && !(text instanceof String))) {
            throw new IllegalStateException("Display config unavailable");
        }
        if (enabled == null || !hasName) {
            if (subset) return null;
            throw new IllegalStateException("Display config unavailable");
        }
        return new CarrierDisplay((Boolean) enabled, (String) text);
    }

    /** The SPN exposed by TelephonyManager may differ on a given device. */
    public static String configuredName(Context app, int id) {
        CarrierConfigManager manager = app.getSystemService(CarrierConfigManager.class);
        if (manager == null) return null;
        CarrierDisplay state = read(manager, id);
        return state.override ? state.name : null;
    }

    private static SharedPreferences data(Context app, int id) {
        return app.getSharedPreferences("carrier_display_v1_" + id, Context.MODE_PRIVATE);
    }

    static CarrierDisplay prepare(Context app, CarrierConfigManager manager, int id, String operator,
                                  boolean restore, String requested) {
        SharedPreferences prefs = data(app, id);
        boolean saved = prefs.contains("operator");
        if (saved && !operator.equals(prefs.getString("operator", null))) {
            throw new IllegalStateException("SIM operator numeric changed before write");
        }
        if (restore) {
            if (!saved) return null;
            if (!prefs.contains("enabled") || !prefs.contains("name") || !prefs.contains("nullName")) {
                throw new IllegalStateException("Display snapshot incomplete");
            }
            return new CarrierDisplay(prefs.getBoolean("enabled", false),
                    prefs.getBoolean("nullName", false) ? null : prefs.getString("name", ""));
        }
        if (requested == null) return null;
        CarrierDisplay before = read(manager, id);
        if (!saved && !prefs.edit().putString("operator", operator)
                .putBoolean("enabled", before.override)
                .putBoolean("nullName", before.name == null)
                .putString("name", before.name == null ? "" : before.name).commit()) {
            throw new IllegalStateException("Display snapshot unavailable");
        }
        return new CarrierDisplay(true, requested);
    }

    void addTo(PersistableBundle values) {
        values.putBoolean(ENABLED, override);
        values.putString(TEXT, name);
    }

    void confirm(Context app, CarrierConfigManager manager, int id, boolean restoring)
            throws InterruptedException {
        for (int attempt = 0; attempt < 12; attempt++) {
            try {
                CarrierDisplay current = read(manager, id);
                if (current.override == override && Objects.equals(name, current.name)) {
                    if (restoring && !data(app, id).edit().clear().commit()) {
                        throw new IllegalStateException("Display snapshot cleanup failed");
                    }
                    return;
                }
            } catch (IllegalStateException unavailable) {
                if (!"Display config unavailable".equals(unavailable.getMessage())) throw unavailable;
            }
            Thread.sleep(200);
        }
        throw new IllegalStateException("Display verification failed");
    }
}
