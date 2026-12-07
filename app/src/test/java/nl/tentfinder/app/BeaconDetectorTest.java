package nl.tentfinder.app;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import nl.tentfinder.app.BeaconDetector.AutoMatchResult;
import nl.tentfinder.app.BeaconDetector.BeaconRecord;
import nl.tentfinder.app.BeaconDetector.ConfidenceTier;
import nl.tentfinder.app.BeaconDetector.RawAdvertisement;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class BeaconDetectorTest {

    @Test
    public void detectsStrongTentNameAndExtractsNumber() {
        RawAdvertisement adv = new RawAdvertisement(
                "aa:bb:cc:dd:ee:01",
                "RNTENT-042",
                -60,
                1000L,
                false,
                null,
                null,
                null,
                null);
        BeaconRecord rec = BeaconDetector.merge(null, adv);

        assertEquals("AA:BB:CC:DD:EE:01", rec.address);
        assertEquals(ConfidenceTier.HIGH, rec.tier);
        assertTrue("Expected high confidence >= 80, got " + rec.confidence, rec.confidence >= 80);
        assertEquals("42", rec.tentNumberHint);
        assertEquals("RNTENT-042", rec.displayName);
    }

    @Test
    public void doesNotMistakeModelRbt008ForTentNumber() {
        RawAdvertisement adv = new RawAdvertisement(
                "AA:BB:CC:DD:EE:02",
                "RBT-008",
                -64,
                1000L,
                false,
                null,
                null,
                null,
                null);
        BeaconRecord rec = BeaconDetector.merge(null, adv);

        assertEquals(ConfidenceTier.HIGH, rec.tier);
        assertEquals("", rec.tentNumberHint);
    }

    @Test
    public void parsesUnnamedRadiusNetworksAltBeacon() {
        byte[] payload = new byte[24];
        payload[0] = (byte) 0xBE;
        payload[1] = (byte) 0xAC;
        // UUID 2F234454-CF6D-4A0F-ADF2-F4911BA9FFA6
        byte[] uuid = hexBytes("2F234454CF6D4A0FADF2F4911BA9FFA6");
        System.arraycopy(uuid, 0, payload, 2, 16);
        payload[18] = 0x00;
        payload[19] = 0x05; // major 5
        payload[20] = 0x00;
        payload[21] = 0x2A; // minor 42
        payload[22] = (byte) -59; // txPower @1m
        payload[23] = 0x01; // mfg reserved

        Map<Integer, byte[]> mfg = new LinkedHashMap<>();
        mfg.put(BeaconDetector.MFG_RADIUS_NETWORKS, payload);

        RawAdvertisement adv = new RawAdvertisement(
                "11:22:33:44:55:66",
                null,
                -59,
                1000L,
                false,
                null,
                mfg,
                null,
                null);
        BeaconRecord rec = BeaconDetector.merge(null, adv);

        assertTrue(rec.hasRadiusNetworksMfg);
        assertTrue(rec.isAltBeacon);
        assertTrue(rec.isRadiusDefaultUuid);
        assertEquals(BeaconDetector.RADIUS_DEFAULT_UUID, rec.beaconUuid);
        assertEquals(5, rec.major);
        assertEquals(42, rec.minor);
        assertEquals(Integer.valueOf(-59), rec.calibratedTxPower1m);
        assertEquals(Integer.valueOf(1), rec.mfgReserved);
        assertEquals(ConfidenceTier.HIGH, rec.tier);
        assertEquals(100, rec.confidence);
        assertEquals("RadBeacon #42", rec.displayName);
        assertEquals("altbeacon:" + BeaconDetector.RADIUS_DEFAULT_UUID + ":5:42", rec.fingerprint);
        assertEquals(1.0, rec.estimatedMeters, 0.05);
    }

    @Test
    public void detectsProprietaryRadiusNetworksFrameWithoutName() {
        Map<Integer, byte[]> mfg = new LinkedHashMap<>();
        mfg.put(BeaconDetector.MFG_RADIUS_NETWORKS, hexBytes("010203040506"));

        RawAdvertisement adv = new RawAdvertisement(
                "11:22:33:44:55:77",
                "",
                -66,
                1000L,
                null,
                null,
                mfg,
                null,
                null);
        BeaconRecord rec = BeaconDetector.merge(null, adv);

        assertTrue(rec.hasRadiusNetworksMfg);
        assertEquals(ConfidenceTier.HIGH, rec.tier);
        assertTrue(rec.confidence >= 70);
        assertEquals("RadBeacon", rec.displayName);
    }

    @Test
    public void distinguishesIBeaconFromAppleConsumerDevices() {
        // Generic iBeacon (non-Radius UUID)
        byte[] ib = new byte[23];
        ib[0] = 0x02;
        ib[1] = 0x15;
        byte[] uuid = hexBytes("E2C56DB5DFFB48D2B060D0F5A71096E0");
        System.arraycopy(uuid, 0, ib, 2, 16);
        ib[18] = 0x00;
        ib[19] = 0x0C; // major 12
        ib[20] = 0x00;
        ib[21] = 0x07; // minor 7
        ib[22] = (byte) -59;

        BeaconRecord ibeacon = BeaconDetector.merge(null, new RawAdvertisement(
                "AA:00:00:00:00:01", null, -58, 1000L, false, null,
                Collections.singletonMap(BeaconDetector.MFG_APPLE, ib), null, null));

        assertTrue(ibeacon.isIBeacon);
        assertEquals("", ibeacon.consumerLabel);
        assertEquals(ConfidenceTier.MEDIUM, ibeacon.tier);
        assertEquals("iBeacon #7", ibeacon.displayName);

        // Apple AirPods (0x07) very close at -38 dBm
        BeaconRecord airpods = BeaconDetector.merge(null, new RawAdvertisement(
                "AA:00:00:00:00:02", null, -38, 1000L, true, null,
                Collections.singletonMap(BeaconDetector.MFG_APPLE, hexBytes("0719010E20")), null, null));

        assertFalse(airpods.isIBeacon);
        assertEquals("Apple (AirPods/Beats)", airpods.consumerLabel);
        assertEquals(ConfidenceTier.LOW, airpods.tier);
        assertEquals(0, airpods.confidence);
        assertTrue(airpods.isLikelyConsumerOnly());

        // Apple iPhone Nearby Info (0x10)
        BeaconRecord iphone = BeaconDetector.merge(null, new RawAdvertisement(
                "AA:00:00:00:00:03", null, -40, 1000L, true, null,
                Collections.singletonMap(BeaconDetector.MFG_APPLE, hexBytes("10050118")), null, null));

        assertEquals("Apple (iPhone/Mac)", iphone.consumerLabel);
        assertEquals(ConfidenceTier.LOW, iphone.tier);
        assertEquals(0, iphone.confidence);

        // Smart sort puts iBeacon above super-close AirPods
        List<BeaconRecord> list = new ArrayList<>(Arrays.asList(airpods, iphone, ibeacon));
        Collections.sort(list, BeaconDetector.SMART_COMPARATOR);
        assertEquals(ibeacon.address, list.get(0).address);
    }

    @Test
    public void mergesMultiSlotEddystoneUidAndTlmTelemetry() {
        String feaaFull = "0000feaa-0000-1000-8000-00805f9b34fb";
        // Eddystone-UID: 0x00, tx0m=-18 (=> -59 @1m), 10B namespace, 6B instance
        byte[] uid = hexBytes("00EE0102030405060708090AAABBCCDDEEFF");
        BeaconRecord rec = BeaconDetector.merge(null, new RawAdvertisement(
                "CC:DD:EE:FF:00:11", null, -65, 1000L, false, null,
                null, Collections.singletonMap(feaaFull, uid), Collections.singletonList(feaaFull)));

        // Eddystone-TLM: 0x20, ver 0x00, vbatt=2980mV (0x0BA4), temp=21.5C (0x1580), adv=100, sec=300 (3000 ticks)
        byte[] tlm = hexBytes("20000BA415800000006400000BB8");
        rec = BeaconDetector.merge(rec, new RawAdvertisement(
                "CC:DD:EE:FF:00:11", null, -61, 1500L, false, null,
                null, Collections.singletonMap(feaaFull, tlm), null));

        assertTrue(rec.isEddystoneUid);
        assertTrue(rec.isEddystoneTlm);
        assertEquals(2980, rec.batteryMv);
        assertEquals(21.5, rec.temperatureC, 0.01);
        assertEquals(100L, rec.tlmAdvCount);
        assertEquals(300L, rec.tlmUptimeSec);
        assertEquals(Integer.valueOf(-59), rec.calibratedTxPower1m);
        assertEquals("eddystone:0102030405060708090A:AABBCCDDEEFF", rec.fingerprint);
        assertTrue("Multi-slot Eddystone should be high confidence >= 65", rec.confidence >= 65);
    }

    @Test
    public void autoMatchSelectsStrongestHighConfidenceTentAndSkipsIgnored() {
        BeaconRecord farTent = BeaconDetector.merge(null, new RawAdvertisement(
                "00:00:00:00:00:01", "RNTENT-10", -82, 1000L, false, null, null, null, null));
        farTent = BeaconDetector.merge(farTent, new RawAdvertisement(
                "00:00:00:00:00:01", "RNTENT-10", -80, 1500L, false, null, null, null, null));

        BeaconRecord nearTent = BeaconDetector.merge(null, new RawAdvertisement(
                "00:00:00:00:00:02", "RNTENT-25", -54, 1000L, false, null, null, null, null));
        nearTent = BeaconDetector.merge(nearTent, new RawAdvertisement(
                "00:00:00:00:00:02", "RNTENT-25", -52, 1500L, false, null, null, null, null));

        BeaconRecord windowsLaptop = BeaconDetector.merge(null, new RawAdvertisement(
                "00:00:00:00:00:03", "Laptop", -35, 1000L, true, null,
                Collections.singletonMap(BeaconDetector.MFG_MICROSOFT, hexBytes("010920")), null, null));

        List<BeaconRecord> all = Arrays.asList(farTent, nearTent, windowsLaptop);

        // Before 2.2s with multiple tents: suggests best without locking immediately
        AutoMatchResult early = BeaconDetector.evaluateAutoMatch(all, 1000L, Collections.emptySet());
        assertNotNull(early);
        assertFalse(early.autoSelect);
        assertEquals(nearTent.address, early.record.address);

        // After 2.2s: auto-selects closest recognized tent
        AutoMatchResult ready = BeaconDetector.evaluateAutoMatch(all, 2500L, Collections.emptySet());
        assertNotNull(ready);
        assertTrue(ready.autoSelect);
        assertEquals(nearTent.address, ready.record.address);

        // If user skips nearTent, picks farTent next (never Windows laptop)
        AutoMatchResult afterSkip = BeaconDetector.evaluateAutoMatch(
                all, 2500L, Collections.singleton(nearTent.address));
        assertNotNull(afterSkip);
        assertTrue(afterSkip.autoSelect);
        assertEquals(farTent.address, afterSkip.record.address);

        // If both skipped, returns null (Windows laptop never suggested)
        AutoMatchResult none = BeaconDetector.evaluateAutoMatch(
                all, 5000L, Arrays.asList(nearTent.address, farTent.address));
        assertNull(none);
    }

    @Test
    public void nearFieldPairingWorksForUnknownCustomBeacon() {
        BeaconRecord customTent = BeaconDetector.merge(null, new RawAdvertisement(
                "DE:AD:BE:EF:00:01", null, -46, 1000L, false, null,
                Collections.singletonMap(0x9999, hexBytes("CAFEBABE")), null, null));
        customTent = BeaconDetector.merge(customTent, new RawAdvertisement(
                "DE:AD:BE:EF:00:01", null, -44, 1500L, false, null,
                Collections.singletonMap(0x9999, hexBytes("CAFEBABE")), null, null));

        BeaconRecord distantUnknown = BeaconDetector.merge(null, new RawAdvertisement(
                "DE:AD:BE:EF:00:02", null, -72, 1000L, false, null, null, null, null));

        // Even if an Apple iPhone is right next to the user, consumer devices are excluded from primary pool
        BeaconRecord iphone = BeaconDetector.merge(null, new RawAdvertisement(
                "DE:AD:BE:EF:00:03", null, -35, 1000L, true, null,
                Collections.singletonMap(BeaconDetector.MFG_APPLE, hexBytes("100501")), null, null));

        AutoMatchResult res = BeaconDetector.evaluateNearFieldPair(
                Arrays.asList(distantUnknown, iphone, customTent), 2500L, false);
        assertNotNull(res);
        assertTrue(res.autoSelect);
        assertEquals(customTent.address, res.record.address);
    }

    private static byte[] hexBytes(String hex) {
        int len = hex.length();
        byte[] out = new byte[len / 2];
        for (int i = 0; i < len; i += 2) {
            out[i / 2] = (byte) Integer.parseInt(hex.substring(i, i + 2), 16);
        }
        return out;
    }
}
