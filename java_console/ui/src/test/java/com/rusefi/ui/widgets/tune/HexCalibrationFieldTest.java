package com.rusefi.ui.widgets.tune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ConfigurationImageTestHelper;
import com.opensr5.ini.DialogModel;
import com.opensr5.ini.IniFileMetaInfo;
import com.opensr5.ini.IniFileModel;
import com.opensr5.ini.field.IniField;
import com.opensr5.ini.field.ScalarIniField;
import com.rusefi.config.FieldType;
import com.rusefi.ini.reader.IniFileReaderUtil;
import com.rusefi.ini.reader.IniParsingException;
import com.rusefi.ui.RunOnEdtExtension;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.swing.*;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

@ExtendWith(RunOnEdtExtension.class)
class HexCalibrationFieldTest {
    private static final String INI = "[Constants]\npage = 1\n"
        + "purple8hpBaseAddress = scalar, U16, 0, \"\", 1, 0, 0, 20000, 0\n"
        + "[UserDefined]\ndialog = gateway, \"8HP Gateway\"\n"
        + "field = \"Gateway output base ID\", purple8hpBaseAddress, { purple8hpCanBus != 0 }, { 1 }, displayInHex\n"
        + "field = \"Decimal ID\", purple8hpBaseAddress\n";

    @Test
    void hexUsesTheStorageWidth() {
        DialogModel.Field field = new DialogModel.Field("id", "ID", null, null, true);
        ScalarIniField id = new ScalarIniField("id", 0, "", FieldType.INT, 1, "0", 0);
        ConfigurationImage image = ConfigurationImageTestHelper.newLittleEndian(4);
        JPanel row = CalibrationFieldFactory.createFieldRow(field, id, image, image);
        JTextField editor = CalibrationPanelWorkspaceTest.find(row, JTextField.class);
        SettingFieldInput.type(editor, "0Xffffffff");
        assertEquals(-1, image.getByteBuffer(0, 4).getInt());
        assertEquals("0xFFFFFFFF", editor.getText());
        SettingFieldInput.type(editor, "100000000");
        assertEquals("0xFFFFFFFF", editor.getText());

        ScalarIniField signed = new ScalarIniField("id", 0, "", FieldType.INT8, 1, "0", 0);
        assertEquals("0xFF", SettingValueFormat.forField(field, signed).display("-1"));
    }

    @Test
    void fractionalFieldsKeepTheirPrecision() {
        DialogModel.Field field = new DialogModel.Field("value", "Value", null, null, true);
        ScalarIniField scaled = new ScalarIniField("value", 0, "", FieldType.UINT16, 0.1, "1", 0);
        ScalarIniField floating = new ScalarIniField("value", 0, "", FieldType.FLOAT, 1, "1", 0);
        for (ScalarIniField scalar : new ScalarIniField[]{scaled, floating}) {
            SettingValueFormat format = SettingValueFormat.forField(field, scalar);
            assertEquals("12.5", format.display("12.5"));
            assertEquals("12.5", format.parse("12.5"));
        }
    }

    @Test
    void hexIsLocalToTheDialogField() throws IniParsingException {
        IniFileModel ini = IniFileReaderUtil.readIniFile(IniFileReaderUtil.read(
            new ByteArrayInputStream(INI.getBytes(StandardCharsets.US_ASCII))), "gateway.ini", mock(IniFileMetaInfo.class));
        List<DialogModel.Field> fields = ini.getDialogs().get("gateway").getFields();
        IniField id = ini.findIniField("purple8hpBaseAddress").get();
        ConfigurationImage image = ConfigurationImageTestHelper.newLittleEndian(new byte[]{0x20, 7});
        AtomicInteger edits = new AtomicInteger();
        JPanel row = CalibrationFieldFactory.createFieldRow(fields.get(0), id, image, image, edits::incrementAndGet);
        JTextField editor = CalibrationPanelWorkspaceTest.find(row, JTextField.class);
        assertEquals("{ purple8hpCanBus != 0 }", fields.get(0).getEnableExpression());
        assertEquals("{ 1 }", fields.get(0).getVisibleExpression());
        assertEquals("0x720", editor.getText());
        ConfigurationImage burned = image.clone();
        UnburnedRowMark mark = UnburnedRowMark.install(row, id, ini, SettingValueFormat.forField(fields.get(0), id),
            () -> image, () -> burned, edits::incrementAndGet);

        editor.setText("0x7af");
        assertNull(editor.getClientProperty("JComponent.outline"));
        assertEquals(0, edits.get());
        editor.postActionEvent();
        assertEquals("0x7AF", editor.getText());
        assertEquals(0x7af, image.getByteBuffer(0, 2).getShort());
        assertEquals(1, edits.get());

        SettingFieldInput.type(editor, "721");
        assertEquals("0x721", editor.getText());
        assertEquals(0x721, image.getByteBuffer(0, 2).getShort());
        for (String invalid : new String[]{"0x", "0xGG", "10000", "-1", "1.5"}) {
            editor.setText(invalid);
            assertEquals("error", editor.getClientProperty("JComponent.outline"));
            editor.postActionEvent();
            assertEquals("0x721", editor.getText());
        }
        assertEquals(2, edits.get());
        assertEquals(0x721, image.getByteBuffer(0, 2).getShort());

        mark.refresh(UnburnedChanges.of(image, burned), burned);
        JButton revert = CalibrationPanelWorkspaceTest.find(row, JButton.class);
        assertTrue(revert.getToolTipText().contains("0x720"));
        revert.doClick(0);
        assertEquals("0x720", editor.getText());
        assertArrayEquals(burned.getContent(), image.getContent());

        JPanel decimal = CalibrationFieldFactory.createFieldRow(fields.get(1), id, image, image);
        JTextField plain = CalibrationPanelWorkspaceTest.find(decimal, JTextField.class);
        assertEquals("1824", plain.getText());
        SettingFieldInput.type(plain, "721");
        assertEquals(721, image.getByteBuffer(0, 2).getShort());
    }
}
