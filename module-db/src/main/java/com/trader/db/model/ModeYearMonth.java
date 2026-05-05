package com.trader.db.model;

import java.util.Objects;

/** Simple value type grouping mode + year + month for report grouping. */
public class ModeYearMonth {

    private final String mode;
    private final int    yr;
    private final int    mo;

    public ModeYearMonth(String mode, int yr, int mo) {
        this.mode = mode;
        this.yr   = yr;
        this.mo   = mo;
    }

    public String getMode() { return mode; }
    public int    getYr()   { return yr;   }
    public int    getMo()   { return mo;   }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof ModeYearMonth m)) return false;
        return yr == m.yr && mo == m.mo && mode.equals(m.mode);
    }

    @Override
    public int hashCode() {
        return Objects.hash(mode, yr, mo);
    }
}
