package io.github.kylepantall.budhop.core;

import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Tells Galaxy Buds apart from other paired devices, the same way the Mac
 * app does: by the Samsung services they offer (see BudsModel.swift).
 */
public final class GalaxyBuds {

    /**
     * The Mac app also tries the standard serial-port service. It is left
     * out here because plenty of unrelated devices offer it too.
     */
    private static final Set<String> SERVICES = new HashSet<>(Arrays.asList(
            "00001102-0000-1000-8000-00805f9b34fd",
            "2e73a4ad-332d-41fc-90e2-16bef06523f2",
            "f8620674-a1ed-41ab-a8b9-de9ad655729d"));

    private GalaxyBuds() {}

    public static boolean offers(Collection<String> serviceUuids) {
        if (serviceUuids == null) {
            return false;
        }
        for (String uuid : serviceUuids) {
            if (isBudsService(uuid)) {
                return true;
            }
        }
        return false;
    }

    public static boolean isBudsService(String uuid) {
        return uuid != null && SERVICES.contains(uuid.toLowerCase(Locale.ROOT));
    }

    /** The one candidate when there is exactly one, so nothing is picked by guesswork. */
    public static <T> T onlyOne(List<T> candidates) {
        return candidates != null && candidates.size() == 1 ? candidates.get(0) : null;
    }
}
