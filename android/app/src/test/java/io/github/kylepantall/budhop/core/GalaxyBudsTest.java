package io.github.kylepantall.budhop.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

public class GalaxyBudsTest {

    private static final String SAMSUNG = "2e73a4ad-332d-41fc-90e2-16bef06523f2";
    private static final String SERIAL_PORT = "00001101-0000-1000-8000-00805f9b34fb";
    private static final String AUDIO_SINK = "0000110b-0000-1000-8000-00805f9b34fb";

    @Test
    public void aDeviceOfferingASamsungBudsServiceIsBuds() {
        assertTrue(GalaxyBuds.offers(Arrays.asList(AUDIO_SINK, SAMSUNG)));
    }

    @Test
    public void theCaseOfTheLettersDoesNotMatter() {
        assertTrue(GalaxyBuds.offers(Collections.singletonList(SAMSUNG.toUpperCase())));
    }

    @Test
    public void ordinaryHeadphonesAreNotBuds() {
        assertFalse(GalaxyBuds.offers(Arrays.asList(AUDIO_SINK, SERIAL_PORT)));
    }

    @Test
    public void aDeviceWithNoKnownServicesIsNotBuds() {
        assertFalse(GalaxyBuds.offers(null));
        assertFalse(GalaxyBuds.offers(Collections.emptyList()));
        assertFalse(GalaxyBuds.offers(Collections.singletonList(null)));
    }

    @Test
    public void onlyASingleCandidateIsPicked() {
        assertEquals("a", GalaxyBuds.onlyOne(Collections.singletonList("a")));
        assertNull(GalaxyBuds.onlyOne(Arrays.asList("a", "b")));
        assertNull(GalaxyBuds.onlyOne(Collections.emptyList()));
        assertNull(GalaxyBuds.onlyOne(null));
    }
}
