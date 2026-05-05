package com.trader.strategy.filter;

/**
 * Previous Day High / Low analysis result.
 */
public class PdhlResult {

    private final double  pdh;
    private final double  pdl;
    private final boolean nearPdh;
    private final boolean nearPdl;
    private final String  note;

    public PdhlResult(double pdh, double pdl, boolean nearPdh, boolean nearPdl, String note) {
        this.pdh     = pdh;
        this.pdl     = pdl;
        this.nearPdh = nearPdh;
        this.nearPdl = nearPdl;
        this.note    = note;
    }

    public double  getPdh()     { return pdh; }
    public double  getPdl()     { return pdl; }
    public boolean isNearPdh()  { return nearPdh; }
    public boolean isNearPdl()  { return nearPdl; }
    public boolean isNearLevel(){ return nearPdh || nearPdl; }
    public String  getNote()    { return note; }

    /** Returns a UNKNOWN result when not enough data exists to compute PDH/PDL */
    public static PdhlResult unknown() {
        return new PdhlResult(0, 0, false, false, "PDH/PDL unavailable (not enough history)");
    }
}
