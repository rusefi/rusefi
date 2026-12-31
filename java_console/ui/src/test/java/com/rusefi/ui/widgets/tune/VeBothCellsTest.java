package com.rusefi.ui.widgets.tune;

import com.rusefi.autotune.AutotuneSession;
import com.rusefi.ini.reader.IniParsingException;
import org.junit.jupiter.api.Test;

import static com.rusefi.autotune.AutotuneTestModel.*;
import static org.junit.jupiter.api.Assertions.*;

/** Checks that the shared target uses each bank's own position and avoids hold requests in guarded rows. */
class VeBothCellsTest {
    private VeTableView view(AutotuneSession.Table table, double rpm, double load) {
        VeTableView view = new VeTableView(table, () -> {});
        view.sample(1, rpm, load);
        view.update(table, true, 1);
        return view;
    }

    @Test
    void usesEachBanksOwnPointAndNeverAsksForAHoldInGuardedRows() throws IniParsingException {
        AutotuneSession session = new AutotuneSession(ini(), image(true));
        for (int i = 0; i < 250; i++) {
            session.add(i * .04, frame(true, 2000, 50, 1, 1), true);
        }
        AutotuneSession.Result snapshot = session.snapshot();
        VeTableView rear = view(snapshot.tables.get(0), 2000, 50);
        AutotuneSession.Table table = snapshot.tables.get(1);
        VeTableView front = view(table, 3000, 50);
        assertEquals("Hold for Front", VeBothCells.paired(rear, front, true).shortStatus);
        assertEquals("Front not done", VeBothCells.paired(rear, front, false).shortStatus);
        front.monitor = true;
        assertEquals("Move on", VeBothCells.paired(rear, front, true).shortStatus);
        assertEquals("Both done", VeBothCells.paired(rear, view(table, 2000, 50), true).shortStatus);
        assertEquals("Front not done", VeBothCells.paired(rear, view(table, 3000, 90), true).shortStatus);
    }
}
