// SPDX-License-Identifier: Apache-2.0
// Presets adapted for SimDisguise from Ackites/Nrfr (Apache License 2.0).
// https://github.com/Ackites/Nrfr/blob/c8044fe7d42beea496d66fae43b9683fcf942ce4/app/src/main/java/com/github/nrfr/data/PresetCarriers.kt
// Changes: indexed by region, immutable selector entries, no custom input.
package io.github.draper002.simdisguise;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Offline test labels. These presets do not describe available networks or assign an MCC/MNC. */
public final class CarrierCatalog {
    private static final Map<String, Map<String, String>> PRESETS = new LinkedHashMap<>();

    static {
        add("CN", "中国移动", "China Mobile");
        add("CN", "中国联通", "China Unicom");
        add("CN", "中国电信", "China Telecom");
        add("HK", "中国移动香港", "CMHK");
        add("HK", "香港电讯", "HKT");
        add("HK", "3香港", "3HK");
        add("HK", "SmarTone", "SmarTone");
        add("MO", "澳门电讯", "CTM");
        add("MO", "3澳门", "3 Macau");
        add("TW", "中华电信", "Chunghwa Telecom");
        add("TW", "台湾大哥大", "Taiwan Mobile");
        add("TW", "远传电信", "FarEasTone");
        add("JP", "NTT docomo", "NTT docomo");
        add("JP", "au", "au by KDDI");
        add("JP", "Softbank", "Softbank");
        add("JP", "Rakuten", "Rakuten Mobile");
        add("KR", "SK Telecom", "SK Telecom");
        add("KR", "KT", "KT Corporation");
        add("KR", "LG U+", "LG U+");
        add("US", "AT&T", "AT&T");
        add("US", "T-Mobile", "T-Mobile USA");
        add("US", "Verizon", "Verizon");
        add("US", "Sprint", "Sprint");
        add("GB", "EE", "EE");
        add("GB", "O2", "O2 UK");
        add("GB", "Three", "Three UK");
        add("GB", "Vodafone", "Vodafone UK");
        add("SG", "Singtel", "Singtel");
        add("SG", "StarHub", "StarHub");
        add("SG", "M1", "M1");
        add("MY", "Maxis", "Maxis");
        add("MY", "Celcom", "Celcom");
        add("MY", "Digi", "Digi");
        add("MY", "U Mobile", "U Mobile");
        add("TH", "AIS", "AIS");
        add("TH", "DTAC", "DTAC");
        add("TH", "True Move H", "True Move H");
        add("VN", "Viettel", "Viettel Mobile");
        add("VN", "Vinaphone", "Vinaphone");
        add("VN", "Mobifone", "Mobifone");
        add("ID", "Telkomsel", "Telkomsel");
        add("ID", "Indosat", "Indosat Ooredoo");
        add("ID", "XL Axiata", "XL Axiata");
        add("PH", "Globe", "Globe Telecom");
        add("PH", "Smart", "Smart Communications");
        add("PH", "DITO", "DITO Telecommunity");
        add("IN", "Jio", "Reliance Jio");
        add("IN", "Airtel", "Bharti Airtel");
        add("IN", "Vi", "Vodafone Idea");
        add("AU", "Telstra", "Telstra");
        add("AU", "Optus", "Optus");
        add("AU", "Vodafone", "Vodafone AU");
        add("CA", "Bell", "Bell Mobility");
        add("CA", "Rogers", "Rogers Wireless");
        add("CA", "Telus", "Telus Mobility");
        add("DE", "Telekom", "T-Mobile DE");
        add("DE", "Vodafone", "Vodafone DE");
        add("DE", "O2", "O2 DE");
        add("FR", "Orange", "Orange FR");
        add("FR", "SFR", "SFR");
        add("FR", "Free", "Free Mobile");
        add("FR", "Bouygues", "Bouygues Telecom");
        add("IT", "TIM", "Telecom Italia");
        add("IT", "Vodafone", "Vodafone IT");
        add("IT", "Wind Tre", "Wind Tre");
        add("ES", "Movistar", "Movistar");
        add("ES", "Vodafone", "Vodafone ES");
        add("ES", "Orange", "Orange ES");
        add("RU", "MTS", "MTS");
        add("RU", "MegaFon", "MegaFon");
        add("RU", "Beeline", "Beeline");
        add("BR", "Vivo", "Vivo");
        add("BR", "Claro", "Claro");
        add("BR", "TIM", "TIM Brasil");
    }

    private CarrierCatalog() {}

    private static void add(String country, String label, String display) {
        Map<String, String> names = PRESETS.computeIfAbsent(country, key -> new LinkedHashMap<>());
        if (names.put(label, display) != null) {
            throw new IllegalStateException("Duplicate carrier preset for " + country);
        }
    }

    private static Map<String, String> forRegion(String country) {
        if (country == null || !country.matches("[A-Za-z]{2}")) return Collections.emptyMap();
        return PRESETS.getOrDefault(country.toUpperCase(Locale.ROOT), Collections.emptyMap());
    }

    /** The short labels visible in the selector, in preset order. */
    public static List<String> namesFor(String country) {
        return Collections.unmodifiableList(new ArrayList<>(forRegion(country).keySet()));
    }

    /** Only exact, preconfigured labels for the selected region are allowed. */
    public static boolean contains(String country, String name) {
        return displayNameFor(country, name) != null;
    }

    /** Corresponding display text, or null if this label is not offered in this region. */
    public static String displayNameFor(String country, String name) {
        return name == null ? null : forRegion(country).get(name);
    }
}
