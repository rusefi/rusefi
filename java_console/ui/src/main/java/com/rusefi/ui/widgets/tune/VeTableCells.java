package com.rusefi.ui.widgets.tune;

/** Display options and symbols for the VE table. */
final class VeTableCells {
    /** What the cells show; one unit per view. */
    enum View {
        VE("ve", "VE"),
        CHANGE("change", "Change %"),
        /** How far the cell still reads from its target, signed: + lean. */
        ERROR("error", "AFR error"),
        DATA("data", "Data"),
        /** [tag:ve_cell_need] What each cell still needs ({@link VeCellNeed}); a number only where it is still off. */
        TODO("todo", "To do");

        /** How the choice is saved. */
        final String key;
        final String label;

        View(String key, String label) {
            this.key = key;
            this.label = label;
        }
    }

    /** What a cell's status means for the operator; each has its own shape in the table. */
    enum Mark {
        DONE("Done"),
        /**
         * [tag:ve_cell_marks] VE Autotune wrote the cell, live or by Apply, and it still holds that value: a hollow
         * badge in the done badge's corner, which a done cell's badge covers.
         */
        TOUCHED("Touched"),
        LIMITED("Limited"),
        SESSION_LIMIT("Session limit"),
        HELD("Held"),
        LOCKED("Locked"),
        WRITTEN("Just written");

        final String label;

        Mark(String label) {
            this.label = label;
        }
    }
    static final String BEFORE_EDIT = "measured before the edit";
    static final String READS = "Reads ";
    static final String WITHOUT_LOOP = " without closed loop";
    static final String ECU_TRIM = "ECU trim ";

    static String capital(String text) {
        return text.isEmpty() ? text : Character.toUpperCase(text.charAt(0)) + text.substring(1);
    }

    private VeTableCells() {
    }
}
