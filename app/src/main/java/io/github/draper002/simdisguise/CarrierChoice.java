package io.github.draper002.simdisguise;

import java.util.List;

/** Stable for a single request within the same APK. Zero means leave the existing name alone. */
public final class CarrierChoice {
    private CarrierChoice() {}

    public static int index(String iso, String label) {
        if (label == null) return 0;
        int position = CarrierCatalog.namesFor(iso).indexOf(label);
        if (position < 0) throw new IllegalArgumentException("Invalid regional preset");
        return position + 1;
    }

    public static String resolve(String action, String iso, int index) {
        if (index == 0) return null;
        List<String> choices = CarrierCatalog.namesFor(iso);
        if (!"apply".equals(action) || index < 1 || index > choices.size()) {
            throw new IllegalArgumentException("Invalid regional preset");
        }
        return CarrierCatalog.displayNameFor(iso, choices.get(index - 1));
    }
}
