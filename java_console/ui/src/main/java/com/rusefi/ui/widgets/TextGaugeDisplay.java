package com.rusefi.ui.widgets;

/**
 * What a Tuning strip card ({@link TextGauge}) draws: the number, the fill bar, the recent-history curve, or
 * all three. {@link #getKey()} is the form kept in the card's slot preferences.
 */
public enum TextGaugeDisplay {
    COMBINED("combined", "Combined", true, true, true),
    TEXT("text", "Text", true, false, false),
    BAR("bar", "Bar", true, true, false),
    /** The curve fills the card; the number moves to the title row so the line has room. */
    CURVE("curve", "Curve", false, false, true);

    private final String key;
    private final String label;
    private final boolean bigValue;
    private final boolean fill;
    private final boolean curve;

    TextGaugeDisplay(String key, String label, boolean bigValue, boolean fill, boolean curve) {
        this.key = key;
        this.label = label;
        this.bigValue = bigValue;
        this.fill = fill;
        this.curve = curve;
    }

    public String getKey() {
        return key;
    }

    public String getLabel() {
        return label;
    }

    /** The number is shown large in the card's body; otherwise it sits in the title row before the units. */
    public boolean showsBigValue() {
        return bigValue;
    }

    public boolean showsFill() {
        return fill;
    }

    public boolean showsCurve() {
        return curve;
    }

    /** @return the display stored as {@code key}; {@link #COMBINED}, today's look, for an unknown or missing key */
    public static TextGaugeDisplay lookup(String key) {
        for (TextGaugeDisplay display : values()) {
            if (display.key.equals(key)) {
                return display;
            }
        }
        return COMBINED;
    }
}
