package com.rusefi.ui.widgets.tune;

import javax.swing.JTextField;

/** [tag:setting_entry_accept] A setting field changes the tune only once its value is accepted. */
public final class SettingFieldInput {
    private SettingFieldInput() {
    }

    /** Types {@code text} into a setting's field and presses Enter. */
    public static void type(JTextField field, String text) {
        field.setText(text);
        field.postActionEvent();
    }
}
