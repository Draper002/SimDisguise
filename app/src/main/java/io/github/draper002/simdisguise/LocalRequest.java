package io.github.draper002.simdisguise;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/** The only two operations available to this app. No free-form command or network target. */
public final class LocalRequest {
    private static final Set<String> COUNTRIES = new HashSet<>(Arrays.asList(Locale.getISOCountries()));
    private static final String APP = BuildConfig.APPLICATION_ID;
    private LocalRequest() {}

    public static void validate(String action, int subId, String iso, String operator) {
        if (!("apply".equals(action) || "restore".equals(action)) || subId < 0 ||
                iso == null || !iso.matches("[a-z]{2}") ||
                !COUNTRIES.contains(iso.toUpperCase(Locale.ROOT)) ||
                operator == null || !operator.matches("[0-9]{5,6}")) {
            throw new IllegalArgumentException("Invalid SIM request");
        }
    }

    public static String command(String sourceDir, String action, int subId, String iso, String operator) {
        return command(sourceDir, action, subId, iso, operator, 0);
    }

    public static String command(String sourceDir, String action, int subId, String iso, String operator,
                                 int preset) {
        validate(action, subId, iso, operator);
        CarrierChoice.resolve(action, iso, preset);
        if (sourceDir == null || !sourceDir.matches(
                "/data/app/(?:[A-Za-z0-9_=~-]+/)?" + java.util.regex.Pattern.quote(APP) +
                "-[A-Za-z0-9_=~-]+/base[.]apk")) {
            throw new IllegalArgumentException("Unsupported installation path");
        }
        return "CLASSPATH=" + sourceDir + " /system/bin/app_process /system/bin " +
                "io.github.draper002.simdisguise.compat.LocalOperation " + action + " " + subId + " " +
                iso + " " + operator + (preset == 0 ? "" : " " + preset);
    }

    public static String readResult(String output) {
        String status = null;
        if (output == null || output.length() > 32768) throw new IllegalStateException("NO_RESULT");
        for (String line : output.split("[\\r\\n]+")) {
            if (!line.startsWith("SIMDISGUISE/1 ")) continue;
            if (status != null) throw new IllegalStateException("MULTIPLE_RESULTS");
            status = line.substring("SIMDISGUISE/1 ".length());
        }
        if ("OK".equals(status) || "PENDING".equals(status)) return status;
        if ("DENIED".equals(status)) throw new SecurityException("DEVICE_REJECTED");
        if ("CHANGED".equals(status)) throw new IllegalStateException("SIM_CHANGED");
        if ("DISPLAY".equals(status)) throw new IllegalStateException("DISPLAY_UNAVAILABLE");
        if ("TIMEOUT".equals(status)) throw new IllegalStateException("RELOAD_TIMEOUT");
        throw new IllegalStateException("NO_RESULT");
    }
}
