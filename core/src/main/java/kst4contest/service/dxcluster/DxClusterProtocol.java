package kst4contest.service.dxcluster;

import java.math.BigDecimal;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Standard user-side DX Cluster command and realtime spot syntax. */
public final class DxClusterProtocol {
    static final int MAX_LINE = 2048;
    private static final Pattern CALL = Pattern.compile("[A-Z0-9][A-Z0-9/\\-]{1,23}", Pattern.CASE_INSENSITIVE);
    private static final Pattern SPOT = Pattern.compile(
            "^DX de ([A-Z0-9/#-]{2,30}): +([0-9]{1,12}(?:\\.[0-9]{1,8})?) +([A-Z0-9/\\-]{2,24})(?: +.*?)? +((?:[01][0-9]|2[0-3])[0-5][0-9]Z)(?: +[^\\r\\n]*)?$",
            Pattern.CASE_INSENSITIVE);

    private DxClusterProtocol() { }

    public static boolean isCallsign(String text) {
        return text != null && CALL.matcher(text).matches()
                && text.chars().anyMatch(Character::isLetter) && text.chars().anyMatch(Character::isDigit);
    }

    public static boolean isSafeCommandText(String value, int maxLength) {
        return value != null && value.length() <= maxLength
                && value.chars().allMatch(c -> c >= 32 && c <= 126);
    }

    /** Accept positive explicit frequencies in MHz, never apply a relative-band fallback. */
    public static String spotCommand(String mhz, String callsign, String comment) {
        String call = callsign == null ? "" : callsign.trim().toUpperCase(Locale.ROOT);
        String remark = comment == null ? "" : comment.trim();
        if (!isCallsign(call)) throw new IllegalArgumentException("Invalid DX callsign");
        if (!isSafeCommandText(remark, 120)) throw new IllegalArgumentException("Invalid DX comment");
        BigDecimal khz = frequencyKhz(mhz);
        BigDecimal normalized = khz.stripTrailingZeros();
        return "DX " + normalized.setScale(Math.max(1, normalized.scale())).toPlainString() + " " + call
                + (remark.isEmpty() ? "" : " " + remark);
    }

    public static BigDecimal frequencyKhz(String mhz) {
        if (mhz == null || !mhz.trim().matches("[0-9]{1,6}(?:[.,][0-9]{1,6})?")) {
            throw new IllegalArgumentException("Invalid frequency in MHz");
        }
        BigDecimal value = new BigDecimal(mhz.trim().replace(',', '.')).movePointRight(3);
        if (value.signum() <= 0) throw new IllegalArgumentException("Invalid frequency in MHz");
        return value;
    }

    /**
     * Converts an unambiguous stored own QRG to MHz for the manual spot editor.
     * Handles the existing MHz.kHz.sub-kHz and compact kHz notation without
     * completing relative QRGs from a fallback band.
     */
    public static String explicitOwnQrgMhz(String ownQrg) {
        if (ownQrg == null) return "";
        String text = ownQrg.trim().replace(" ", "").replace(',', '.');
        Matcher multipart = Pattern.compile("^([0-9]{2,5})\\.([0-9]{3})\\.([0-9]{1,2})$").matcher(text);
        Matcher compact = Pattern.compile("^([0-9]{2,5})([0-9]{3})(?:\\.([0-9]{1,2}))?$").matcher(text);
        String mhz;
        if (multipart.matches()) {
            mhz = multipart.group(1) + "." + multipart.group(2) + multipart.group(3);
        } else if (text.matches("[0-9]{2,5}\\.[0-9]{1,6}")) {
            mhz = text;
        } else if (compact.matches()) {
            mhz = compact.group(1) + "." + compact.group(2)
                    + (compact.group(3) == null ? "" : compact.group(3));
        } else {
            return "";
        }
        try {
            frequencyKhz(mhz);
            return new BigDecimal(mhz).stripTrailingZeros().toPlainString();
        } catch (IllegalArgumentException ignored) {
            return "";
        }
    }

    public static DxClusterSpot parseSpot(String input) {
        if (input == null || input.length() > MAX_LINE) return null;
        // BEL at the end is notification framing, not part of the spot payload.
        String line = input.replaceFirst("\\u0007+$", "");
        if (line.chars().anyMatch(c -> c < 32 || (c >= 127 && c < 160))) return null;
        Matcher m = SPOT.matcher(line);
        if (!m.matches() || !isCallsign(m.group(3))) return null;
        BigDecimal frequency = new BigDecimal(m.group(2));
        if (frequency.signum() <= 0) return null;
        return new DxClusterSpot(line, m.group(1), frequency, m.group(3));
    }
}
