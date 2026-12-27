package kst4contest.service.dxcluster;

import java.math.BigDecimal;

/** Validated realtime spot. Its original display line is not reconstructed. */
public final class DxClusterSpot {
    private final String line;
    private final String spotter;
    private final BigDecimal frequencyKhz;
    private final String dxCallsign;

    DxClusterSpot(String line, String spotter, BigDecimal frequencyKhz, String dxCallsign) {
        this.line = line;
        this.spotter = spotter;
        this.frequencyKhz = frequencyKhz;
        this.dxCallsign = dxCallsign;
    }

    public String getLine() { return line; }
    public String getSpotter() { return spotter; }
    public BigDecimal getFrequencyKhz() { return frequencyKhz; }
    public String getDxCallsign() { return dxCallsign; }
}
