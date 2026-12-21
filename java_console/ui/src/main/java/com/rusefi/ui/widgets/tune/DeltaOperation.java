package com.rusefi.ui.widgets.tune;

/** What a Δ button or key does to each selected value, in tables and curves ({@link DeltaControls}). */
enum DeltaOperation {
    ADD("+", '+', "Add Δ to the selected cells - Key: +"),
    SUBTRACT("−", '-', "Subtract Δ from the selected cells - Key: -"),
    MULTIPLY("×", '*', "Multiply the selected cells by Δ; zeros stay 0 - Key: *"),
    DIVIDE("÷", '/', "Divide the selected cells by Δ - Key: /"),
    SET("=", '=', "Set the selected cells to Δ - Key: =");

    final String label;
    final char key;
    final String tooltip;

    DeltaOperation(String label, char key, String tooltip) {
        this.label = label;
        this.key = key;
        this.tooltip = tooltip;
    }

    /** The new value, or NaN when the operation cannot apply (division by 0). */
    double apply(double value, double delta) {
        switch (this) {
            case ADD:
                return value + delta;
            case SUBTRACT:
                return value - delta;
            case MULTIPLY:
                return value * delta;
            case DIVIDE:
                return delta == 0 ? Double.NaN : value / delta;
            default:
                return delta;
        }
    }

    /** Within a number being typed, + and - are its sign; the other operators mean nothing there. */
    boolean isSign() {
        return this == ADD || this == SUBTRACT;
    }
}
