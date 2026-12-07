package nl.tentfinder.app;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure-Java BLE advertisement parser, classifier, and auto-detection engine
 * tailored for Radius Networks RadBeacon Locator Tents (RBT-008) and standard
 * proximity beacons (AltBeacon, iBeacon, Eddystone).
 */
public final class BeaconDetector {

    public static final int MFG_APPLE = 0x004C;
    public static final int MFG_MICROSOFT = 0x0006;
    public static final int MFG_SAMSUNG = 0x0075;
    public static final int MFG_GARMIN = 0x0087;
    public static final int MFG_BOSE = 0x009E;
    public static final int MFG_GOOGLE = 0x00E0;
    public static final int MFG_RADIUS_NETWORKS = 0x0118;
    public static final int MFG_SONY = 0x012D;
    public static final int MFG_HUAWEI = 0x027D;
    public static final int MFG_XIAOMI = 0x038F;

    public static final String RADIUS_DEFAULT_UUID = "2F234454-CF6D-4A0F-ADF2-F4911BA9FFA6";

    public static final int HIGH_CONFIDENCE_THRESHOLD = 70;
    public static final int MEDIUM_CONFIDENCE_THRESHOLD = 40;
    public static final int NEAR_ALERT_RSSI_THRESHOLD = -68;
    public static final int NEAR_PAIR_RSSI_THRESHOLD = -54;
    public static final int NEAR_PAIR_FALLBACK_RSSI = -60;
    public static final int NEAR_PAIR_MARGIN_DB = 6;

    private static final Pattern STRONG_NAME_PATTERN = Pattern.compile(
            "(rntent|radbeacon|flybuy|radpoint|radius\\s*net|radiusnetworks|(^|[^a-z])rbt([0-9_-]|$))",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern MEDIUM_NAME_PATTERN = Pattern.compile(
            "(table\\s*tent|smart\\s*tent|mcdonald|(^|[^a-z])(tent|locator|beacon|mcd)([0-9_-]|$))",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern TENT_NUMBER_PATTERN = Pattern.compile(
            "(?:rntent|table\\s*tent|smart\\s*tent|tent|mcd)[\\s_#-]*0*([1-9][0-9]{0,3})(?:[^0-9]|$)",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern CONSUMER_NAME_PATTERN = Pattern.compile(
            "(airpods|iphone|ipad|macbook|imac|galaxy|pixel|watch|\\bbuds\\b|\\bjbl\\b|\\bbose\\b|"
                    + "sonos|\\bsony\\b|wh-1000|wf-1000|garmin|fitbit|chromecast|bravia|webos|"
                    + "samsung|lg\\s*tv|philips|\\bhue\\b|xbox|playstation|tesla|oral-b|"
                    + "mi\\s*band|amazfit|printer|deskjet|laserjet|oneplus|redmi|huawei|"
                    + "\\boppo\\b|\\bvivo\\b|nothing\\s*ear|\\bbeats\\b|marshall|soundcore|\\banker\\b|"
                    + "kindle|echo\\s|alexa|nest\\s|homepod|apple\\s*tv|airtag)",
            Pattern.CASE_INSENSITIVE);

    private static final String[] EDDYSTONE_SCHEMES = {
            "http://www.", "https://www.", "http://", "https://"
    };
    private static final String[] EDDYSTONE_EXPANSIONS = {
            ".com/", ".org/", ".edu/", ".net/", ".info/", ".biz/", ".gov/",
            ".com", ".org", ".edu", ".net", ".info", ".biz", ".gov"
    };

    private BeaconDetector() {
    }

    public enum ConfidenceTier {
        HIGH,
        MEDIUM,
        LOW
    }

    public static final class RawAdvertisement {
        public final String address;
        public final String deviceName;
        public final int rssi;
        public final long timestampMs;
        public final Boolean connectable;
        public final Integer advertisedTxPower;
        public final Map<Integer, byte[]> manufacturerData;
        public final Map<String, byte[]> serviceData;
        public final List<String> serviceUuids;

        public RawAdvertisement(
                String address,
                String deviceName,
                int rssi,
                long timestampMs,
                Boolean connectable,
                Integer advertisedTxPower,
                Map<Integer, byte[]> manufacturerData,
                Map<String, byte[]> serviceData,
                List<String> serviceUuids) {
            this.address = address == null ? "" : address.toUpperCase(Locale.ROOT);
            this.deviceName = deviceName == null ? "" : deviceName.trim();
            this.rssi = rssi;
            this.timestampMs = timestampMs;
            this.connectable = connectable;
            this.advertisedTxPower = advertisedTxPower;
            this.manufacturerData = manufacturerData == null
                    ? Collections.emptyMap()
                    : manufacturerData;
            this.serviceData = serviceData == null
                    ? Collections.emptyMap()
                    : serviceData;
            this.serviceUuids = serviceUuids == null
                    ? Collections.emptyList()
                    : serviceUuids;
        }
    }

    public static final class BeaconRecord {
        public final String address;
        public String rawName = "";
        public int rssi = -100;
        public int smoothedRssi = -100;
        public int peakRssi = -100;
        public int hits = 0;
        public long firstSeen = 0L;
        public long lastSeen = 0L;
        public Boolean connectable;
        public Integer advertisedTxPower;

        public boolean hasRadiusNetworksMfg;
        public boolean isAltBeacon;
        public boolean isIBeacon;
        public boolean isRadiusDefaultUuid;
        public boolean isEddystoneUid;
        public boolean isEddystoneUrl;
        public boolean isEddystoneTlm;
        public boolean isEddystoneEid;
        public boolean hasEddystoneService;
        public boolean hasDfuService;

        public String beaconUuid = "";
        public int major = -1;
        public int minor = -1;
        public Integer calibratedTxPower1m;
        public Integer mfgReserved;

        public String eddystoneNamespace = "";
        public String eddystoneInstance = "";
        public String eddystoneUrl = "";
        public int batteryMv = -1;
        public double temperatureC = Double.NaN;
        public long tlmAdvCount = -1L;
        public long tlmUptimeSec = -1L;

        public String consumerLabel = "";
        public int primaryManufacturerId = -1;
        public String rawMfgHex = "";
        public String primaryServiceHex = "";
        public final Map<Integer, String> seenManufacturers = new LinkedHashMap<>();

        // Computed fields
        public int confidence = 0;
        public ConfidenceTier tier = ConfidenceTier.LOW;
        public final List<String> reasons = new ArrayList<>();
        public String displayName = "Onbekend BLE-apparaat";
        public String shortSummary = "";
        public String fingerprint = "";
        public String tentNumberHint = "";
        public double estimatedMeters = Double.NaN;

        public BeaconRecord(String address) {
            this.address = address;
        }

        public boolean hasBeaconProtocol() {
            return hasRadiusNetworksMfg
                    || isAltBeacon
                    || isIBeacon
                    || isEddystoneUid
                    || isEddystoneUrl
                    || isEddystoneTlm
                    || isEddystoneEid
                    || hasEddystoneService;
        }

        public boolean hasStrongTentName() {
            return !rawName.isEmpty() && STRONG_NAME_PATTERN.matcher(rawName).find();
        }

        public boolean hasMediumTentName() {
            return !rawName.isEmpty() && MEDIUM_NAME_PATTERN.matcher(rawName).find();
        }

        public boolean isLikelyConsumerOnly() {
            return !consumerLabel.isEmpty() && !hasStrongTentName() && !hasBeaconProtocol();
        }

        public String tierBadgeText() {
            if (tier == ConfidenceTier.HIGH) {
                return "ZEKER · " + confidence + "%";
            }
            if (tier == ConfidenceTier.MEDIUM) {
                return "MOGELIJK · " + confidence + "%";
            }
            if (!consumerLabel.isEmpty()) {
                return consumerLabel;
            }
            return "OVERIG";
        }

        public String protocolsLabel() {
            List<String> parts = new ArrayList<>();
            if (hasRadiusNetworksMfg) parts.add("Radius 0x0118");
            if (isAltBeacon) parts.add("AltBeacon");
            if (isIBeacon) parts.add("iBeacon");
            if (isEddystoneUid) parts.add("Eddystone-UID");
            if (isEddystoneUrl) parts.add("Eddystone-URL");
            if (isEddystoneTlm) parts.add("Eddystone-TLM");
            if (isEddystoneEid) parts.add("Eddystone-EID");
            if (parts.isEmpty() && hasEddystoneService) parts.add("Eddystone");
            return join(parts, " + ");
        }
    }

    public static final class AutoMatchResult {
        public final BeaconRecord record;
        public final boolean autoSelect;
        public final String explanation;

        public AutoMatchResult(BeaconRecord record, boolean autoSelect, String explanation) {
            this.record = record;
            this.autoSelect = autoSelect;
            this.explanation = explanation;
        }
    }

    public static String normalizeUuid(String rawUuid) {
        if (rawUuid == null) return "";
        String u = rawUuid.trim().toUpperCase(Locale.ROOT);
        if (u.length() == 36
                && u.startsWith("0000")
                && u.endsWith("-0000-1000-8000-00805F9B34FB")) {
            return u.substring(4, 8);
        }
        return u;
    }

    /**
     * Merges a new BLE advertisement into an existing record (or creates a new one),
     * preserving multi-slot beacon frames such as RadBeacon alternating between
     * AltBeacon, iBeacon, Eddystone-UID, Eddystone-TLM, and scan-response name.
     */
    public static BeaconRecord merge(BeaconRecord existing, RawAdvertisement adv) {
        BeaconRecord rec = existing == null ? new BeaconRecord(adv.address) : existing;

        if (rec.hits == 0) {
            rec.firstSeen = adv.timestampMs;
            rec.smoothedRssi = adv.rssi;
            rec.peakRssi = adv.rssi;
        } else {
            rec.smoothedRssi = Math.round(rec.smoothedRssi * 0.65f + adv.rssi * 0.35f);
            if (adv.rssi > rec.peakRssi) {
                rec.peakRssi = adv.rssi;
            }
        }
        rec.rssi = adv.rssi;
        rec.lastSeen = adv.timestampMs;
        rec.hits++;

        if (adv.connectable != null) {
            // Keep non-connectable signal if any slot advertises as a non-connectable beacon
            if (rec.connectable == null || !adv.connectable) {
                rec.connectable = adv.connectable;
            }
        }
        if (adv.advertisedTxPower != null && adv.advertisedTxPower > -127 && adv.advertisedTxPower < 20) {
            rec.advertisedTxPower = adv.advertisedTxPower;
        }

        if (!adv.deviceName.isEmpty() && !isPlaceholderName(adv.deviceName)) {
            if (rec.rawName.isEmpty()
                    || (!STRONG_NAME_PATTERN.matcher(rec.rawName).find()
                    && STRONG_NAME_PATTERN.matcher(adv.deviceName).find())
                    || adv.deviceName.length() > rec.rawName.length()) {
                rec.rawName = adv.deviceName;
            }
        }

        // Inspect advertised Service UUIDs
        for (String rawUuid : adv.serviceUuids) {
            String u = normalizeUuid(rawUuid);
            if ("FEAA".equals(u)) {
                rec.hasEddystoneService = true;
            } else if ("FE59".equals(u)) {
                rec.hasDfuService = true;
            } else if ("FE2C".equals(u) && rec.consumerLabel.isEmpty()) {
                rec.consumerLabel = "Google Fast Pair";
            } else if ("FEED".equals(u) && rec.consumerLabel.isEmpty()) {
                rec.consumerLabel = "Tile-tracker";
            } else if ("FE0F".equals(u) && rec.consumerLabel.isEmpty()) {
                rec.consumerLabel = "Philips Hue";
            } else if (u.startsWith("ADAB") && rec.consumerLabel.isEmpty()) {
                rec.consumerLabel = "Fitbit";
            }
        }

        // Inspect Service Data (e.g. Eddystone 0xFEAA)
        for (Map.Entry<String, byte[]> entry : adv.serviceData.entrySet()) {
            String u = normalizeUuid(entry.getKey());
            byte[] data = entry.getValue();
            if (data == null || data.length == 0) continue;

            if (rec.primaryServiceHex.isEmpty() || "FEAA".equals(u)) {
                rec.primaryServiceHex = u + ": " + toHex(data, 24);
            }
            if ("FEAA".equals(u)) {
                rec.hasEddystoneService = true;
                parseEddystone(rec, data);
            } else if ("FE2C".equals(u) && rec.consumerLabel.isEmpty()) {
                rec.consumerLabel = "Google Fast Pair";
            } else if ("FEED".equals(u) && rec.consumerLabel.isEmpty()) {
                rec.consumerLabel = "Tile-tracker";
            } else if ("FE0F".equals(u) && rec.consumerLabel.isEmpty()) {
                rec.consumerLabel = "Philips Hue";
            }
        }

        // Inspect Manufacturer Specific Data
        for (Map.Entry<Integer, byte[]> entry : adv.manufacturerData.entrySet()) {
            int companyId = entry.getKey() & 0xFFFF;
            byte[] data = entry.getValue();
            if (data == null) continue;

            String hex = toHex(data, 28);
            rec.seenManufacturers.put(companyId, hex);
            if (rec.primaryManufacturerId < 0 || companyId == MFG_RADIUS_NETWORKS) {
                rec.primaryManufacturerId = companyId;
                rec.rawMfgHex = String.format(Locale.ROOT, "0x%04X: %s", companyId, hex);
            }

            if (companyId == MFG_RADIUS_NETWORKS) {
                rec.hasRadiusNetworksMfg = true;
            }

            // AltBeacon: 0xBE 0xAC + 16B UUID + 2B major + 2B minor + 1B refRSSI + 1B reserved = 24 bytes
            if (data.length >= 24 && (data[0] & 0xFF) == 0xBE && (data[1] & 0xFF) == 0xAC) {
                rec.isAltBeacon = true;
                String uuid = formatUuid(data, 2);
                int maj = ((data[18] & 0xFF) << 8) | (data[19] & 0xFF);
                int min = ((data[20] & 0xFF) << 8) | (data[21] & 0xFF);
                int tx1m = data[22]; // signed 1-byte
                int reserved = data[23] & 0xFF;
                rec.beaconUuid = uuid;
                rec.major = maj;
                rec.minor = min;
                rec.calibratedTxPower1m = tx1m;
                rec.mfgReserved = reserved;
                if (RADIUS_DEFAULT_UUID.equalsIgnoreCase(uuid)) {
                    rec.isRadiusDefaultUuid = true;
                }
            } else if (companyId == MFG_APPLE) {
                // iBeacon: 0x02 0x15 + 16B UUID + 2B major + 2B minor + 1B txPower = 23 bytes
                if (data.length >= 23 && (data[0] & 0xFF) == 0x02 && (data[1] & 0xFF) == 0x15) {
                    rec.isIBeacon = true;
                    String uuid = formatUuid(data, 2);
                    int maj = ((data[18] & 0xFF) << 8) | (data[19] & 0xFF);
                    int min = ((data[20] & 0xFF) << 8) | (data[21] & 0xFF);
                    int tx1m = data[22]; // signed 1-byte
                    rec.beaconUuid = uuid;
                    rec.major = maj;
                    rec.minor = min;
                    rec.calibratedTxPower1m = tx1m;
                    if (RADIUS_DEFAULT_UUID.equalsIgnoreCase(uuid)) {
                        rec.isRadiusDefaultUuid = true;
                    }
                    // True iBeacon should not be labeled as ordinary Apple Continuity gadget
                    if (rec.consumerLabel.startsWith("Apple")) {
                        rec.consumerLabel = "";
                    }
                } else if (!rec.isIBeacon && data.length >= 1) {
                    rec.consumerLabel = classifyAppleType(data[0] & 0xFF);
                }
            } else if (companyId != MFG_RADIUS_NETWORKS && rec.consumerLabel.isEmpty()) {
                String brand = classifyConsumerManufacturer(companyId);
                if (!brand.isEmpty()) {
                    rec.consumerLabel = brand;
                }
            }
        }

        recomputeScore(rec);
        return rec;
    }

    private static void parseEddystone(BeaconRecord rec, byte[] data) {
        int frameType = data[0] & 0xFF;
        if (frameType == 0x00 && data.length >= 18) {
            // Eddystone-UID: [0]=0x00, [1]=txPower@0m, [2..11]=namespace(10B), [12..17]=instance(6B)
            rec.isEddystoneUid = true;
            int tx0m = data[1];
            if (rec.calibratedTxPower1m == null) {
                rec.calibratedTxPower1m = tx0m - 41;
            }
            rec.eddystoneNamespace = toHexRange(data, 2, 10);
            rec.eddystoneInstance = toHexRange(data, 12, 6);
        } else if (frameType == 0x10 && data.length >= 4) {
            // Eddystone-URL
            rec.isEddystoneUrl = true;
            int tx0m = data[1];
            if (rec.calibratedTxPower1m == null) {
                rec.calibratedTxPower1m = tx0m - 41;
            }
            rec.eddystoneUrl = decodeEddystoneUrl(data);
        } else if (frameType == 0x20 && data.length >= 14 && (data[1] & 0xFF) == 0x00) {
            // Eddystone-TLM unencrypted
            rec.isEddystoneTlm = true;
            int vbatt = ((data[2] & 0xFF) << 8) | (data[3] & 0xFF);
            if (vbatt > 0) {
                rec.batteryMv = vbatt;
            }
            int tempRaw = (data[4] << 8) | (data[5] & 0xFF);
            if (tempRaw != -32768) { // 0x8000 = unsupported
                rec.temperatureC = tempRaw / 256.0;
            }
            rec.tlmAdvCount = uint32(data, 6);
            rec.tlmUptimeSec = uint32(data, 10) / 10L;
        } else if (frameType == 0x30 && data.length >= 10) {
            // Eddystone-EID
            rec.isEddystoneEid = true;
            int tx0m = data[1];
            if (rec.calibratedTxPower1m == null) {
                rec.calibratedTxPower1m = tx0m - 41;
            }
        }
    }

    private static void recomputeScore(BeaconRecord rec) {
        rec.reasons.clear();
        int score = 0;

        boolean strongName = rec.hasStrongTentName();
        boolean mediumName = !strongName && rec.hasMediumTentName();
        boolean consumerName = !strongName && !rec.rawName.isEmpty()
                && CONSUMER_NAME_PATTERN.matcher(rec.rawName).find();

        if (strongName) {
            score += 78;
            rec.reasons.add("Naam matcht RadBeacon/RNTENT (" + rec.rawName + ")");
        } else if (mediumName) {
            score += 32;
            rec.reasons.add("Naam lijkt op tafelbordje/beacon (" + rec.rawName + ")");
        }

        if (rec.hasRadiusNetworksMfg) {
            score += 72;
            rec.reasons.add("Fabrikant: Radius Networks (0x0118)");
        }

        if (rec.isAltBeacon) {
            score += rec.hasRadiusNetworksMfg ? 30 : 48;
            rec.reasons.add(rec.major >= 0
                    ? "AltBeacon (Major " + rec.major + " · Minor " + rec.minor + ")"
                    : "AltBeacon-signaal");
        }

        if (rec.isIBeacon) {
            score += (rec.hasRadiusNetworksMfg || rec.isAltBeacon) ? 16 : 46;
            rec.reasons.add("iBeacon (Major " + rec.major + " · Minor " + rec.minor + ")");
        }

        if (rec.isRadiusDefaultUuid) {
            score += 35;
            rec.reasons.add("Standaard Radius Networks beacon-UUID");
        }

        boolean hasEddyId = rec.isEddystoneUid || rec.isEddystoneUrl || rec.isEddystoneEid;
        if (hasEddyId) {
            boolean alreadyBeacon = rec.hasRadiusNetworksMfg || rec.isAltBeacon || rec.isIBeacon;
            score += alreadyBeacon ? 15 : 46;
            if (rec.isEddystoneUid) {
                rec.reasons.add("Eddystone-UID (" + shortHex(rec.eddystoneInstance) + ")");
            } else if (rec.isEddystoneUrl && !rec.eddystoneUrl.isEmpty()) {
                rec.reasons.add("Eddystone-URL (" + rec.eddystoneUrl + ")");
            } else {
                rec.reasons.add("Eddystone-beacon (0xFEAA)");
            }
        } else if (rec.isEddystoneTlm) {
            boolean alreadyBeacon = rec.hasRadiusNetworksMfg || rec.isAltBeacon || rec.isIBeacon;
            score += alreadyBeacon ? 15 : 42;
        } else if (rec.hasEddystoneService) {
            boolean alreadyBeacon = rec.hasRadiusNetworksMfg || rec.isAltBeacon || rec.isIBeacon;
            score += alreadyBeacon ? 10 : 38;
            rec.reasons.add("Eddystone-service (0xFEAA)");
        }

        if (rec.isEddystoneTlm) {
            if (hasEddyId) {
                score += 12;
            }
            if (rec.batteryMv > 0) {
                rec.reasons.add(String.format(Locale.ROOT, "Telemetrie: %.2f V batterij", rec.batteryMv / 1000.0));
            } else {
                rec.reasons.add("Eddystone-TLM telemetrie");
            }
        }

        if (rec.hasDfuService && score >= 30) {
            score += 8;
            rec.reasons.add("Firmware/DFU-service (0xFE59)");
        }

        boolean protectedAsBeacon = strongName || rec.hasRadiusNetworksMfg || rec.hasBeaconProtocol();

        if (!protectedAsBeacon) {
            if (!rec.consumerLabel.isEmpty()) {
                int penalty = rec.consumerLabel.startsWith("Apple") ? 45
                        : rec.consumerLabel.startsWith("Windows") ? 40 : 32;
                score -= penalty;
                rec.reasons.add("Herkenning: " + rec.consumerLabel + " (geen bordje)");
            } else if (consumerName) {
                rec.consumerLabel = "Consumentenapparaat";
                score -= 35;
                rec.reasons.add("Naam hoort bij telefoon/audio/TV");
            }
        } else if (rec.consumerLabel.equals("Consumentenapparaat") && (strongName || rec.hasRadiusNetworksMfg)) {
            rec.consumerLabel = "";
        }

        if (Boolean.FALSE.equals(rec.connectable) && rec.consumerLabel.isEmpty()) {
            score += 10;
            rec.reasons.add("Zendt als niet-verbindbare beacon");
        }

        if (rec.hits >= 3 && score >= 30 && !rec.isLikelyConsumerOnly()) {
            score += 6;
            rec.reasons.add("Stabiel herhaald signaal (" + rec.hits + "×)");
        }

        if (rec.reasons.isEmpty()) {
            rec.reasons.add("Geen specifiek beacon-kenmerk gevonden");
        }

        rec.confidence = Math.max(0, Math.min(100, score));
        if (rec.confidence >= HIGH_CONFIDENCE_THRESHOLD) {
            rec.tier = ConfidenceTier.HIGH;
        } else if (rec.confidence >= MEDIUM_CONFIDENCE_THRESHOLD) {
            rec.tier = ConfidenceTier.MEDIUM;
        } else {
            rec.tier = ConfidenceTier.LOW;
        }

        // Extract possible tent number hint
        rec.tentNumberHint = extractTentNumber(rec);

        // Compute stable logical fingerprint (survives MAC randomization if beacon rotates address)
        if (rec.isAltBeacon && !rec.beaconUuid.isEmpty() && rec.major >= 0 && rec.minor >= 0) {
            rec.fingerprint = "altbeacon:" + rec.beaconUuid + ":" + rec.major + ":" + rec.minor;
        } else if (rec.isIBeacon && !rec.beaconUuid.isEmpty() && rec.major >= 0 && rec.minor >= 0) {
            rec.fingerprint = "ibeacon:" + rec.beaconUuid + ":" + rec.major + ":" + rec.minor;
        } else if (rec.isEddystoneUid && !rec.eddystoneNamespace.isEmpty() && !rec.eddystoneInstance.isEmpty()) {
            rec.fingerprint = "eddystone:" + rec.eddystoneNamespace + ":" + rec.eddystoneInstance;
        } else {
            rec.fingerprint = "";
        }

        // Friendly auto display name
        rec.displayName = buildDisplayName(rec);
        rec.shortSummary = buildShortSummary(rec);

        // Rough distance estimate (only when calibrated TX power at 1m is advertised)
        if (rec.calibratedTxPower1m != null && rec.smoothedRssi > -100 && rec.calibratedTxPower1m < 0) {
            double exponent = (rec.calibratedTxPower1m - rec.smoothedRssi) / 25.0; // n = 2.5 indoor
            double meters = Math.pow(10.0, exponent);
            rec.estimatedMeters = Math.max(0.1, Math.min(50.0, meters));
        } else {
            rec.estimatedMeters = Double.NaN;
        }
    }

    private static String extractTentNumber(BeaconRecord rec) {
        if (!rec.rawName.isEmpty()) {
            Matcher m = TENT_NUMBER_PATTERN.matcher(rec.rawName);
            if (m.find()) {
                return m.group(1);
            }
        }
        if ((rec.isAltBeacon || rec.isIBeacon) && rec.minor > 0 && rec.minor <= 9999) {
            return Integer.toString(rec.minor);
        }
        return "";
    }

    private static String buildDisplayName(BeaconRecord rec) {
        if (!rec.rawName.isEmpty()) {
            return rec.rawName;
        }
        String suffix = rec.tentNumberHint.isEmpty() ? "" : " #" + rec.tentNumberHint;
        if (rec.hasRadiusNetworksMfg) {
            return "RadBeacon" + suffix;
        }
        if (rec.isAltBeacon) {
            return "AltBeacon" + suffix;
        }
        if (rec.isIBeacon) {
            return (rec.isRadiusDefaultUuid ? "RadBeacon (iBeacon)" : "iBeacon") + suffix;
        }
        if (rec.isEddystoneUid || rec.isEddystoneUrl || rec.isEddystoneEid || rec.isEddystoneTlm || rec.hasEddystoneService) {
            if (!rec.eddystoneInstance.isEmpty()) {
                return "Eddystone · " + shortHex(rec.eddystoneInstance);
            }
            return "Eddystone Beacon";
        }
        if (!rec.consumerLabel.isEmpty()) {
            return rec.consumerLabel;
        }
        return "Onbekend BLE-apparaat";
    }

    private static String buildShortSummary(BeaconRecord rec) {
        List<String> parts = new ArrayList<>();
        String proto = rec.protocolsLabel();
        if (!proto.isEmpty()) {
            parts.add(proto);
        }
        if ((rec.isAltBeacon || rec.isIBeacon) && rec.major >= 0 && rec.minor >= 0) {
            parts.add("ID " + rec.major + "/" + rec.minor);
        } else if (rec.hasStrongTentName() && !rec.tentNumberHint.isEmpty()) {
            parts.add("nr. " + rec.tentNumberHint);
        }
        if (rec.batteryMv > 0) {
            parts.add(String.format(Locale.ROOT, "%.2fV", rec.batteryMv / 1000.0));
        }
        if (!Double.isNaN(rec.temperatureC)) {
            parts.add(String.format(Locale.ROOT, "%.1f°C", rec.temperatureC));
        }
        if (parts.isEmpty() && !rec.consumerLabel.isEmpty()) {
            parts.add("Waarschijnlijk geen bordje");
        }
        return join(parts, " · ");
    }

    /**
     * Picks an automatic target or a 1-tap suggestion from active beacons.
     * Returns null when nothing convincing has been heard yet.
     */
    public static AutoMatchResult evaluateAutoMatch(
            Collection<BeaconRecord> records,
            long scanElapsedMs,
            Collection<String> ignoredAddresses) {
        List<BeaconRecord> highs = new ArrayList<>();
        List<BeaconRecord> mediums = new ArrayList<>();

        for (BeaconRecord r : records) {
            if (ignoredAddresses != null && ignoredAddresses.contains(r.address)) {
                continue;
            }
            if (r.tier == ConfidenceTier.HIGH) {
                highs.add(r);
            } else if (r.tier == ConfidenceTier.MEDIUM) {
                mediums.add(r);
            }
        }

        if (!highs.isEmpty()) {
            Collections.sort(highs, (a, b) -> {
                if (Math.abs(a.confidence - b.confidence) >= 15) {
                    return Integer.compare(b.confidence, a.confidence);
                }
                int rssiCmp = Integer.compare(b.smoothedRssi, a.smoothedRssi);
                if (rssiCmp != 0) return rssiCmp;
                return Integer.compare(b.confidence, a.confidence);
            });
            BeaconRecord best = highs.get(0);
            if (highs.size() == 1 && (best.hits >= 2 || scanElapsedMs >= 1800L)) {
                return new AutoMatchResult(best, true,
                        "Automatisch herkend: " + best.displayName + " (" + best.confidence + "% match)");
            }
            if (scanElapsedMs >= 2200L && best.hits >= 2) {
                String note = highs.size() > 1
                        ? "Sterkste van " + highs.size() + " herkende bordjes gekozen (" + best.smoothedRssi + " dBm)"
                        : "Automatisch herkend: " + best.displayName + " (" + best.confidence + "% match)";
                return new AutoMatchResult(best, true, note);
            }
            return new AutoMatchResult(best, false,
                    "Bordje gedetecteerd (" + best.confidence + "%), even bevestigen…");
        }

        if (!mediums.isEmpty()) {
            Collections.sort(mediums, (a, b) -> {
                int rssiCmp = Integer.compare(b.smoothedRssi, a.smoothedRssi);
                if (rssiCmp != 0) return rssiCmp;
                return Integer.compare(b.confidence, a.confidence);
            });
            BeaconRecord best = mediums.get(0);
            boolean clearlyClosest = mediums.size() == 1
                    || (best.smoothedRssi - mediums.get(1).smoothedRssi >= 8);
            // Unambiguous close beacon after brief scan window -> auto-select with easy undo banner
            if (scanElapsedMs >= 3500L
                    && best.confidence >= 55
                    && best.hits >= 3
                    && best.smoothedRssi >= -62
                    && clearlyClosest) {
                return new AutoMatchResult(best, true,
                        "Dichtstbijzijnde beacon automatisch gekozen (" + best.confidence + "% match)");
            }
            if (scanElapsedMs >= 1500L) {
                return new AutoMatchResult(best, false,
                        "Mogelijk bordje gevonden (" + best.confidence + "% match)");
            }
        }

        return null;
    }

    /**
     * Touch / near-field pairing ("Houd telefoon tegen bordje").
     * Works even for proprietary BLE tents with no name and no standard beacon header.
     */
    public static AutoMatchResult evaluateNearFieldPair(
            Collection<BeaconRecord> records,
            long pairElapsedMs,
            boolean finalCheck) {
        List<BeaconRecord> primary = new ArrayList<>();
        List<BeaconRecord> fallbackConsumer = new ArrayList<>();

        for (BeaconRecord r : records) {
            if (r.isLikelyConsumerOnly()) {
                fallbackConsumer.add(r);
            } else {
                primary.add(r);
            }
        }

        List<BeaconRecord> pool = !primary.isEmpty() ? primary : fallbackConsumer;
        if (pool.isEmpty()) return null;

        Collections.sort(pool, (a, b) -> {
            int rssiCmp = Integer.compare(b.smoothedRssi, a.smoothedRssi);
            if (rssiCmp != 0) return rssiCmp;
            return Integer.compare(b.confidence, a.confidence);
        });

        BeaconRecord top = pool.get(0);
        int margin = pool.size() > 1 ? (top.smoothedRssi - pool.get(1).smoothedRssi) : 99;

        if (!finalCheck) {
            if (pairElapsedMs >= 2000L
                    && top.hits >= 2
                    && top.smoothedRssi >= NEAR_PAIR_RSSI_THRESHOLD
                    && margin >= NEAR_PAIR_MARGIN_DB
                    && !top.isLikelyConsumerOnly()) {
                return new AutoMatchResult(top, true,
                        "Dichtbij gekoppeld (" + top.smoothedRssi + " dBm)");
            }
            return new AutoMatchResult(top, false,
                    "Dichtstbij: " + top.displayName + " (" + top.smoothedRssi + " dBm)");
        }

        if (top.smoothedRssi >= NEAR_PAIR_FALLBACK_RSSI && !top.isLikelyConsumerOnly()) {
            return new AutoMatchResult(top, margin >= NEAR_PAIR_MARGIN_DB,
                    "Sterkste signaal dichtbij: " + top.displayName + " (" + top.smoothedRssi + " dBm)");
        }
        return null;
    }

    /**
     * Smart list ordering: HIGH tent matches first, then MEDIUM beacons,
     * then unknown BLE devices, and known consumer gadgets last.
     * Within each group, sorts by strongest smoothed RSSI.
     */
    public static final Comparator<BeaconRecord> SMART_COMPARATOR = (a, b) -> {
        int groupA = sortGroup(a);
        int groupB = sortGroup(b);
        if (groupA != groupB) return Integer.compare(groupA, groupB);
        int rssiCmp = Integer.compare(b.smoothedRssi, a.smoothedRssi);
        if (rssiCmp != 0) return rssiCmp;
        return Integer.compare(b.confidence, a.confidence);
    };

    private static int sortGroup(BeaconRecord r) {
        if (r.tier == ConfidenceTier.HIGH) return 0;
        if (r.tier == ConfidenceTier.MEDIUM) return 1;
        if (!r.isLikelyConsumerOnly()) return 2;
        return 3;
    }

    private static boolean isPlaceholderName(String name) {
        String low = name.toLowerCase(Locale.ROOT);
        return low.equals("unknown") || low.equals("onbekend") || low.equals("onbekende ble-beacon");
    }

    private static String classifyAppleType(int type) {
        switch (type) {
            case 0x05:
                return "Apple (AirDrop)";
            case 0x07:
            case 0x19:
                return "Apple (AirPods/Beats)";
            case 0x09:
            case 0x0A:
                return "Apple (AirPlay)";
            case 0x0C:
                return "Apple (Handoff)";
            case 0x0F:
                return "Apple (Nearby)";
            case 0x10:
                return "Apple (iPhone/Mac)";
            case 0x12:
                return "Apple (Find My)";
            default:
                return "Apple-apparaat";
        }
    }

    private static String classifyConsumerManufacturer(int companyId) {
        switch (companyId) {
            case MFG_MICROSOFT:
                return "Windows / Microsoft";
            case MFG_SAMSUNG:
                return "Samsung";
            case MFG_GOOGLE:
                return "Google / Android";
            case MFG_SONY:
                return "Sony";
            case MFG_BOSE:
                return "Bose";
            case MFG_GARMIN:
                return "Garmin";
            case MFG_XIAOMI:
                return "Xiaomi";
            case MFG_HUAWEI:
                return "Huawei";
            default:
                return "";
        }
    }

    private static String decodeEddystoneUrl(byte[] data) {
        int schemeIdx = data[2] & 0xFF;
        if (schemeIdx >= EDDYSTONE_SCHEMES.length) return "";
        StringBuilder sb = new StringBuilder(EDDYSTONE_SCHEMES[schemeIdx]);
        for (int i = 3; i < data.length; i++) {
            int b = data[i] & 0xFF;
            if (b < EDDYSTONE_EXPANSIONS.length) {
                sb.append(EDDYSTONE_EXPANSIONS[b]);
            } else if (b >= 0x21 && b <= 0x7E) {
                sb.append((char) b);
            }
        }
        return sb.toString();
    }

    private static String formatUuid(byte[] data, int offset) {
        StringBuilder sb = new StringBuilder(36);
        for (int i = 0; i < 16; i++) {
            if (i == 4 || i == 6 || i == 8 || i == 10) sb.append('-');
            sb.append(String.format(Locale.ROOT, "%02X", data[offset + i] & 0xFF));
        }
        return sb.toString();
    }

    private static String toHex(byte[] data, int maxBytes) {
        int len = Math.min(data.length, maxBytes);
        StringBuilder sb = new StringBuilder(len * 2 + 1);
        for (int i = 0; i < len; i++) {
            sb.append(String.format(Locale.ROOT, "%02X", data[i] & 0xFF));
        }
        if (data.length > maxBytes) sb.append("…");
        return sb.toString();
    }

    private static String toHexRange(byte[] data, int offset, int length) {
        StringBuilder sb = new StringBuilder(length * 2);
        for (int i = 0; i < length && offset + i < data.length; i++) {
            sb.append(String.format(Locale.ROOT, "%02X", data[offset + i] & 0xFF));
        }
        return sb.toString();
    }

    private static String shortHex(String hex) {
        if (hex == null || hex.isEmpty()) return "";
        return hex.length() > 8 ? hex.substring(hex.length() - 8) : hex;
    }

    private static long uint32(byte[] data, int offset) {
        return ((long) (data[offset] & 0xFF) << 24)
                | ((long) (data[offset + 1] & 0xFF) << 16)
                | ((long) (data[offset + 2] & 0xFF) << 8)
                | ((long) (data[offset + 3] & 0xFF));
    }

    private static String join(List<String> items, String sep) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) sb.append(sep);
            sb.append(items.get(i));
        }
        return sb.toString();
    }
}
