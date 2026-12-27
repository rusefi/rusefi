# Console (Java/Swing) Notes

Swing invariants, headless tests, keyboard shortcuts, themes and Java version constants.

### Console Swing invariant: one glass pane per frame

A `JFrame` has exactly one glass pane (`JFrame.setGlassPane` delegates to `getRootPane().setGlassPane`). In the console TWO subsystems both grab the main frame's glass pane: `MainFrame`'s `FrameOverlay`s (config error, unsaved-tune, firmware-update prompts) and `TabbedPanel.installGlassPane()` (the loading/updating/critical-error `statusGlassPane`). They only coexist because `installGlassPane` runs once early (on the tabbedPane's `SHOWING_CHANGED` `invokeLater`) and `showOverlay` save/restores `previousGlassPane`. Any `FrameOverlay` shown *during* start-up races that install and gets silently replaced by the invisible status pane while `activeOverlay` still points at the orphan - the overlay is logically "up" but never on screen (issue #10219, config-error overlay shown at connect time). If you add or move a start-up overlay, make it displacement-aware: re-assert when `frame.getGlassPane() != yourOverlay` (see `ConfigErrorOverlayController`'s `displaced` predicate). A single glass-pane arbiter would remove the whole class of bug.

### JLayer glass panes start hidden

A `JLayer`'s own glass pane (unrelated to the frame's) is not visible until `setVisible(true)`, so
anything added to it is never painted even when the child itself is visible. Once visible, the
default empty glass pane still lets mouse events through except over its visible children.

### Dockable strips (indicators, Tuning gauges, settings menu)

`ViewSettings` holds each strip's position (`Edge`: top, bottom, left, right, or `FLOATING` for its own
window), side widths, the last docked edge, the window's bounds and each settings menu's side (`ViewSettings.Menu`: the Tuning tab's and the Gauges tab's copy, each
left or right on its own; `SideMenuSplit` keeps the menu's width when it changes sides [tag:menu_side_width]).
They are console preferences, not part of `.gauges` layout files; View > Reset layout clears them.
The indicator strip has one position for both tabs, although each tab owns its own `IndicatorStrip`.

- `StripDock.componentsAt` orders strips sharing an edge by `ViewSettings.getStripOrder()`, one
  outside-in order for every edge (indicators outside by default; the right-click "Swap places with"
  item, offered only while `StripDock.neighbour` finds a shown strip at the same docked edge, changes it)
  [tag:strip_edge_order]. With `ViewSettings.isStacked(side)` ("Stack with" in the right-click menu) the
  strips at a side share one `SideStripHolder`, outermost on top, in a vertical `JSplitPane`; the divider
  is kept as a share of the height (`getStackSplit`, reapplied in the split's `doLayout`), and a hidden
  strip's scroll pane hides with it so the other strip takes the column. The drag layer treats each
  stacked strip's scroll pane as its box. Otherwise, at a side each strip sits in a `SideStripHolder` whose `JScrollPane` is not
  a validate root, so a strip hiding itself still shrinks its column.
- `StripBar` takes no room and paints nothing while none of its strips is shown.
- `StripDragLayer` wraps each tab [tag:strip_drag]: `GaugesPanel.getContent()` returns the `JLayer`,
  not the `BorderLayout` panel (tests use `getDockAreaForTests()`). The grip is a button on the
  layer's glass pane, so a press on it goes to the grip and never starts a chip drag underneath.
  The Tuning settings menu uses the same grip (`setMenu`), shown in a slot reserved at the end of
  the menu header so it never covers the search field or the expand/collapse buttons; its drag
  offers only the left and right zones (`sideAt`) and a drop elsewhere changes nothing.
- A strip dropped onto another docked strip goes beside it (`StripDragLayer.Spot`), and this wins over
  the edge zones, which a side column mostly covers. At a side the box edge nearest the pointer, in
  shares of the box, chooses stack above/below or side by side left/right; a top or bottom row offers
  only above/below. `Placement.isOutside` maps the screen side to `getStripOrder()` (rows and columns
  reverse at the bottom and right; a stack has the outermost on top), and `ViewSettings.placeBeside`
  applies edge, order and stacking as one change, so the tab rebuilds once. A floating window's title
  bar dragged over the tab still offers only the edges.
- `[tag:gauges_window]` The Gauges tab's gauges can pop out into `GaugesWindow`, an ordinary FlatLaf-
  decorated `JFrame` (taskbar entry, native snapping, double-click maximizes), not an undecorated strip
  window: the native caption handles double-click itself, so docking back is a title-bar button
  (a `FlatTitlePane` subclass, as `DetachedPanelTitleBar` does for settings panels) plus the window's
  close, the tab's placeholder and View > Gauges in own window (`ViewSettings.isGaugesInWindow`). The
  grid or free layout lives in `GaugesPanel.gaugeArea`, which moves with the toolbar's layout controls;
  the gauges poll while popped out whatever tab is open. A window asked for at start-up waits for the
  console window (`dragLayer` hierarchy listener, then `windowOpened`). `destroy()` closes it but keeps
  the setting so it reopens next time; Reset layout brings the gauges back.
  Shrink (free layout only) first trims each round gauge's rectangle to its dial
  (`FreeGaugeArea.trimToDials`; `CircularGauge` paints a centred square of the shorter side, so a
  rectangle seeded from a grid cell is mostly empty), then resizes the window to `usedBounds()` in pixels, shifted so the
  gauges keep their screen place, then rescales every fraction by old/new inner size
  (`moveAndScale`); free fractions are relative to the whole area, so the rescaled layout also fills
  the tab once docked.
- `[tag:gauges_full_screen]` Full screen (toolbar button, F11) moves `gaugeArea` alone, from the tab or
  the gauges' window, into `GaugesFullScreen`: an undecorated `JFrame` sized to its monitor's
  `GraphicsConfiguration.getBounds()` (taskbar covered), not `GraphicsDevice.setFullScreenWindow`,
  which breaks dialogs, Alt+Tab and the touch keyboard on Windows. `UiHelper` turns on
  `JFrame.setDefaultLookAndFeelDecorated`, so the frame also needs `JRootPane.NONE` or FlatLaf draws
  its title bar. A notice stands where the gauges were; leaving puts them back there, then re-applies
  the window setting (ignored while full screen). The F11 binding is on `gaugeArea` itself
  (`WHEN_IN_FOCUSED_WINDOW`) and toggles, so it works on the tab, in the window and in full screen.
  Tablets may lack a keyboard: a 56 px Exit button floats top right, shown on entry and on any mouse
  move or press in the frame (toolkit `AWTEventListener`, removed on close) and hidden after 3 s.
  Arranging ends on entry. Not saved: the console always starts with the gauges on the tab or in their window.
- The Gauges tab's copy of the settings menu is an `AutoHideMenu` [tag:auto_hide_menu]: unpinned (the
  default) it moves out of its `SideMenuSplit` into a slide-out panel on a `JLayeredPane` above the gauges,
  beside a thin rail; pinned it goes back into the split. Whether the pointer has left is polled with
  `MouseInfo` while the menu is out, since the menu's children take the mouse events; the poll never
  starts headless, so tests drive `pointerAt` directly. A click outside it is seen through a
  `Toolkit` `AWTEventListener` added only while it is out. Its Esc binding and the drag layer's are both
  `WHEN_IN_FOCUSED_WINDOW`; each action is enabled only in its own state, so one Esc does one thing.
- `StripWindows` (one per `UIContext`) [tag:strip_window] moves one registered tab copy into a
  `FloatingStripWindow`, an undecorated non-focusable `JDialog` owned by the console frame, and tells
  that tab to keep polling while it is hidden. It waits for the owner frame to show, so a strip left
  detached does not open an ownerless window during start-up. A tab must unregister in `destroy()`;
  a rebuilt tab then takes over the window. Window tests need a display and skip on headless CI.
  Being non-focusable, it never receives keys: Ctrl+Z / Ctrl+Y while using a detached strip reach the
  main window's undo bindings, which is why the strip needs no key bindings of its own.
- Painting a window into a `BufferedImage` can measure small text wider than the screen does, so a
  label may look clipped in such a capture while it fits on screen; check with a `Robot` capture.
- A panel painted into a `BufferedImage` without ever being shown has no `JTable` header row: `JTable`
  puts its header into the enclosing `JScrollPane` only in `addNotify`. For such a capture, call
  `scrollPane.setColumnHeaderView(table.getTableHeader())` first.

### Tuning gauge strip card display

Each `TextGauge` card in the Tuning strip shows one `TextGaugeDisplay`: Combined (number, fill
bar and faint history line), Text, Bar, or Curve. Users pick it from the card's right-click menu,
and it is saved as the `display` property of the card's slot node. A missing or unknown key reads
as Combined. `LiveValueTrace.paint` takes a switch for each layer. A Curve card draws the history
line bold in its zone colour and moves the number into the title row. Its body keeps a blank line
the height of the large number, and the title-row number uses the units label's font size. Both
keep every card the same height: in a row, the tallest card's preferred height sets the strip's
height, so one card switched to Curve must not change it.

The strip holds 1 to 16 cards, added from the faint "+" tile at its end or with a card's "Add gauge
after…" and taken out with "Remove gauge". `TextGaugeStrip` keeps each card's settings in its slot
node, `gauge_<id>`, and lists the ids in strip order in the strip node's `slots` property. Without
that property the strip has slots 0 to 7, the fixed eight from before. Removing a card clears its
slot node, and an added card takes the lowest free id, so it never inherits a removed card's scale
or display. Because the list keeps the order, reordering changes only `slots`. A detached strip's
window calls `fitWidth`, which remembers the width so adding or removing a card refits the grid.

A card moves by a left-button drag on it. It lifts only after `DRAG_THRESHOLD` px, so a click or
the right-click menu never moves it. The strip panel's `paintChildren` fades the lifted card and
draws the drop line. `dropIndexAt` goes by height alone in a column, and in reading order in a row
or grid. Releasing off the strip cancels. The strip's own move grip is a separate glass-pane
button in `StripDragLayer`, so the two drags do not compete.

In a row (top or bottom edge) the strip uses its own `RowLayout`. The dividers between cards
(`GAP` px wide), the gap before the "+" and the "+" keep their widths, and the cards share the rest
by each slot's `weight` (default 1), so the row always fills the strip. Dragging a divider moves
weight between its two cards only, and neither card gets narrower than `MIN_CARD_WIDTH`. The
`HeightGrip` runs along the edge facing the work area: the bottom for a top strip, the top for a
bottom strip (`setGripOnTop`, set by `TuningPane.placeStrips`). It sets the strip node's `height`,
which is never below the cards' usual height and is dropped when it returns to it.
`TextGauge.fitHeight` grows only the large number, up to `MAX_VALUE_SCALE`. Its
`getNaturalHeight` measures the card with the number at its usual font, so a grown number never
raises the floor.

In a column (a side edge, or a detached window too narrow for two columns) `ColumnLayout` stacks
the cards at full width. A divider under each card, the last one included, sets that card's own
height (`columnHeight` on its slot). The side strip scrolls, so the cards do not share a fixed
total. A column has no `HeightGrip`, and the row's `height` and a card's `columnHeight` are kept
apart. In a detached grid (`GridCardsLayout`) the window size sets the row height: the rows share
it equally, and each card refits its number when its own cell changes size. Cards built anew
(undo, add) get their cell only after the window's last resize, so a strip-level resize listener
alone leaves their numbers at the smallest size. The grid's preferred height uses each card's
`getNaturalHeight()`, never its current preferred height: the window lays the strip out at its
preferred height once that reaches the viewport, so a grown number would raise the cells and grow
again until the number's size cap. Within a row the cards share the
width by the same `weight` as a docked row, with a divider between neighbours on that row. The
divider after a row's last card is hidden, because the next card starts the next row.

The detached grid's lines are the user's. Dragging a card onto a line puts it there. The bottom
band of a line, a fifth of its height and at most 24 px, starts a new line below it and shows a
horizontal drop line. An emptied line disappears. The lines are saved as card counts in strip
order in the strip node's `windowLines` (for example `7,1`); `add` and `remove` adjust the count of
the affected line. Without saved lines, or when a saved line no longer fits the window at
`MIN_CARD_WIDTH`, the lines follow the width, but the saved lines are kept for a wider window. The
right-click item "Automatic lines" forgets them. Docked rows and columns ignore `windowLines`.

The large number fits the card's width as well as its height: `TextGauge.fitValueFont` sizes it
for the widest of the shown value and the scale's ends, down to `MIN_VALUE_SCALE`. A tall, narrow
card therefore shrinks the number rather than cutting it to "1…". The "+" is never a grid cell: it runs the full
height in a slim column at the right. As a ninth cell it would wrap into a row of its own, which
the cards would then share the window's height with. For that, the gauge host's
`StripWindows.Host.fillsWindowHeight` puts the strip in the window's centre, and
`FloatingStripWindow`'s scrollable area tracks the viewport height while the strip fits. Otherwise
the strip would sit at its preferred height at the top and a taller window would not reach the
cards. The indicator strip keeps the default: its own height, scrolling when longer. Window tests
must resize in one EDT task and measure in a later one, because the window's resize event, which
refits the layout, is delivered in between.

The drop line, dividers, height grip and the hovered "+" use the `Console.Gauge.strip.handle`
theme colour, not `progressStrong`. The light theme's gold is too faint on a white card for a 2 to
3 px line, so the light value is a deeper `#b07800`, about 3.6:1 on white. A Curve card's bold
line uses the live graph's `graph.line` and `graph.warningLine` colours for the same reason.

### Indicator strip filter ("Only active & recent changes")

- "Active" is the INI expression being true (`IndicatorPanel.isChipOn`), never the chip colour:
  "Fan on" is active although it is grey.
- `IndicatorPanel` reports changes only after a baseline: the first live output channels
  (`onLiveData`), so chips already on when the ECU connects are not changes. `IndicatorStrip`
  re-baselines on every connection status change (`resetBaseline`, `ChipActivityTracker.forget`).
  Every settings change rebuilds the strip with a new panel; a rebuild calls `takeBaselineNow`,
  otherwise the first change after ticking the filter would be lost as a baseline.
- `ChipActivityTracker` is keyed by strip key, not chip index, so a recent change survives the
  rebuild that hiding, moving or adding a chip causes. Its clock is `System.nanoTime`.
- The visibility pass runs after the change listener, so a chip that just turned off is already
  recent when the filter decides.
- Docked at the top or bottom (`setOneRowWhenFiltered`, from `StripDock.isRowEdge`), a filtered strip
  keeps one row: `fitOneRow` counts `ChipGridLayout` whole cells with its `columns`/`span`, seats
  active chips first and folds the rest into "+N more" (`BorderLayout.EAST`); the quiet chip moves to
  `WEST`. It refits when the strip's width changes.
- The filter is stored in `IndicatorStripSettings` (`filter`, absent for All) and travels with
  `.gauges` files; unknown values load as All.

### Swing startup readiness in tests

An enabled control can be a transient state between startup operations. In
`LLMTab`, opening a saved account enables controls before an `invokeLater`
starts model loading and disables them again. Separate EDT calls to observe
enabled and `doClick()` can therefore lose the click. The cancellation test
hit this in CI check 113887619777; wait for the fake transport's initial model
request plus enabled controls before clicking. That report was attached to
the Windows check suite, but its failing XML and logs came from the Linux
console workflow (run 37950058647); inspect the producing workflow rather
than inferring the host from the report association.

### Swing tests that touch components run on the EDT

A test that drives components from the JUnit thread races the EDT even when
nothing is displayed. Resizing a component posts a component event, and the
listeners handling it run on the EDT concurrently with the test; a
`JScrollPane` syncing its scroll bar with the viewport can then write a stale
view position back over the one the test (or the code under test) just set.
The symptom is a rare assertion failure that is off by a whole row or scroll
step.

Annotate such a test class with `@ExtendWith(RunOnEdtExtension.class)`
(`java_console/ui/src/test/java/com/rusefi/ui/RunOnEdtExtension.java`), which
runs every test method on the EDT. Tests in such a class must not call
`invokeAndWait` or wait on a latch that the EDT releases.

### Java tests run headless on CI

The console workflow's `./gradlew test` step runs on Ubuntu without
`xvfb-run`, so Java reports `GraphicsEnvironment.isHeadless()`; a Windows
desktop run is not headless. Drag and drop setup differs: headless Swing
installs no `DropTarget` (`getDropTarget()` returns null after
`setTransferHandler`), and `JList.setDragEnabled(true)` throws
`HeadlessException`. A synthetic mouse press on a `JTree` throws too: its
look and feel reads the toolkit's menu shortcut key, so send test clicks to a
plain component when only the press itself matters. Guard such calls, and
reproduce CI locally with `JAVA_TOOL_OPTIONS=-Djava.awt.headless=true ./gradlew :ui:test`.
`Component.dispatchEvent` does not deliver key or mouse events to a component that is not
displayed (key events are retargeted to the absent focus owner), so a test can silently exercise
nothing. Invoke the component's own listeners or bound actions directly (see
`SettingsSearchPopupTest.theTabBarBoxOpensTheSearchWithWhatWasTyped`).

### Tests that install a look and feel restore it

All `:ui:test` classes run one after another in a single JVM, in Gradle's class-scan order, not in
alphabetical order, so a run of a few classes (`--tests`) can see a different predecessor than the
whole module. A test that installs the console theme (`UiHelper.configureLaf`) or any other look and
feel puts back, in a `finally` on the EDT, `UiHelper.unregisterThemeForUnitTest()`, the previous
`UIManager.getLookAndFeel()` and both `JFrame`/`JDialog.setDefaultLookAndFeelDecorated` flags
(see `VeCellGridLookTest.withTheme`). A leaked FlatLaf changes the font (Segoe UI instead of
Dialog) and so every measured pixel size of the tests after it. A test whose result depends on the
font installs the theme it checks instead of using whatever is current.

### Native Robot tests on a desktop

Tests that drive real windows with `java.awt.Robot` only run on a non-headless desktop and are
flaky unless they handle two things. `Robot` returns, even with `setAutoWaitForIdle(true)`,
before the OS has delivered the native mouse event to Java, so check the result on the EDT
repeatedly until it holds rather than once. Windows may also open the test window behind the
IDE, where the robot's mouse lands on the IDE instead; keep the test window always on top for
the test. `CalibrationPanelWorkspaceTest` has `bringToFront` and `awaitOnEdt` for both.

Gradle can report a native test as passed without running it again after a source change;
pass `--rerun` when comparing a test with and without a fix.

### Text fields inside popup menus

A `JPopupMenu` that does not fit inside its window gets a heavyweight window of its own, and
Swing makes that window focusable whenever the popup holds a component that is not a menu
element (a search panel, a style picker). On Windows, clicking a text field in such a window
moves Java's focus there, but the native key events never reach Java, so typing does nothing.
Small popups that fit inside the frame are lightweight and work, which hides the problem on
large windows. `GaugeMenuSearch` keeps its field non-focusable, makes the popup's own window
non-focusable while showing, and forwards keys from the invoker window with a
`KeyEventDispatcher`. Because that dispatcher consumes the keys, a test dispatcher that watches
for native key delivery must be registered before the popup opens
(`GaugeMenuSearchWindowTest`).

### Option-pane dialogs keep their first size

`JOptionPane.showConfirmDialog` sizes its dialog once and does not grow it. If the content's
preferred size then increases (a row shown, a taller preview), `GridBagLayout` is short of space and
drops every row to its minimum size: a `JScrollPane` collapses to about one row. Keep such content's
preferred size constant while it is edited: give scroll panes a minimum equal to their preferred
size, reserve fixed-size slots for changing content, and switch alternatives with `CardLayout`
rather than `setVisible` (see `CustomIndicatorDialog`, `contentKeepsItsSizeWhileEditing`).

### Tuning pages fill the window

`[tag:page_fills_window]` A Tuning page that holds a table or curve is laid out at least as tall
as its window, and only the tables and curves take the extra height; settings keep their natural
height. `FillHeight` marks each table and curve and every container above it that passes height
on (a `FillHeight.Column`, the middle of a `BorderLayout`, a horizontal `BoxLayout`). A row of
panels side by side (`WrapLayout`) or the top or bottom of a border layout breaks the chain, and a
page without a complete chain stays at its content height. A stretched table must still report
its natural row height as its preferred size (`TuningTableView.getPreferredScrollableViewportSize`):
otherwise a page that grew with the window keeps that height when the window shrinks.

`[tag:panel_dividers]` On such a page `FillHeight.installDividers` adds a `PanelDivider` between
panels side by side (an `xAxis` dialog, or the west/centre/east panels of a `border` dialog,
which become one `FillHeight.Row`) and between two tables or curves stacked next to each other in
a column. None goes between settings and a table above or below them: settings keep their height,
so there is nothing to trade. A dragged divider stores a weight on tables and curves (their share
of the room) and a pixel size on settings panels. A divider beside a panel hidden by its setting
takes no room.

`[tag:panel_sizes]` `PanelSizes` keeps each page's sizes in the `table_orientation` settings under
`panel_sizes/<page id>`, with a signature of the page's rows and columns of panels (`R:fg`: a row of
a fixed-size panel and a growing one). A page whose shape no longer matches, such as after an INI
update, opens at natural sizes; a page back at its natural sizes keeps nothing. "Reset layout" in a
divider's right-click menu resets the whole page; a double-click resets that divider's row or
column.

`[tag:panel_maximize]` `PanelMaximizer` lets a table or curve with a divider beside it take the
whole page: hovering it shows a button in its top-right corner (moved left when it would cover the
page's detach corner). Maximizing hides the panel's visible siblings at every level up to the page
content, except header rows marked `PanelMaximizer.KEEP` ("About this page"); restoring (the
button again, or Esc) shows exactly those again and re-applies the settings' show/hide expressions.
The button lives on the `DialogViewport` at index 0, so the card is `getPanelFrame()`, not
`getComponent(0)`. The hover uses a toolkit mouse listener registered only while the page is
displayable. Esc is bound only while a panel is maximized, so it still cancels a cell edit
otherwise. Opening another page forgets the maximized state; it is not saved.

`[tag:panel_move]` `PanelMover` lets the user rearrange the page's outermost divider group (the
shallowest container holding a `PanelDivider`); panels nested deeper move with their block.
`PanelArrangement` holds the arrangement as a normalized tree of rows and columns whose leaves are
the blocks' INI order. The grip left of the maximize button starts a drag: the middle of another
panel swaps the two, its sides split it, and a band along the group's edge docks the panel along
the whole edge, turning a remaining row or column of the same direction. A drop that changes
nothing shows no area. Moving rebuilds the group with new `FillHeight.Row`/`Column` containers
and dividers (`FillHeight.addDividers`), clears dragged sizes and saves `panel_layout/<page id>`:
the tree plus an identity of the panels (grows or not, and the name); a page whose panels changed
opens as the INI lays it out. The saved arrangement is applied before `PanelSizes.restore`, because
size signatures depend on it. "Reset layout" (divider or grip menu) also resets the arrangement.

`[tag:panel_gap]` Panels keep `PanelGap.SIZE` (12 px) between their outlines. `spacePanels` puts
a `PanelGap` between all panels of an `xAxis` dialog and between consecutive panel blocks
(client property `rusefi.panelBlock`: titled panels, tables, curves, a west/east row) in a
column; setting rows get none. A vertical gap subtracts the `GradientTitleBorder.VERTICAL_MARGIN`
a titled neighbour keeps itself. A gap beside a hidden panel takes no room. `PanelDivider` extends
`PanelGap` and is as thick: `installDividers` turns a gap between two growers into a divider and
drops the gaps of a row it converts, so code that walks a group's panels must skip `PanelGap`,
not only `PanelDivider`. The west/east row uses `WrapLayout.gapsBetweenOnly()`, which lays out
itself: FlowLayout keeps a gap around the rows and wraps a row that fits only without them. Border
dialogs use `ConstrainedBorderLayout(SIZE, SIZE / 2)`. Command buttons one under the other are
`COMMAND_GAP` apart, and plain text rows right after a button are muted as its notes; plain text
rows are transparent.

`[tag:panel_header]` Every titled panel, and every table or curve on a dialog page, is a card with one
header line (`prepareTitledCard`): `GradientTitleBorder.setTitleLine(header)` makes the border keep
only its outline margin above the content and centre the painted title on the header row. Its
right end holds INI link lines as labels ("Fuel guide ↗"), "About this section", then the
`PanelMaximizer.ActionsCell` (client property `PanelMaximizer.ACTIONS` on the card). Once the page is
laid out, `PanelMaximizer.setPanels` puts the grip (movable panels) and maximize button (tables and
curves that can take the page) into those cells: always shown, muted until hovered. The page's
detach button is an ordinary button at the right end of the page's own header line, after "About
this page" (`[tag:page_detach_button]`); a page without that link gets a header line for the
button alone, hidden while the page cannot be detached. The header line is kept when a panel is
maximized, so no panel button can end up under the detach button. The page line's right end is
indented by a card's `GradientTitleBorder.PADDING` plus `PanelMaximizer.ActionsCell.GAP`, so its
buttons end on the same vertical line as the right-hand panel's buttons below
(`[tag:header_buttons_column]`). In the main Tuning view the
same line names the page on the left (`[tag:page_title_bar]`, `CalibrationDialogWidget.PAGE_TITLE`):
`CalibrationPanelWorkspace.panelTitle`, the dialog's title or else its menu entry's label, as
used for detached window titles. Detached windows leave it out, since their title bar names the
page; a standalone table or curve page hides its own title then. Tables and curves hide their own title (toolbar label, chart
heading) in a card; standalone table and curve pages keep it. The card's content is
`CalibrationDialogWidget.panelBody(card)`, not the card itself: code that looks for a panel's
layout, east panel or first row must go through it. `TriggerImageHelper.addTriggerPanelExtras` gets
the panel's name explicitly because the body has none.

`[tag:trigger_wheel_panel]` A trigger sub-panel (Primary Trigger, Cam Inputs) in a column layout
shows its wheel on top of its own settings, inside the same panel (`TRIGGER_WHEEL`, a fixed
`WHEEL_HEIGHT`; cam wheels side by side). The page keeps one panel per INI panel, the settings
keep their full width, and the trigger panels grow so they share the window width with a divider
between them and can be moved. A trigger dialog shown as the page itself, or a panel whose body is
not a column, keeps the older preview strip on its right.

`[tag:row_short_of_room]` When a `FillHeight.Row` without dragged weights is narrower than its
panels want, tables, curves and growing settings panels first give up width down to their minimum,
then the fixed settings panels down to theirs (their rows squeeze, then wrap), each in proportion
to what it can spare. Still short, every panel narrows further in proportion to its width, so none
is pushed past the right edge. Pages never scroll sideways: a table card's minimum comes from its
toolbar and is often wider than its share of a laptop window.

`[tag:setting_row_squeeze]` `SettingRowLayout` keeps a setting row on one line while its drop-down
editor can give up to `SQUEEZE_SHARE` of its preferred width, and only then wraps the editor under
the label. Without it, a pin row (drop-down plus Pinout button) in a column narrowed by a trigger
picture wraps while its neighbours stay inline, and the editors no longer line up. Text fields
are never squeezed. Once wrapped, a drop-down still narrows on its second line so a Pinout
button after it keeps its whole width. Callout rows ('!' and '#' INI lines) use `CalibrationFieldFactory.ROW_INDENT`
on both sides, so the box starts where setting names start, with `CALLOUT_GAP` between callouts.

`[tag:unburned_revert_slot]` Every editable setting row ends in a fixed-width slot
(`UnburnedRowMark.createSlot`) that is always present; an edit changed since the last burn only
shows the ↺ revert icon inside it. The burned (or loaded) value is in the icon's tooltip and
accessible description, not in visible text, so editing never changes a row's width or makes it
wrap. Detect a marked row with `UnburnedRowMark.isMarked(row)`, not with the slot's visibility.

### Button labels must never end in "..."

A button laid out at exactly its preferred width can still paint a shortened label such as
"Open Quick Ass..." on a scaled Windows display (125 %, 150 %, ...). Swing measures the text
without the display scale but paints it in device pixels, where it can come out a few pixels wider.
A layout that sizes buttons to their preferred width with nothing to spare (`FlowLayout`, a
right-aligned row) sizes such buttons with `FullTextWidth.preferredWidth`, as
`ConnectionHelpSection.ToolRowLayout` does. `FullTextWidthTest` checks labels at display scales
from 1 to 2.5.

### Swing clicks on drag-enabled components

AWT sends no `MOUSE_CLICKED` once the pointer moved between press and
release, and `DragSource.getDragThreshold()` can be as small as 2 px
(measured on a Windows desktop), so on a drag-enabled `JList` a slightly
moving click starts drag and drop and never reaches the component as a
click. Act on release within a few pixels of the press, and treat a drag
dropped back on its origin row as a click (see `LogViewerPanel.rowMouse`
and `dropOnList`).

### Hover effects on containers

Swing sends `mouseEntered` only to the component the pointer lands on. A quick
move skips a container's thin margin and lands straight on a child, so a
container that listens for its own enter / exit events misses the hover, and
nested containers end up lit inconsistently. Work hover out from where each
mouse event puts the pointer instead: one toolkit-wide `AWTEventListener`,
`SwingUtilities.getDeepestComponentAt` from the top of the source's hierarchy,
then walk up to the innermost container that wants the effect (see
`GradientTitleBorder.groupUnderPointer`). Toolkit listeners also see events
sent with `Component.dispatchEvent` in headless tests.

### Native Swing screenshots under WSLg

Xvfb without a window manager verifies shaped-window input but cannot reveal
compositor decorations. Under WSLg, Java Robot screen capture may return black
even while the windows are visible on Windows; capture the Windows desktop to
inspect those artifacts. Use the console's FlatLaf theme as well as the default
theme when testing detached windows.

### .msq values are rounded to the setting's digits

`Msq.valueOf` writes each scalar and table cell with `StringFormatter.niceToString`
at the INI `digits`, so a tune saved as `.msq` and read back is not byte-identical
to the ECU image (689.4757 becomes 689.48). Byte comparisons between an `.msq` and
a live image report such values as changed. Restore points compare and restore
only values that differ as shown (`RestorePointDiff.asShown`,
`[tag:restore_point_rounding]`).

For fields with dynamic units, TunerStudio saves the displayed number and a
resolved unit label; the Console saves the base-scaled number and the literal
INI units expression. When opening or migrating a TunerStudio tune, evaluate
the source scale and translation with the selectors saved in that tune, before
comparing against destination values or applying field migrations. A unit label
alone is unreliable: some older INIs label temperature fields `psi` but use
the Fahrenheit formula. MSQ `<pcVariable>` values can supply selectors but
have no ECU storage. The offline lambda table importer uses the cell values
to distinguish AFR from lambda even when labels or selectors are stale.

The offline file loader builds its main-page image with `Msq.asImage` before
the UI opens the tune. The restore-point preview overlays saved fields with
`Msq.applyOnto`. Both paths need the same scalar and array display conversion
as offline preparation, including nonzero translation for Fahrenheit arrays.
Test the file loader and preview directly: a passing `openOffline` test alone
does not exercise either image path.

### Curve editor units

For a conditional array scale, `ArrayIniField.getMultiplier()` can represent
the first branch even when the tune selects the second. Resolve scale and
translation against the same main settings image as the axis and limits,
including when curve data comes from a secondary page. The displayed value
is `(raw + translate) * scale`. The offset passed to
`ConfigurationImage.setScalarValue` is therefore `translate * scale`.
PC variable defaults already use display units. Check the stored bytes
after an edit, since matching labels and limits alone can hide a unit error.

### Gear-bin units on tune import

An MSQ and its matching INI can spell the same gear unit `gear N°` and
`gear NÂ°` in either order: TunerStudio MSQs can declare Latin-1 for UTF-8
bytes, and tunes saved before `IniFileReaderUtil` pinned INI decoding to
UTF-8 can carry labels mis-decoded by the platform charset (Windows-1252 on
Windows under the bundled Java 17). `isMisdecodedUtf8` accepts both
directions. The gear-bin values need no conversion. A regression check using
real files should run the offline loader with both
`-Dfile.encoding=windows-1252` and `-Dfile.encoding=UTF-8`.

## Console keyboard shortcuts

Console calibration dialogs use ScrollablePanel, which tracks viewport width
but not height. A table can therefore retain its preferred height inside a
much taller viewport. Space-dependent table UI must consult the outer
JViewport extent (and table offset within its view), not just the table's own
height; re-evaluate after ancestor resize/layout as well as local resize.

- Whenever Console keyboard shortcuts are added, changed, or removed, update the user-facing legend in `java_console/ui/src/main/java/com/rusefi/ui/console/ShortcutsDialog.java` in the same change. Describe the action, focus/context restrictions, and relevant modifiers; keep the corresponding button/menu tooltips and accelerators consistent with the legend.
- `[tag:settings_menu_keys]` The Tuning and Gauges settings menus, their search fields and the Ctrl+K
  search share one key scheme, installed by `SettingsMenuTree.installKeys`. Arrow keys only move, so
  `MainMenuTreeWidget` ignores selection events while `SettingsMenuTree.isKeyboardNavigating()` is true;
  mouse and programmatic selections still open pages. In a text field Left / Right reach the tree only
  with the caret at the end, and otherwise call the field's look-and-feel caret action, looked up per
  key press because a theme change reinstalls it. Headless text fields cannot measure text, so tests
  replace `caret-forward` / `caret-backward` with recording actions instead of checking the caret.
- Window-wide keys (`WHEN_IN_FOCUSED_WINDOW`) fire only while their host component is showing, so binding
  a key on a toolbar ties it to the tab showing that toolbar. Swing passes the key on to the next binding when
  the bound `Action.isEnabled()` returns false; tune Undo / Redo (`[tag:tune_undo_keys]`) uses this to leave
  Ctrl+Z to the Gauges arrange mode and to do nothing when there is nothing to undo. The arrange overlay
  (`FreeGaugeArea.Editor`) binds the same keys window-wide too, besides its focused key listener. It is in
  the window only while arranging, popped-out gauge window included, so layout undo works whatever has
  focus, for example a toolbar field.
- The arrange overlay's Ctrl+C / Ctrl+V (copy / paste a gauge) are on its focused key listener only, never
  window-wide, so text fields in the same window keep their own copy and paste. Ctrl+D is Disconnect
  everywhere (`ShortcutsHelper`); do not reuse it for a local action such as duplicate.
- A `JTable` with `autoStartsEdit` (the default) opens a cell editor for any unbound key, Ctrl combinations
  included, and consumes it, so a window-wide Ctrl key never arrives while the table has focus. Either set
  `JTable.autoStartsEdit` to false (TuningTableView) or let the key through in `processKeyBinding` (CurveWidget).

## ECU RAM write mode

An `EventTriggers` page-1 refresh loads ECU RAM as the working image and its new comparison
baseline, so controller-supplied changes (including base tunes) are not marked as local edits.
`TuningToolbarWidget.onEcuPageRefresh()` clears stale undo/upload state and refreshes field/menu
marks without disabling Burn (#10871). Discard returns to the reloaded page; other pages and the
file-save baseline are retained. This is a loaded reference, not proof of flash persistence,
just as on initial connection. Firmware `needBurn` reflects pending storage writes, not a
comparison of all ECU RAM against flash, so it cannot establish that a reloaded tune is saved.
`onDisconnect()` belongs only to a real disconnect.

`[tag:ram_write_mode]` `TuneWriteSettings` (UIContext, saved under `tune_write`) holds Auto, the default, or
Manual. Its switch (`TuneWriteSwitch`, Auto | Manual) sits right after Write in `TuningToolbarWidget.layOut`,
so the Tuning toolbar, its Gauges copy and their placeholder all show it; every copy follows the one setting.
The status strip (`WarningPanel`) does not. `TuningToolbarWidget` follows it:

- Auto: each edit restarts the 100 ms upload debounce, and Undo / Redo write the restored tune right away.
  Write to ECU (pen icon, after Burn) and Ctrl+W stay off. Burn (`tuneBurn`) is filled orange and Write (`tuneWrite`)
  is filled with the text colour (near-white dark, near-black light), on the Tuning toolbar, its Gauges copy
  and the Lua page; disabled buttons fall back to the neutral look, so Write reads on / off at a glance.
- Manual: edits and Undo / Redo of the main page stay in the console until Write to ECU or Ctrl+W. Other
  tune pages, such as the Lua script, are still written by their own page as soon as they change. Burn
  always uploads before it burns, so it writes and burns together without a prompt. Its note then starts
  "Wrote N values to ECU RAM, then burned" (`burnNoteText`). Switching back to Auto uploads any pending
  edits.
- Discard in Manual opens a menu only when there are unwritten values and RAM differs from the last load or
  burn, or other pages have edits; otherwise both choices give the same tune. "Discard unwritten changes"
  sets the session image to the RAM image, sends nothing, and records one undo step. "Discard all changes
  since burn" is the plain Discard, and it also writes the restored tune to RAM. The menu opens under the
  button that was clicked, so the Gauges copy works too. `JPopupMenu.show` needs a showing invoker and a
  display, so headless tests read the menu from `getLastDiscardMenuForUnitTest`.
- What ECU RAM holds is `BinaryProtocol.getControllerConfiguration()`. Only acknowledged page-0 writes
  advance it, so "not written" is the difference between the session image and that image; the toolbar
  keeps no copy of its own.
- Marks: in Manual, values ECU RAM does not have get a solid outline in `Console.Tuning.unwritten.border`.
  That covers table and curve cells (`UnburnedCellMark.Corner`, together with the not-burned triangle) and
  setting rows (`UnburnedRowMark`, around the not-burned tint). Cell tooltips add "ECU RAM: value", and
  count labels read "2 cells not written · 3 not burned". The reference is
  `TuningToolbarWidget.getRamImageForMarks()`, null in Auto, passed down by `setRamImage` along the same
  path as `setBurnedImage`. The toolbar's `onRamChanged` re-marks after Write, a RAM restore, a mode switch,
  connect and disconnect. Menu pages are dotted for not-burned changes only.
- Leaving the ECU: Ctrl+D, Ctrl+R, a click on the Connected chip and Tools > CAN proxy go through
  `UIContext.confirmUnwrittenChanges(action, proceed)`. TuningPane sets that gate to
  `TuningToolbarWidget.confirmUnwrittenThen` and clears it when destroyed; without a Tuning tab it just
  proceeds. With unwritten values it asks "Write and <action>" (proceeds once the write is acknowledged),
  Discard (back to the RAM image, then proceeds) or Cancel. The question is a seam
  (`setUnwrittenQuestionForUnitTest`), as headless Swing cannot show it. Closing the console uses the
  existing Burn / Discard / Cancel overlay: it also opens when only RAM differs, and its message says Burn
  writes first. Load Tune has no extra question: the loaded tune replaces RAM anyway, and its Save question
  keeps the edits. Losing the link (unplug, ECU reset) cannot ask.
- Only Manual uploads refresh the state label when they finish. A refresh after every Auto upload would
  replace the Burn note before it could be read.
- Wizards, Knock capture and Load Tune send their whole image right away, unwritten edits included.
  Lua Write sends its own page immediately, independently of main-page Manual mode.

Lua tab selection refreshes through the communication executor, including the
lazily built tab. Capture the protocol and document revision when requesting a
read, then check both before publishing on the EDT. Text equality alone cannot
detect edit/revert or an acknowledged write while the response is pending.
The active protocol must be open, online and outside tune review. Read/write
errors go to `MessagesCentral` even if the failed write closes its own stream;
an old connection's result must not alter the current editor.

Until a connection's first Lua read ends, the editor is read-only, tinted with
`Console.Lua.loadingBackground` and shows `LuaTextEditor.WAITING_FOR_CONTENT`;
Write and More… are disabled so an empty editor cannot overwrite the ECU's
script. The wait starts only for a clean editor, and ends on a successful read,
a failed read (editing is allowed again, the error is in Output) or a
disconnect. Later refreshes of the same connection do not lock the editor.
See `LuaScriptPanelCharacterizationTest.editorIsReadOnlyAndSaysSoUntilTheFirstScriptArrives`.

Lua Write reads a dedicated Lua page freshly before editing it. It compares the
complete zero-padded field and writes only the span from the first changed byte
through the last, with the proper source offset and ECU page offset. Shortening
also clears the old suffix and any stale bytes after its terminator. An unchanged
field sends no RAM writes but still restarts Lua. Without a secondary-page
comparison, the existing full-field fallback remains. Legacy main-page Lua keeps
its main-tune edit integration. Publishing secondary-page dirty
state and marking editor text clean happen only after acknowledged writes; reset
is queued afterward. See `LuaWriteTransferTest` and `LuaTuneEditTest`.

Large page reads or writes hold the communication executor. A console command
queued behind them waits up to `Timeouts.COMMAND_QUEUE_TIMEOUT_MS` (60 seconds)
for dispatch; `BinaryProtocol.doSend` starts its separate 10-second execution
budget after dispatch. Expired queued requests are canceled so they cannot run
later. Cancellation does not interrupt an in-flight transaction, whose outcome
can be ambiguous after a timeout. Only an acknowledged binary execute response
produces a synthetic command confirmation. See `QueuedTextCommandTest`.

Page reads retry only the current chunk after an explicit busy/overrun rejection,
bounded by the I/O timeout. Already accepted chunks are retained. Missing,
malformed or other rejected replies still fail the read without replay. Lua
refresh tests cover tab selection, unsaved edits and obsolete read results;
`BinaryProtocolTest` covers chunk retries and persistent busy replies.

Full-image loading applies the same bounded busy retry to its current chunk and
final configuration CRC check. A busy CRC reply retries the CRC request without
reading the image again. A missing PCAN image chunk still closes the transport
to discard a partial ISO-TP response before reconnecting. See
`BinaryProtocolConnectionStatusTest` for both busy recovery and disconnect cases.

A TunerStudio reply can span several ISO-TP messages. A sequence gap may leave
part of the body buffered after the reader consumes the header. Keep the first
gap as a boundary until the next request so late bytes cannot complete the
damaged reply. The ECU can finish pacing the block and then wait 1 s for CTS,
longer than the tuner's 200 ms outbound CTS timeout. `PCanIoStream` delays the
next write while the reader drains frames. A missing scatter reply ends the
poll. Explicit busy and unsupported replies still allow range reads.

`LuaService.applyLuaScript` already runs on the communication executor. After a
successful burn it calls `BinaryProtocol.executeTextCommandOnLinkThread` inline
to acknowledge `luareset`; it must not queue a command and wait for the same
executor. Only an explicit busy rejection is retried, within the I/O timeout.
A missing or invalid reset reply fails the apply result without replaying an
operation whose outcome is unknown. Results retain completed write/burn progress.
An execute ACK proves dispatch; use a Lua execution marker to verify the new VM.
See `LuaServiceTest.applyLuaScriptResetsOnCommunicationWorker`.

Uploading a large Lua field and compiling it are separate checks. Successful
RAM readback does not prove the new VM is running: check its execution marker
and Lua diagnostics. Compiled instruction count, constants and runtime data
must fit the board's Lua/common heap; source length alone does not establish
that. A dense script can report `Lua script loading failed: not enough memory`
while CAN replies and ECU uptime remain healthy.

## Console theme files

The console's FlatLaf look is defined in `java_console/ui/src/main/resources/com/rusefi/ui/theme/`
(`[tag:console_theme]`, registered in `UiHelper.configureLaf()`): `FlatLaf.properties` for
sizes/shapes shared by all themes, `FlatLightLaf.properties` and `FlatDarkLaf.properties` for
palette variables and colour keys. Do not put colour keys in the shared file: FlatLaf's built-in
`FlatLightLaf.properties` assigns most of them and wins. Add new look settings there rather than
as `UIManager.put` calls, so they follow the active theme.
Users pick the theme in File > Appearance (Light, Dark, Follow system; `ConsoleTheme`,
`[tag:console_dark_mode]`). It is read once in `UiHelper.configureLaf()` and applies on the next
start, because many panels read their colours when they are built; `-Dconsole.theme=dark|light`
overrides the saved choice. Every new colour key goes into both theme files (`ThemeParityTest` checks
equal key sets and contrast). `LightThemeSnapshotTest` pins every resolved light colour, so a
refactor of the theme files must leave it green; an intended light change updates
`light-theme-snapshot.txt` from the copy the failing run writes to `ui/build/console-theme/`.
FlatLaf's Linux defaults make `TitlePane.closeHoverForeground` and
`TitlePane.closePressedForeground` aliases of `TitlePane.foreground`; on other
platforms they remain stock white. `LightThemeSnapshotTest` derives the Linux
expectations from the pinned title colour and omits these aliases from its
replacement snapshot, so the same baseline works across platforms.
`tint()` mixes with white and glows on dark backgrounds: the dark file uses `shade()` instead.
Hard-coded `Color` values in `ui/src/main/java` are counted by `HardcodedColorRatchetTest`
(`[tag:fixed_color]`): take colours from the theme, or mark one that must look the same in every
theme with that tag and a reason; lower `hardcoded-colors-baseline.txt` when removing them.
The value colour scale of tables, curves and 3D views (`CalibrationColorPalette`) comes from the
`Console.Calibration.low/middle/high` theme keys: light cells in the light theme, dark cells in the dark
theme, the same cool-to-warm hue order in both. Each scale keeps one text colour across all its cells;
the live-point marker drawn over it stays `[tag:fixed_color]`. The table's axis values and selection use `Console.Calibration.axisBackground/axisForeground/selection`; a selected cell keeps its value colour under a tint, with an outline only on the block's outer edges (`CalibrationColorPalette.selectionEdges`, shared with curve cells); 3D facets and selected curve points use the same selection colour. The curve plot is themed (`Console.Tuning.curve.*`, background `Console.Tuning.surface.background`), not a black scope. While a curve is edited its plot scale only grows (`CurveWidget.growAxis`); a tight refit after each edit made the unedited points jump. A dragged point keeps its grab offset and stays inside the visible plot; values beyond it are typed in the table (up to the field limits), or reached after "Fit to limits", which plots the field limits instead of the INI's suggested `xAxis`/`yAxis` range. Field limits are loose safety caps (e.g. `crankingFuelCoef` 0..50 against a 0..3 plot), so they are not the default scale. The table has 2 px intercell gaps and no grid lines (re-applied in `updateUI`), and `changeSelection` scrolls to the cell including its gap.
Colours inside images are invisible to that test: load the `icons/tuning/*48.png` icons through
`TuningIcons.load`, which lightens them in the dark theme (`TuningIconsTest` checks their contrast).
Java's logical `Font.MONOSPACED` renders as Courier New on Windows; use `ConsoleFonts.mono()` for
monospaced console text. Toolbar controls share `JoinedButtons.HEIGHT` so a row lines up.
For a rounded panel, set a `FlatLineBorder` with an arc: `FlatPanelUI` then paints the background
rounded too. Do not also set `FlatClientProperties.STYLE` (`arc`) on the panel, because applying a
style drops a border set earlier (see `WizardStyle.styleRounded`).
On Windows 10+ FlatLaf resizes custom-decorated windows through its native window border,
which it skips for `setUndecorated(true)` windows; its Swing resizer is only installed when
the native border is unsupported. An undecorated FlatLaf dialog is therefore a fixed size on
Windows: leave it decorated and let FlatLaf apply the decorations (`DetachedPanelTitleBar`).

## Settings help files

Help longer than the one-line INI tooltips lives in Markdown files in
`java_console/ui/src/main/resources/settings_help/` (format in its README), keyed by INI field, dialog,
table or curve name (`ExtraHelp`). An entry replaces the INI help in the rusEFI tuner's help card and
gives a page or panel without INI topic help its "About this section" link; TunerStudio only sees the
INI help. SVG diagrams render with jsvg, which supports neither CSS custom properties (`var(--ink)`)
nor the wiki figures' web fonts: without `HelpSvg.prepare`, fills draw black, strokes vanish and text
falls back to a serif font. jsvg also drops the space after a `</tspan>`, so `prepare` turns it into
a no-break space. Each diagram is one file made by `bin/sync_settings_help_figures.py` from the wiki's
light/dark pair; `prepare(svg, dark)` takes the dark colours from its
`@media (prefers-color-scheme: dark){svg{...}}` rule, which jsvg could not apply itself.
`SettingsHelpTool` (Gradle `:ui:settingsHelpList`, `:ui:settingsHelpStarter`) walks the INI menus,
dialogs and panels in screen order to list settings with their INI names and to write starter help
files. An entry with no text is ignored, so an unfilled starter section keeps the INI tooltip.

## Java Version Constants

TunerStudio's bundled runtime is Java 8. Gradle's Java 11 toolchain with
source/targetCompatibility=8 still permits newer JDK API calls, producing
Java 8 bytecode that crashes at runtime. The INI module uses --release 8 and
has a java8Test task; pass -Pjava8Executable=<TunerStudio runtime8/bin/java.exe>
to test with the installed runtime. The plugin launcher compares both exact
file size and timestamp against the server, so a locally rebuilt cached body
JAR is replaced on the next online plugin launch until the fix is published.

Java sources are compiled as UTF-8 via `options.encoding` in the root `build.gradle`
(`[tag:java_source_encoding]`, guarded by `SourceEncodingTest`). Without it, Windows
builds garble non-ASCII literals. On a Windows checkout, `SensorLoggerTest` (temp
directory still locked at cleanup), `FirmwareSourceCodeDownloaderTest` (two
rollback-failure cases that expect an `IOException` Windows does not raise) and
`CalibrationPanelWorkspaceTest` fail independently of the change being tested.
`ConsoleThemeTest` asserts light-theme colours but `UiHelper.configureLaf()` honours the saved
console theme, so with "Follow system" on a Windows desktop in dark mode it fails; run the Java
tests with `-Dconsole.theme=light` (e.g. in `JAVA_TOOL_OPTIONS`) to pin the theme.

- When modifying Java code (`java_console/`, `java_tools/`), bump `UiVersion.CONSOLE_VERSION` in `java_tools/version/src/main/java/com/rusefi/UiVersion.java` to the current date in `YYYYMMDD` format as part of the same change (no-op if it already shows today's date).
- `Autoupdate.AUTOUPDATE_VERSION` in `java_console/autoupdate/src/main/java/com/rusefi/autoupdate/Autoupdate.java` is a separate, manually managed version for the updater executable. Bump it (same `YYYYMMDD` format) only when the change affects updater behavior, i.e. code that runs inside `rusefi_autoupdate.exe`.

The standalone updater overwrites its own JAR during extraction. Classes first
used after that point can fail to load even though they are packaged correctly.
Installed launchers use `installation.properties` and bypass the default launcher
lookup, so they do not necessarily preload the same classes as extracted bundles
(#10368: `OsUtil`). Resolve launch-time dependencies before extraction; test in a
fresh JVM so earlier tests cannot hide lazy-loading failures.

### VE Autotune

**Channels.** The active INI maps can share a target table while using distinct measured mixture and EGO channels,
and the VE and target load axes can follow different output channels. Evaluate array scale expressions against the
same tune as the live readings: the default array multiplier can represent lambda while the ECU reports AFR.
Analysis uses the current poll's resolved channel map on the connection thread, because the general sensor cache
keeps old values when a channel is missing from a poll. A map's bank is the trailing number of its raw lambda
channel (`lambdaValue` bank 1, `lambdaValue2` bank 2; `Gego` is bank 1's STFT, `stftCorrectionN` bank N). With one
VE table per cylinder (hd81: map 1 rear, map 2 front), a table whose wideband, STFT and LTFT are not from one bank,
or whose cylinder `cylinderBankSelect` puts on another bank, is not learned. lts-25kansas firmware is refused.

**Correction.** F = raw lambda(t + d) / `targetLambda`(t) x EGO / 100 x (1 + LTFT, only while `ltftCorrecting`) x
IAT and CLT coefficients, with d the table's wideband delay (standard 0.08 s + 1.5 engine cycles). `targetLambda` is the ECU's final target, WOT
enrichment included. The IAT/CLT coefficients are richness the tune wants, so the VE must not absorb them; baro
correction stays out because it is an air-model correction that is meant to land lambda on target.

**Readings far off.** [tag:ve_range_edge] One reading measures F from `VeCellStatistics.FACTOR_MIN` 0.70 to
`FACTOR_MAX` 1.45, about 30 % rich to 45 % lean. A reading that passes every other check and reads further off counts
at that edge (`VeCellStatistics.limited`, in `VeAutotune.learn`), flagged readings as clean ones: the cell is at least that
far off, so a cell far from its target is corrected in steps, each inside the change limits, with no hand edit. Every
other check still comes first: the wideband ready and inside its own span (0.50 to 1.95 lambda), engine state, fuel
cut, acceleration enrichment, steady load, RPM and exhaust reversion. Only a factor that is not a number is rejected
(`VeRejectReason.FACTOR_RANGE`, "Mixture reading not a number"). A cell leaner than the wideband can read (above about
lambda 1.95) still cannot be measured: its readings fail the wideband span. Where at least half of the data a cell's
AFR error is read from sits on an edge (`VeCellStatistics.Summary.edge`: the median in the edge bin;
`VeAutotune.errorEdge`; one rule, `VeCellStatistics.edge`, for a reading and for a cell's data), every screen says the cell is at least that far off: "<-30.0" or ">+45.0" in the AFR error
view, "(<-0.300 λ)" in the cell box, "Needs more than 30 % less fuel" and "measured more than 30 % rich (<-0.300 λ)"
in the tooltip, and a line per table in Details ("N cells read further off than one reading can measure, so they are
corrected in steps: ..."). While the latest reading counts at an edge the cylinder card reads "learning: mixture far
off, corrected in steps" ("learning (preview, nothing is written): mixture far off" outside live tuning), in the
action level's colour, not the working green (`VeStatus.Level` drives only a card's colour, icon and spoken word,
"Needs you"). Its detail (Details, the icon's tooltip, the screen reader) ends with what to do: "If the fuel here was
right before, check the wideband and its wiring first." (`VeAutotunePane.FAR_OFF_ADVICE`). The risks,
measured in simulation, are those a false reading inside the range has today, deeper:

- A wideband that reads falsely more than 30 % rich for 3 s on a correct cell takes 35 to 42 % of its fuel out for 4
  to 6 s (worst 16 s) before the tool puts it back.
- At a point between two load rows the same false reading can leave the higher row up to 28 % lean until the engine
  next runs there.
- A wideband stuck that far rich for 30 s takes out the whole session limit.

**Delay per table.** [tag:ve_delay_per_table] The delay d is a property of each VE table: `VeDelayModel` holds
fixed seconds, engine cycles (RPM floored at 400) and the sensor response time the delay includes. Every table runs on
`VeDelayModel.DEFAULT` (0.08 s + 1.5 cycles, response 0.05 s); `VeAutotuneEngine.setDelayModel` gives a table another
model, and the console does not call it with anything else yet. The setter refuses a model outside
`VeDelayModel.allowed`: parts not finite or negative, a delay shorter than the standard less 30 ms or longer than 5x
the standard at any RPM (the longest is 2.65 s at the RPM floor), or a response longer than the delay.
`VeAutotuneEngine` has one rate pass for all tables and, per table, its own align and judge progress: a table pairs
and judges a point once its own reading and look-ahead are in, and never waits for the other table's delay. The
reversion check reads the other cylinder at the checked table's own reading time, which with equal models is the
shared reading. Events count up to max(0.10 s, response + 0.05 s) past a point (`LEAD_SECONDS` and `STEADY_BEFORE` on
the standard). Without that, a long delay with a slow response would pair a point with mixture from an enrichment or a
cut that started after it. Looking back, a slow response still shows the mixture from before a hold ended, so the holds
after a cut, an enrichment, the wall film and an event last longer by `VeDelayModel.backHold` (3x the response beyond
the standard's 0.05 s, 0 on the standard). A point keeps the look-ahead and hold of the model its table paired it with,
also when the model changes before the point is judged. Each table has its own judged time, the newest point it
judged: `VeLiveWriter` and `VeLiveSession` decide each table's cells (passed on its clean and on its flagged lean
data, held, the wideband check of added fuel, which addition only flagged readings made due) on that table's own
time, which the pane takes from `VeAutotuneEngine.judgedTimes`. A table learns
a flagged reading that asks for more fuel into `leanStats` ([tag:ve_reversion_adds_fuel]) on its own reversion flag and
its own reasons, at its own judge time. The writer's own clock is shared by both tables: the pace between writes, a
table settling after a write (`settled`), a deferred removal's `deferredSince`, the additions waiting behind an upload
of flagged readings alone (`queuedSince`) and the confirm timeout. Engine-wide counts take each point once,
from the first table that judges it: the collected and steady seconds, the reasons (also `Judged.engineReason`; each
table's own is in `Judged.tableReason`) and `judgedTime` (the newest point any table judged). The tables share one
write schedule, as on the standard: one write in flight, and, where no table counts the averaged hold, the decisions at
most every `WRITE_INTERVAL` for both tables, with the session judging a table's wideband only at those ticks; clean
high-load additions go out in between ([tag:ve_high_load_addition_now]). So with
both tables written, the other table's writes can move a table's write ticks, by up to the write
interval either way, and its data after them; its learned data and proposals do not depend on the other table's
model. Preview Apply waits until the table furthest behind has judged the collected points, so a table on a longer
model holds up Apply of both. The history is trimmed relative to the oldest point a table has not judged, so a long
delay keeps more points and the 2 s look-back stays whole. A table on a longer model gets its own data later by the
extra delay, and after events also by its longer hold. A pause in the frames over `MAX_GAP` ends the segment: every
point whose reading lies past the last frame is lost as a data gap, a whole delay's worth (0.53 s at 400 rpm on the
standard, 2.65 s on the longest model). `VeDelayParityTest` compares whole live sessions on `VeLiveDyno` against
recorded references. The sessions cover holds, pulls, both cylinders,
10/20/25 frames a second, a frame pause, trims, a trim clear, the idle test setting on and off, and exhaust reversion
at high load: flagged lean readings learned and written alone, and with 1.5 s uploads an addition waiting behind such a
write; those two traces also hold the flagged lean statistics, the fuel added on flagged readings and every write's
flagged marks. Any write, status or statistic that differs fails it. Running the class with the system property
`ve.delay.parity.record` set to a folder records new references there instead of comparing.

**Units.** A table stops for "different units" only while its units are unproven: about 1 s of on-table running in
which the ECU's own VE (`currentVe` / `ve2value`) matches the lookup where the surrounding cells differ proves them
and lifts a stop; without proof it stops after 5 s of running with half of it off the table. A point whose ECU VE
differs from the lookup by more than 2 % and 0.5 VE is not learned: wrong units, idle VE or blends.

**Statistics.** Each point is spread over the four surrounding cells with `TableRebin`'s bin search and weighted by
its duration against a 25 Hz sample (up to one sample, up to three in the high-load rows). `VeCellStatistics` takes medians
and MAD from bounded histograms, so they can be one bin (0.0005) off an exact weighted median. A cell is Done
(within the deadband) only on enough data of its own, points whose interpolation weight on it is at least 0.25
([tag:ve_autotune_own_data]); next to a held point most of its data is the neighbour's. `VeReversionGate` runs on
hd81 only; its implied-VE ratio against the other cylinder is ECU VE x F and leaves the per-cylinder fuel trims
out.

**Readings on locked cells.** [tag:ve_locked_share] A reading of which more than a quarter, by interpolation weight,
sits on locked cells of a table (`VeAutotune.MAX_LOCKED_SHARE`, no setting) does not change that table's unlocked cells
around it: `VeAutotune.spread` gives it to them as unused data (`VeCellStatistics.addUnused`, not as reversion), in
`stats` and in `leanStats`, rich or lean, also a flagged lean reading in a warning row. Every corner of a reading takes
its whole error, and a locked cell cannot answer, so without the limit the reading stays off and the unlocked corners
are corrected again and again, far past what the engine needs. The locked cells collect and show their data as ever, a
lock in one table does nothing in the other, and with no cell locked nothing is held back. The cost: a cell beside a
lock learns only while the engine runs at least three quarters on unlocked cells, and a lean reading mostly on locked
cells adds no fuel beside them. An unlocked cell that has only such readings has the status `LOW_DATA` ("Collecting").
`VeLockedNeighbourTest` holds the rule.
While the rule holds back the reading of a table that runs lean at high load, no fuel is added, so the red card is
`LEAN_NO_MORE` with the reason "the reading sits on locked cells" (`VeAutotunePane.leanWarning`). It asks
`VeAutotune.heldByLocks`, the method `spread` learns by, at the point of the newest lean reading
(`VeLiveGuard.leanHeldByLocks`), and gives this reason only when no other one holds: a stopped or paused session, a
locked nearest cell or its session limit is said first. The share of a flagged reading that the rule holds back counts
neither in `reversionLearnedSeconds` nor as set aside for reversion in `rejectSeconds`; the share on the locked cells
counts as ever. `VeLockedNeighbourPaneTest` holds the card.

**Exhaust reversion at high load.** [tag:ve_reversion_adds_fuel] The owner's rule: at high load a lean reading always
gets fuel, within the richer limits; where reversion is real there (lugging below 1300 rpm) the table can end up too
rich by up to the richer session limit (50 % by default). "High load" here is the warning rows (`guardedRows` /
`VeLimits.warningRows`: from the lower of "High load starts at" and its default), so raising the setting never lifts
the rule; the richer change limits still apply only in `highLoadRows`. It is fixed, not a setting. `VeReversionGate`
and its evidence are unchanged; it also flags on-target and rich neighbours of a lean reading (`DILATE`), so the rule
is one-sided. A flagged point whose own factor asks for more fuel (F > 1; past 1.45 it counts at 1.45) is learned in the cells of warning
rows (and where a clean point would be, film rows included) into a second statistics, `VeAutotune.leanStats` with its
own `leanLastData`; a point learned so in every cell it reaches reports no reject reason, and one that straddles a
warning row and the row below counts as set aside for reversion only the share its warning-row cells set aside (its
lower cells learn it as clean, below).
`stats`, `lastData` and the cell enrichment of the trim floor keep only clean points, so every
fuel-out decision (removals, reversion hold against fuel out, trim floor) is made on clean data by the same rules.
Why two statistics: a weighted median with outlier trimming is not monotone in
added points, extra weight reaches `MIN_WEIGHT` sooner and lowers the reversion share, so one shared statistics could
take fuel out sooner or on data set aside before.

`VeAutotune.leanAddition` takes the proposal from `leanStats`, with no reversion hold, only in a warning row, only when
it adds fuel and more than the clean proposal at that moment; otherwise the clean proposal stands, `REVERSION_HELD`
included (shown as collecting, `LOW_DATA`, while the lean data are still too few to add). In the live session
(`VeLiveSession.due`) the clean proposal is always decided first. A `leanAddition` that the session limit leaves at
the cell's VE adds nothing: there the clean proposal decides, in what the session offers and in `due`
([tag:ve_lean_adds_or_clean_decides], `VeLiveSession.proposal`, `VeLiveSession.leanAddition`), so it never hides a
removal that is ready. Where the clean data add fuel themselves, the addition
keeps their timing and goes out with the larger value: the flagged
weight never makes an addition due sooner with less. Only a cell the clean data do not add to (held, too little data,
within the deadband or taking fuel out) is due by the flagged readings' own data. Such a write (`Change.flagged`,
`Write.flaggedOnly`) is one the clean data would not have sent, so `VeLiveWriter` lets it move no shared pace
(`sentAt`, `decidedAt`, `addedAt`, `apart`; the confirm timeout counts from `uploadedAt`): it delays no other
addition beyond the upload in flight; its own table still waits `WRITE_INTERVAL` before taking fuel out. The writer
keeps that the write in flight is such a write (`inFlightFlaggedOnly`): without the averaged hold too, an addition that
becomes due during its upload waits for it and goes out on the tick that sees the ECU hold it, also when what made it
due (a hold, a pass) ended meanwhile. The cells of the write in flight never wait for it. The code without the rule
would have sent such an addition when it became due, so it goes out with at least the VE it was due with
(`VeLiveSession.queuedAdding`: table written, cell unlocked and still at the VE it was decided on; more where its data,
as they read then, ask for more). The writer keeps per waiting cell when it was first due (`queuedSince`); the
decisions' pace (`sentAt`) counts from when the first clean one became due, and `VeLiveSession.next` waits
`WRITE_INTERVAL` from then, as if it had gone out then, so no removal joins it sooner; additions that waited on flagged
readings alone move no pace. A waiting change offered on flagged readings alone counts as such only while the clean
data add nothing to its cell (`stillFlagged`). Stop, Restore, a hold or a lost link drop what waits. While the
write in flight carries a clean change nothing waits, as before (`VeReversionHighLoadTest.anAdditionDueWhileAFlaggedOnlyWriteUploadsGoesOutOnceTheEcuHoldsIt`,
`VeLiveWriterTest.stopDropsTheAdditionsWaitingForAnUpload`). The wait for the upload itself remains: one write is in
flight at a time. Without the averaged hold a removal
that waited only for that (`Change.deferredSince`) moves the decisions' pace (`sentAt`) no further than to when it
first became due, so no later addition waits longer for it. With the averaged hold a table can also be unsettled after
a write that moved the pace, so there such a removal moves the pace from when it goes out, as before
(`VeLiveWriterTest.withTheAveragedHoldARemovalThatWaitedForItsTableMakesNoLaterWriteSooner`). A change
that flagged readings made due counts as one only while every write joined into it offered the cell so
(`VeLiveSession.join`). With the averaged hold, additions of flagged readings alone that an averaged hold made due do
not set the tables apart (`VeReversionHighLoadTest.flaggedOnlyAdditionsOfAnAveragedHoldDoNotSetTheTablesApart`).

**Fuel added on flagged readings.** [tag:ve_flagged_fuel_excess] Fuel is taken out only as far as a cell reads rich
beyond what flagged fuel next to it can explain; a cell's own flagged fuel comes out on its own rich readings like any
other fuel. Every cell keeps an excess factor (`VeAutotune.flaggedFuel`, 1 to start). When a write that adds fuel from
`leanAddition` is sent (`VeLiveSession.sent`, so a write never confirmed keeps it), the factor is multiplied by newVe /
max(oldVe, clean), where clean is the session-limited clean proposal when that adds fuel (`Change.cleanVe`): the fuel
the clean data would not have written. Every write that takes fuel out of a cell, live (`VeLiveSession.sent`) or by
Apply (`VeApplyPlan.Table.recordFlaggedFuel`), shrinks its factor by the same ratio, newVe / oldVe (with a trim moved
in, newVe / trim-only VE), never below 1 (`VeAutotune.flaggedFuelTakenOut`). Apply's changes count once its sequence
reaches APPLIED (`VeAutotunePane.recordFlaggedFuelOnceApplied`): an Apply that fails, is undone in Tuning before the
ECU holds it, or waits for Write to ECU in Manual write mode leaves the factors as they are. E(row, col) is the largest factor among the up to eight neighbours of the cell,
minus 1 (`VeAutotune.flaggedExcess`); the cell's own factor does not count. Its own rich readings show that its fuel is
too much, so they are corrected like any cell's, by the same limits, trim floor and band. A neighbour's flagged fuel
reaches the cell's readings only through interpolation: taking it out of the cell would leave the cell lean once the fed
cell is corrected (simulated: 138 s more than 2 % lean, worst 32 %, with the rule deleted), so that hold stays, and it
ends as the fed cell's own readings take its fuel out. A clean proposal that takes fuel out is computed again from
factor x (1 + E) (`VeAutotune.cleanProposal`), by the same limits, session limit and trim floor (`VeLiveSession.floor`),
which keeps the smaller removal; when nothing is left to take out the cell is `REVERSION_HELD` with
`VeCellProposal.flaggedExcess` > 0 (Held, not Done: so is a cell Done on its raw need whose corrected need asks for fuel
past the tolerance). Additions are unchanged bit for bit, and so is every cell with no such fuel among its neighbours.
The same rule runs in the table, the cockpit, the live session and Apply with the engine stopped (need = factor x (1 +
E) / (1 + trim) - 1).
Apply with the engine stopped can write a `leanAddition` proposal (`VeApplyPlan` takes `proposal`); the plan notes
each such cell when it is made, with the fuel before (its trim-only VE), the VE written and what the clean proposal
would have written (in a left-out cell at least its old VE), and the pane records them in the tables read again after
Apply once the ECU holds it (`VeApplyPlan.Table.recordFlaggedFuel`). Stop, Start and clearing data keep the factors. Every rebuild of the tune
objects with the same INI carries them into the table of the same name and axes, whatever its VE values are now
(`VeAutotunePane.restartKeepingFlaggedFuel`): Reset data, a setting change that drops the collected data, Apply and the
trim move, because the flagged fuel is still in the table and keeping the factor errs toward keeping fuel. A rebuild
that reads no table (no working tune and no link) keeps the tables from before it, and the next rebuild with the same
INI carries from them only into a table whose VE values equal the held table's exactly (the same tune came back);
another tune starts at 1, and the held tables are dropped once a rebuild reads any table. Restore sets
them back to what they were at the Start of the session whose VE it writes (`VeLiveSession.restored`,
`VeAutotune.restoreFlaggedFuel`), also in tables read again since that Start. Another load or RPM breakpoint, another
INI, an ECU with another tune and a console restart start them at 1. Undo to the start and hand edits do not change
them, which keeps fuel.

What the correction bounds: a point's fuel is interpolated from its corner cells, all inside the 3x3 of every cell its
data reaches, so the engine got at most (1 + E) times the fuel it would have got without the flagged fuel, and each
reading F would have been at most F x (1 + E) without it. Where every point of a cell scales alike, the corrected
proposal is no leaner than the proposal of the table without that fuel on the same frames: the weighted median scales
with a constant factor and the step limits are monotone (`VeFlaggedFuelTest.noRemovalGoesFurtherThanWithoutTheFlaggedFuel`
checks a corner, an edge and an inner cell). Points scale unevenly, by 1 to 1 + E depending on where they sit, and
then the outlier trim around the median (`OUTLIER_MAD_K` x max(MAD, `MAD_FLOOR`)) can keep other points: without the
flagged fuel the trimmed mean can be higher and the kept weight lower, so a removal can go somewhat further, or come
with less kept weight, than the table without that fuel would allow. An exact bound over every such trim exists, but
it holds some removals for a second and then lets a larger one out on the newer data, which is larger than the code
without the rule writes; the correction stays at factor x (1 + E). It does not bound what the different fuel changes
later either: other readings, other data restarts and other moments of writes.
The Held tooltip names the held cells and a line per table under Details names the fed cells whose flagged fuel is
more than one grid step of the table's VE (`VeAutotune.grid`). The tooltip reads "Held:
fuel was added next to this cell where readings looked like exhaust reversion. That fuel can make this cell read rich,
so no fuel is taken out here while the cell next to it holds it. If this cell reads lean, it still gets fuel."; a fed
cell is never held by its own fuel, so it shows none of this for that fuel. The Details line reads "fuel added where
readings looked like exhaust reversion in <cells> (largest +N %) keeps fuel in the cells next to it as far as it
explains a rich reading there". It says "where", not "on": a cell whose flagged readings ask for no more fuel while its
clean readings read lean gets its fuel from `leanAddition` too (no reversion hold at high load), and that fuel is
recorded the same way, as fuel the code without the rule would not have added. The Held line of the legend is one line
that holds for every kind of held cell and sends the tuner to the cell's own tooltip: "Held: exhaust reversion keeps
fuel from being taken out here; point at the cell to see why".

What this does not bound: after the first write that differs from the code without the rule, the engine runs other
fuel, so the readings, the cells' data restarts, the neighbours' shared points and the moments of every later write
differ. On the simulated dyno that moves removals in other cells, in the rows below and in the other cylinder, mostly
by fractions of a second, sometimes sooner, and an early small addition can leave a cell with less fuel than the code
without the rule would have had a little later (up to about 6 % at one moment in the worst seed and scenario
measured). `VeReversionHighLoadTest` holds the fixed guarantees: `theScenariosWriteAsRecordedWithTheHoldSeam` records the
scenarios' writes with the seam `keepReversionHoldForUnitTest` (a record of today's output, not a rule), and `leanerWritesNeverSoonerLargerOrNewer`
asserts on its scenarios that every difference starts with an addition in a warning row, no later and no smaller, and
that no cell ever has less fuel, nor a removal sooner, than without the rule. Details reports per table the seconds of
flagged readings learned this way. The seam keeps the warning rows' hold as it was; below the warning rows flagged
readings are learned with or without it (next paragraph).

**Exhaust reversion below the warning rows.** [tag:ve_reversion_below_warning_rows] The owner's rule that no check of
how tidy the data look may hold a correction back: below the warning rows (`guardedRows`) the reversion flag does
nothing. `VeAutotune.learn` learns a flagged point whose data reach no warning row as a clean one, in both directions,
and `spread` learns the lower corners of a point that straddles the lowest warning row as clean; no cell there is
`REVERSION_HELD` by the share rule, and the reversion seconds (`rejectSeconds`) count only what was really set aside.
In the warning rows nothing changes. `VeReversionGate` still flags as before: below the warning rows its flags count
only for display, as `VeCellStatistics.Summary.flaggedWeight` (`VeAutotune.flaggedShare`). From
`VeAutotune.FLAGGED_NOTE_SHARE` (10 %) of a cell's data, its tooltip ends with "N % of these readings look like exhaust
reversion; fuel added here may be too much." and Details has a line per table: "<table>: N % of the readings of
<load> <rpm> RPM, ... look like exhaust reversion; fuel added there may be too much". The cause: a
noisy rear wideband at idle reads to the gate as persistent reversion, and the hold keeps a truly 5 % lean idle cell
uncorrected for 10 minutes in 4 to 9 of 32 simulated runs. A flagged-fuel hold ([tag:ve_flagged_fuel_excess]) can still hold a cell in the row right below a warning row, because fuel was added next
to it on flagged readings in the warning row. The known cost, where reversion is real below the warning rows, is fuel
added on false lean readings up to the session limit; with closed loop on, the ECU's trims come on top of that
(measured: the mixture ends 66.5 to 67.4 % rich). Simulated at 25 readings a second (12 seeds, 180 s, 2 % band):
constant chatter on a correct idle cell ends it about 7 % rich (9 % worst), where the hold kept it right in 7 of 12 runs;
an absolute lug reading ends it at the session limit (+50 %); reversion that comes and goes (chatter 2 to 5 s in every
10, lug 1.5 s in 10) ends it +0.2 to +3.5 % rich (worst +6.5 %); flagged lean spikes on a truly rich cell can make it
read done while it is still about 3.5 % rich. Off idle, constant lugging outside the lugging filter's zone
([tag:ve_lug_filter]) ends a cell +50 % rich, against +42 % with the hold. With that filter off, a point that
straddles the lowest warning row with a truly 5 % lean cell in each row, as at 1036 rpm / 70 kPa, gives the cell below fuel at once while the warning-row cell waits for its own lean data: after 180 s the cell
below is about 4.7 % rich and the warning-row cell still about 4.5 % lean.

**Leave-alone band.** [tag:ve_autotune_done_within] The setting "Leave alone within ± X % AFR error"
(`VeLimits.doneWithinPercent`, default 2 %, 0.2 to 5 %): a cell that reads closer to its target than this is not
corrected and shows as done. The measured need is the AFR error in per cent (`need = measured / target x corrections
- 1`), so one number serves both. The AFR error is how far the cell's own fuel is off: the error the wideband would
read with the ECU's own corrections (closed loop, trims) taken out, so a cell that closed loop holds on target still
shows its error (`VeTableCells.AFR_ERROR_MEANS`, in the view button's and the setting's tooltips; the setting's
always shown text says it in short). Beside the entry `VeLimits.bandAt` shows what it means at the target under the
engine of the table shown ("= ±0.29 AFR at 14.6", in lambda "= ±0.020 λ at 1.00"), and the limits line under the
table always names it ("; leave alone within ± 2 % AFR error"). It is saved with the change limits and the key
`done_within_chosen`; a stored band of exactly 0.5 without that key reads as 2 % and is not damaged, any other stored
band is kept ([tag:ve_band_marker]). [tag:ve_band_live] It stays open
while live tuning writes, when the other limits are locked (`VeLimitsPanel.setEditable` locks every entry but the
band; `VeLimitsPanel.LOCKED` says so): the session keeps the limits in force at Start, and the text of **What Start does** does not name the
band, and the pane hands the band to every table (`VeAutotune.setBandInForce`), which judges every proposal by it
(`VeAutotune.band`), the session's included, from the next refresh on. The learning tests and the change-limit dyno
tests (`VeTunerStudioLimitsTest`) pin `VeOldLimits.BAND` (0.5 %), so their numbers do not follow the default band.
Done is judged on the cell's full
measured need (`factor / (1 + trim) - 1`), not on the weight-blended step: a cell whose blended step is too small to
write but whose need is outside the tolerance stays Collecting (LOW_DATA). Nothing inside the tolerance is written;
outside it the smallest step written is the smaller of the tolerance and the deadband. A lean reading (needs more
fuel) in a row where lean readings are warned of (`guardedRows`, so raising the high-load start never widens it) is
done only within the smaller of the setting and the deadband (`VeAutotune.doneWithin`). Rules that react to lean
readings or add fuel (the lean warnings, `VeLiveGuard`) keep their fixed values.

**Done holds.** [tag:ve_done_hold] The console makes every tune with the hold off (`VeAutotune.doneHold`); only
tests switch it on (`holdDoneForUnitTest`), until the owner decides. Off, Done is plain: a cell is Done while its
full measured need is within the tolerance, and nothing marks, keeps or reads a hold. The reason: a held cell writes
no removal, so it keeps its data, and when the engine then turns lean the old rich data pulls the estimate down and
the first fuel goes in later than for a cell whose rich need was written and whose data was halved
(`VeDoneHoldTest.aDoneCellThatTurnsLeanGetsItsFuelNoLaterThanWithoutAHold`: with the hold on, after 150 frames
instead of 44 at the 0.5 % tolerance). Switched on, a cell that was within the tolerance stays Done while it needs
less fuel by less than `VeAutotune.DONE_HOLD` (2) times the tolerance (`VeAutotune.done`), and nothing is written
there; a need for more fuel past the tolerance (the smaller one for a lean reading in a guarded row) ends the mark at
once. The mark lives in the cell's statistics (`VeCellStatistics.doneHeld`) with the trim of the view that set it; a
view with another trim (Apply's trimmed preview) neither takes nor ends it. Clearing the cell, a write to it, a
rescale after a neighbour's write, Reset data, a new tune or another table end it. It lapses once the cell holds
`DONE_HOLD_GROWTH` (2) times the data it was last within the tolerance with: the statistics are cumulative, so
without the lapse a held cell follows a moved need only once its new data outweighs the old. `proposal` itself sets
the mark, so how often the views ask changes it; that and the lean delay are what switching it on has to solve
first. The tooltip of a held cell says that no fuel is taken out while it needs less than twice the tolerance less,
until twice as much data has come in or a cell next to it changes.

**Settling.** `VeAutotuneEngine` does not learn cells outside the default high-load rows (75 kPa) for 12 engine
cycles (at most 1.5 s) after a fuel cut or a load/throttle event, nor while the load moved more than 10 %
(`VeAutotuneEngine.LOAD_SETTLE`) in that window: wall-film tails read lean. The band is wider than the V-twin's MAP
pulsing (about 1 kPa from frame to frame at 40 to 50 kPa on a steady engine), which would otherwise set steady
readings aside. Those high-load rows learn once the point is steady (0.3 s), so a lean cylinder
there gets fuel without that wait.

**Gear shift.** `VeSampleGates` counts a frame as a gear shift (`VeRejectReason.GEAR_SHIFT`) only while
`engineSmIsTorqueReduction` or `isFlatShiftConditionSatisfied` says the ECU reduces torque, plus the usual hold.
The shift-state signals (`alphaShiftState`, `alphaDownShiftState`, `engineSmIsUpshifting`,
`engineSmIsDownshifting`) are not read or requested: some firmware keeps one on after the first shift, which
would stop all learning and switch off the lean warning (`VeLiveGuard`). A real shift is
kept out by the other gates: unsteady RPM, load and throttle, cuts, enrichment and the wall-film wait.
While the tune's warm-up enrichment is on, frames stay out as well where the setting waits for it to end ("Warm-up
wait" below, [tag:ve_wait_for_warm]).

**Firmware tuning detector.** With `isTuningDetectorEnabled`, a write chunk on the settings page that touches
the VE (`onCalibrationWrite`, `isTouchingVe`) restarts a 20 s timer whether or not a byte changes. The stock
`isTouchingVe` covers `veTable` only; it is weak, so a board can cover more. On hd81 a write to either table is
measured to start the 20 s, the front one alone (`ve2Table`) too. The console counts on `veTable` only, which every
firmware covers. While that timer runs (`isTuningVeNow`) the ECU has no TPS/Lua accel enrichment, no STFT,
no LTFT learning and no DFCO, and stored LTFT stays applied. `isTuningNow` is set only inside the closed-loop and DFCO
guards, so with both off in the tune it keeps its last value; the status line reads it only where one of them is on.

**Keep-armed** ([tag:ve_keep_armed], `VeKeepArmed`). Live tuning keeps that suspend for the whole session, as
TunerStudio's tune analysis does with its write every 15 s. Whenever no write that touched the rear table went out for
`KEEP_ARMED_SECONDS` (5 s, a quarter of the ECU's 20 s), `VeLiveWriter.tick` lets it re-send the rear table's first cell with the bytes the
console's copy of the ECU's RAM holds; the first goes out on the first tick after Start. A session write counts as a
touch only where its rear-table bytes differ ([tag:ve_keep_armed_rear_bytes]): Tuning sends only the bytes that
differ, so a write to the front table alone, or a rear change that rounds back to the bytes the cell had, reaches no
rear table and holds no keep-armed write back. Where the board's firmware counts the front table too, such a
write keeps the suspend as well, and the keep-armed write only adds to it. It goes out only on a tick that sends nothing, with nothing in flight,
the engine running, no trim move, check or clear on the link, and the detector on and turning off something the tune
has on (read fresh every tick; where the setting turns off nothing the tune has on, nothing is sent and the texts stay
as they are); while the session writes, also only with no addition due (`richerDue`). A paused session stays armed on
the writer's hold path: nothing of the session can go out there, so fuel that waits keeps no keep-armed write back.
The writer also sends while it pauses because the ECU does not run the VE the session wrote, with the bytes the
console's copy of the RAM holds, compared again on the link as for every keep-armed write; in the pane that happens
only while live data still flows. Where the ECU's RAM VE is neither the working VE nor the VE before the last write,
the pane's live-data handler drops the frames, the engine no longer counts as running and nothing is sent, so the
status line says the corrections are off for now while the evidence lasts and after 20 s that live tuning has not
reached the ECU (a hand edit of the rear table restarts the ECU's 20 s
by itself). Where the pane itself holds the link (apply sequence, trim check, trim clear), or has no fresh live data
that shows the engine running, keep-armed gives way; if that lasts past the 20 s, the status line says so (below). A
real write drops one still waiting for the link; no pace or queue of the writer moves. "Still wanted" belongs to one
request: one given up after 20 s without an answer, or replaced by a real write, is not sent when it gets the link
late. `LiveEcu.keepArmed` sends it once on the link's thread through `executeCommand`, as the trim cell clear does,
with an answer time of `ANSWER_MILLIS` (500 ms) instead of the link's 10 s, and only when the RAM copy holds those
bytes then. The link drops pending bytes only before it sends a request, so a late answer would be read as the next
request's answer: without an answer in that time, `LiveEcu.inStep` puts the link back in step before it is free
([tag:ve_keep_armed_in_step]). It sends one page read of the same cell (`TS_READ_COMMAND`, read-only, whose answer is
longer than any chunk write's; the CRC check is not used because the firmware runs its configuration wizard on it,
which can change `wizardPanelToShow`) and reads answers until the read's own answer came or `IN_STEP_MILLIS` (1.5 s)
are up. The first one-byte answer before it is the write's late answer, as the ECU answers in order (a later one is
the read's own error): OK counts as taken (from when it was sent), an error as refused; once the read's answer is in,
nothing older is on its way. A keep-armed
answer of other than one byte is a stale answer to something else and gets the same read. A closed stream ends the
wait at once, and a send or read that fails closes the stream, as `BinaryProtocol.doExecute` does for the console's
own requests: a link whose send failed is not in step, and a closed one reconnects. Time up without the read's
answer, the link is stalled, as after any request of the console that runs out of its time: a one-byte answer read
meanwhile stands, else the try counts as not taken, and an answer that comes later stays on the link. So the worst
extra wait of an addition is the rest of one chunk request on the wire; where the answer is lost on a healthy link,
0.5 s plus one round trip; an answer that comes broken or split over the time-up, or a read the ECU answers with an
error, holds the link up to 2.0 s, and so does a stalled link, a stall a real write could not pass either.
`VeKeepArmedLinkTest` pins these on its serial-link fake with room for a busy machine (`SLACK_MILLIS`, 1 s). For a
lost answer it measures from the fake ECU's own moments: the read goes out no sooner than the answer time after the
write and at most 1.5 s after it, and the link is free within 1 s after the read's answer came. A stalled link is held
at least 1.9 s and at most 3.0 s, and a stream that closes while the read waits frees the link within 0.75 s of the
close; each limit stays below the next longer wait of the product (2 s, then the link's usual 10 s). Its tests of
late, broken and stale answers let the fake ECU answer when it gets the next request, not at a fixed time, so their
outcome does not depend on the machine's speed; the stall, close and lost-answer limits are wall-clock times and keep
that room. All of it stays far inside the writer's 10 s for the ECU to take a change. It does not use `writeInBlocks`, which would advance the RAM copy and set
`mainPageBurnPending`. The write goes to the settings page (page 0), so only a rear table there is kept armed
(`VeKeepArmed.of`). The firmware's `needBurn` comes from burn requests only and its storage invalidation runs only
when bytes differ, so the write leaves both alone; it still runs the board's `ConfigOverrides`, as every chunk write
does. It is no edit, upload, undo step, session count or Burn reason. A try the ECU did not take is tried again 1 s
after the tick that handles its answer. After twenty tries in a row without an answer the next try waits
`BACK_OFF_SECONDS` (10 s, which does not follow `KEEP_ARMED_SECONDS`) instead ([tag:ve_keep_armed_backs_off]); any
answer of the ECU starts the count anew: a keep-armed write it answered, taken or refused, and a session write its RAM
was seen to hold (`VeKeepArmed.took`). A try that sent nothing neither counts nor starts it anew, and an error of the
link counts as no answer. The rule is a count and nothing else, so it cannot shorten a suspend that a taken write
still holds: twenty tries after any answer take about half a minute, more than the 20 s that answer holds, and an ECU
that answers now and then never reaches it. Real uploads go first, so a keep-armed write can wait behind front-only
uploads; the 5 s leave room for about three lost answers in a row around them. On `VeLiveDyno`, with three in ten
keep-armed answers lost the suspend never lapses, on a hold and on pulls without a fuel cut with 3 s uploads (22
draws of which answers are lost, among them the five in a hundred that lapse with a 10 s interval), and it holds as
early after Start as without a back-off; an upload waits at most 0.42 s behind a keep-armed write there. With every
answer taken a 200 s hold gets about 40 writes, about 0.4 % of the link; with none answered there are about 35 tries
in 200 s on a hold, which hold the link about 9 % of the time instead of a third. On a ride the session writes the
ECU takes start the count anew, so with no keep-armed answer the tries hold up to about a fifth of the link; uploads
still wait at most 0.42 s behind one. Stop, Restore, a lost link, manual write mode and the session's end stop it. A
remote-support session sends none, and its texts promise nothing (`keepsArmed` is false there): it is offered no live
tuning, and its Details line says what the setting does after every change (`VeLiveWindow.CORRECTIONS_PAUSED`). Every
other session with the setting on keeps the suspend armed, as every rusEFI INI has `veTable` on the settings page, so
the text of **What Start does** and the status line have no other sentence for the setting. With the detector on the averaged idle
hold stays off. A kept session clears no old trims (`VeTrimClear.Facts.on` is false there): its closed loop corrects
only while the suspend has lapsed, and then the ECU learns trims again, so a clear planned from a read could take fuel
out of a trim that grew meanwhile. The text of **What Start does** for a kept session leaves the clear's sentence out, and Details
says that old trims are not cleared during the session. The clear's own line in Details gives the true reason when it
never runs: after the setting off and the reasons that hold for good (missing channels, no trims added, firmware
without trims, VE override, a remote session), a tune with closed loop off says so (`VeLiveWindow.CLEAR_OFF_NO_CLOSED_LOOP`,
whatever the detector: the clear needs the ECU's closed loop correcting on every frame it looks at, which the ECU never
reports with closed loop off; an INI that does not report the setting does not give this line), and a tune with closed loop on whose sessions keep the suspend armed (`keepsArmed`, also
before Start) says that the setting keeps closed loop off from Start to Stop (`VeLiveWindow.CLEAR_OFF_KEPT`). Where
the line says the clear is off in one of these ways, Details lists no cuts it would wait for.

The texts name only what the tune has on (`VeLiveWindow.Suspended`): accel enrichment where the ECU suspends the
tune's mode (`aeSuspended`), closed loop where `fuelClosedLoopCorrectionEnabled` is on, trim learning where
`ltft_enabled` is on as well, the overrun fuel cut where `coastingFuelCutEnabled` is on; a setting the INI lacks
counts as off. Where nothing of these is on, **What Start does** and Details say so in one sentence (`NOTHING_KEPT_OFF`)
and the status line and the after-Stop line say nothing. With closed loop off, Details keeps its line that closed loop
is off in the tune. The status line says they stay off only with evidence (`VeAutotunePane.keptOffLine`): a write that
touched the rear table and that the ECU took within the last `SUSPEND_SECONDS` (`VeKeepArmed.tookAt`: a session write
whose rear-table bytes the ECU's RAM was seen to hold, counted from when it went out, or a keep-armed write the ECU
answered), or the ECU's own `isTuningNow` where it reports it (subscribed where the INI declares it). Without that evidence, it says that live tuning has not
reached the ECU's rear VE table for N s (or since Start, counted from Start, once 3 s have passed) and that they may
be back on: after keep-armed writes that all fail, or the pane's own long link work. While nothing can be sent
([tag:ve_keep_armed_after_stop]), because the link is lost, no fresh live data shows the engine running or stopped
(as in the pause for a RAM VE that differs, whose frames the pane drops), or fresh live data shows the engine stopped, the suspend
ends about 20 s after the last write whatever Stop does, so the line promises nothing about Stop: with evidence it
says they are off for now (`VeLiveWindow.offForNow`); without, a lost link or missing live data gets the "has not reached" sentence and
a stopped engine, to which nothing is sent on purpose, gets none. Running again, the normal sentence is back. Where the
ECU reports `isTuningNow` and says it does not suspend 3 to 20 s after a write it took, the status line says so. After
Stop it says they come back within about 20 s (the ECU's 20 s run from the last write, so 10 to 20 s after Stop) only
where the ECU took a rear-table write within the 20 s before Stop (`VeKeepArmed.endedAt`), and not after a session
that an ECU restart ended. After a Restore whose upload changed bytes of the rear table it names the Restore instead
(`VeLiveWindow.comeBackAfterRestore`): that write starts the ECU's 20 s anew.

The ECU learns no trims while the suspend holds, so a session that keeps it counts the ECU as one that does not learn
([tag:ve_keep_armed_learns_no_trims], `VeKeepArmed.learnsTrims`): the trim reads and the session's learns flag take
the not-learning path, and the trim clear stays off. Where the tune itself lets the ECU learn
(`VeKeepArmed.learnsAfterStop`, set on `VeLiveSession.learnsAfterStop`), the trims come back after Stop, but slowly:
the firmware's defaults (`default_fuel.cpp`) give the short-term trim at most 5 % with a 30 s time constant and the
long-term trim 300 s at cruise, 3000 s at idle, 30 s at power and 1500 s on overrun, and only while the engine runs in
closed loop in those cells. The text of **What Start does** (`VeLiveWindow.TRIMS_KEPT`) therefore says that live tuning takes out at
most 5 % more (2 % at high load) where a trim already takes fuel out, that those cells can run up to that much lean until the ECU's
closed loop and trims have caught up after Stop, which can take a few minutes of riding there, and that where a trim
adds fuel those cells run rich by that trim until the ECU has taken it back, which above the short-term trim limit
(5 % by default) takes longer: at idle, with the default trim settings, up to an hour. The factor counts no trim ([tag:ve_trim_floor]), so a VE brought to the measured value leaves such a
trim on top, and the long-term trim learns toward the short-term trim's value (`long_term_fuel_trim.cpp`), so above
the short-term trim's limit its slow time constants are the only way it goes. While the suspend holds, the firmware's
short-term trim returns 1.0 and leaves each region's value as it was when the suspend began
(`ShortTermFuelTrim::getCorrection` in `closed_loop_fuel.cpp`); when the suspend ends after Stop, that old value
applies at once to every cell of its region and then corrects with its 30 s time constant within the tune's limits (5 %
each way by default), but only while its learning gates are open (AFR in range, no cut, no recent accel), while the
session measured and wrote every cell with no short-term trim applied. Where closed loop is among what a session keeps
off, **What Start does** and Details say so after the gentle-throttle sentence (`VeLiveWindow.STFT_AFTER_STOP`: the old
value, usually a minute or two to correct, at most the tune's short-term trim limit); with closed loop off in the tune
that text does not show. A cell held by such a trim shows "Trim -8 % holds it - move
on" with the tooltip "The ECU gives no trim back until after Stop." (cells the firmware never learns keep "Move
trims"). This is the owner's decision "one step ahead": the trim floor lets the VE go one leaner step ahead of a trim
that takes fuel out, and where the ECU cannot give the trim back, as in a kept session until after Stop, the cell's
base fuel stays up to that step short; `VeKeepArmedTrimsTest` measures a hold on a cell 8 % rich with trims of -8 %
179 of 180 s more than 4 % lean in a kept session (0.7 s with the detector off, 43 s with the detector on and no
keep-armed), and in a ride every second the engine spends at such a cell (36 to 38 s). `VeLiveDyno` gives trims back
within seconds, far faster than the firmware, so its recovery after Stop says nothing about the real one. With closed
loop off in the tune the written VE is the same as for a session that is told what the tune lets the ECU learn.

**LTFT storage (firmware).** The reset command (`cmd_ltft_reset`) clears both banks' trims in RAM only. LTFT is
stored only on SD or MFS, never in internal flash; `ltftwrite` only queues the save, and the SD card takes it only
in ECU mode (USB unplugged, or `alwaysWriteSdCard`), so the console cannot confirm a save. LTFT learning also saves
on its own every 1000 hits, so cleared trims can reach storage before the VE that holds them is burned. When the
stored trims are not loaded 5 s after engine start the ECU sets `ltftLoadError` and runs without them, but the
queued read still lands when the storage is free. The 5 s count from an engine start that has not happened yet, so
nearly every power-up with an SD card sets the flag, and the read lands a little later (or after USB is unplugged).
The flag is never cleared, so it says nothing about the load. `VeLtftTrims.Proof` takes the trims as loaded on a
connection once a read shows a trim that is not zero with no hit counted, or once the engine has run there: 2 s at 600
RPM or more with no gap over 1.5 s, or a hit counted ([tag:ve_trim_load]). A flash chip serves the one queued read
within a second of ignition on, so nothing lands later. A board that keeps its trims on the SD card alone while USB
holds the card is not covered, by decision. A pending load, an uptime (`seconds`) that goes down or a restart the pane
notices ends it. When the engine has run the pane reads the trims once more and repeats an owed-move check that was
asked before. Until then, with the flag set and no landed trims seen, no live read goes out and no fuel is taken out
(under a VE override nothing waits, as no read counts there); adding fuel never waits. After a restart (a
pending load, or an uptime that goes down) the pane reads the trims once more as soon as the load is no longer
pending; live tuning, Start, Apply and the check of an owed move come first. After a load that timed out that read
shows in the views but proves nothing until the engine has run. Trims of an earlier connection
or from before a restart on the same link (`trimsHere`) prove nothing. An ECU without an SD card counts as loaded in
`VeLtftTrims.load`, but before the run Start finishes no move there either, and Move trims and Apply ask
(`trimLoadToWrite`). Only frames of the present link say anything about its load; until the first one no trims are read
and none count (`loadNotReported`). While an owed move is checked in a session, only taking fuel out waits; the check
judges the VE the ECU held when it first asked for the trims on the connection (`debtVe`), as the session may add fuel
meanwhile: also when it asks again and after Stop, until it has a result. An edit that is not live tuning's own write
drops that VE. A failed check asks again on the same connection, at most every 10 s, or once the ECU has loaded its
trims when it failed for that.

**Moving trims into the VE.** Clearing trims changes every cell's fuel, so Apply and the tuner's own Move trims button
first move every cell's trim into the VE (VE x (1 + trim), also locked and held cells, and the cells of a table left
unticked in the Apply window) and limit the data change relative to that fuel. Live Start never moves trims; it only finishes a move the record says is owed. Move
trims is enabled while the ECU is connected with the working tune, the engine is stopped, the last read shows trims
that are not zero and live tuning does not run; the trims are read again whenever the engine stops after it ran. The
button shows only when the INI has the trims and the reset command, the tune counts them and the last read has some,
and never while live tuning runs; Restore starting VE shows only once a session ran. The left button row wraps
(`WrapLayout`), so at 150 % on 1280 x 720 a button takes a second line only when it can be used. A move done after a
session opens its window with when to use it and a bold line that the trims left after live tuning are mostly
enrichment the ECU takes out. A move without collected data says once that the trims are in the VE and cleared, adds
the cells left out, and leaves the Burn to the not-burned line. Its tooltip says when to use it: before live tuning
for trims learned on the road, not after it, when the trims left are mostly the ECU taking out hot-air or warm-up
enrichment. [tag:ve_trim_left_out] By default a negative trim of 10 % or more, or at the ECU's remove limit
(`ltft_maxRemove`, at most the firmware's 25 %), in a high-load row is not folded: the cell keeps at least its old VE
(in `VeTrimMove` terms its target is the old VE, also when ride data asks for less) and its trim is cleared with the
rest, so it runs richer; such a cell is no applied change and counts in no range. The move window and the Apply window
say how many such cells there are, where (load rows and RPM range), the largest trim with its cell and the fuel each
gains from its written value, and one tick folds them too; the trims paragraph then reads "the fuel stays as it is,
except the cells left out below". Positive trims and large negative ones below high load are always folded. Every stop
of the move still gives no cell less fuel than before it. The move is refused in a remote-support session (the reset
is blocked there), when `veOverrideMode` makes the VE load differ from the fueling load the trims are learned on, in
manual write mode, and unless fresh live data shows RPM 0 with the ECU powered: with the engine stopped no fuel is
burned and nothing is learned while it runs. The move's engine check (`VeEngineWatch`) follows every live poll; the
tables' own feed pauses while ECU RAM takes a write and while the tab is hidden outside live tuning, which is no running engine.
`VeTrimMove.next` ([tag:ve_trim_move]) is the one pure decision; it takes the link, engine stopped, automatic writes,
steps and the 20 s deadline, what ECU RAM holds (old, in-between, target, a mix, other, or still sending) and the
trims read (moved, cleared, other, or not proven loaded) and answers write in-between, clear, write target, done,
wait, or one STOP. `VeApplySequence` only executes it and asks again after every answer and tick. The move clears
once: a read right after its clear that still shows the moved trims stops it (the reset does not work, and pressing
again would only repeat it). The in-between VE is per cell the larger of old and target, so with the trims it never
gives less fuel than before and without them never less than the target, also between cells and while an upload has
landed only some cells, since VE and trims interpolate with the same non-negative weights. With the trims cleared, any
VE but the in-between one and the target goes to the in-between one first for the same reason. A STOP is final and its
text says which VE runs, whether the trims count, what that does to fuel (for a mix, by the cells it can hold), and
one thing to do; pressing Move trims, Start or Apply again with the engine stopped is the only way on. No status line
or checklist item asks to stop the engine for the trims, and "Trims moved. Start the engine." shows only while live
tuning waits for the engine after Start finished an owed move. A stop without fresh live data may be the ignition
switched off, so trims the move had cleared count as unknown then; a stop after the clear says that a key cycle brings
back the burned VE without what the move wrote, and the trims the flash holds: the ones from before unless the ECU
saved the cleared ones meanwhile. A plan without trims is written and confirmed (after 10 s without the upload the
line says to check it); afterwards the Apply line says when an Undo brought most changed cells back, and a Redo
(burned, when the Burn was of that VE).

**Move record and owed saves.** One bounded `VeTrimDebt` record (preference child node `ltft_debt`: signature, VE
layout, trim-free, in-between and target VE, the moved trims, a moving flag, SHA-256 digests of at most 8 VEs burned
since) survives a console restart. While the flag is set, Start and Apply finish the recorded move when the trims read
are the moved ones or strictly cleared (UNFINISHED), asking first when the VE tables were changed outside; other trims
lead to a fresh plan from the VE and trims now, whose record replaces it once stored; a new move that stops before its
first write or clear puts the record it replaced back, so what that record knows (burned VEs, carried trims) still
counts. The burn advice follows the record: wait while the move runs, finish it first while it is unfinished, burn
before switching off while the working VE holds moved trims whose clear is not saved. A new move replaces the record;
when it starts from a VE that contains the earlier move's trims, the flash may still hold those (their clear is saved
only once the card is free), so the record carries them over, with the sets the earlier record carries (newest first,
at most three), and clears them when they come back on a burned VE that contains its own trims; on any other VE (the
trim-free one of the record included, and a move made with those trims back on it) the check says UNKNOWN; a new move
from the same trim-free VE (the earlier one stopped before a write) carries only the earlier record's sets, and a
check that finds the trims belonging to the VE keeps a record that carries some. A VE comes from the moved (or
in-between) one when, in more than half of the cells the move changed, its value is nearer the moved value than the
trim-free one and within twice the move of it (cells decoded unsigned little endian; the trims have the VE tables'
shape); the in-between VE counts only when some cell goes up (otherwise it is the trim-free VE). The record also keeps
the newest VE that VE Autotune itself wrote on top of a VE that holds the trims (`VeTrimDebt.wrote`: live tuning's
confirmed writes, an Apply without trims, Restore of the starting VE; never the trim-free VE, never while a move runs,
not in a new record): that VE holds them however far it is from the move, and so does a VE that comes from it by the
same per-cell rule, so a few hand edits on top keep it. The pane keeps it in memory at each live write and saves the
record at Stop, Burn and the end of an Apply, not on every write. An older VE of the chain or another tune does not
hold the trims unless it fuels like the moved or written VE in most moved cells (a written VE far from the trim-free
one widens that window: a tune a few percent richer than the trim-free VE can count, and its Burn then sends the
save), nor does a VE that hand edits moved from the move or the written VE by the rule's margins (most cells more than
twice the move away or back past the midpoint); a console that ends without closing its window (a crash) between a live write and Stop or Burn falls back to
that rule for the VE written last. Any VE burned that does not hold the trims replaces the remembered ones (the flash
holds one VE). Returned trims are recognised by exact values (`VeTrimMove.stored`, the same rule for the carried
trims). The firmware keeps the trims as float32 and saves and loads them bit for bit, every 1000 learning hits, not at
power-off, and none while USB holds the SD card: a key cycle loads the moved trims or an older save of them, in which
every cell not learned since holds exactly its moved value. Its LTFT integrates toward the STFT value while the fuel
is STFT x LTFT, so a trim settles at about half of the correction needed; trims learned on the VE that took the moved
ones settle at about half of those or more, so closeness says nothing. Cells tell when their moved trim is unique and
not on a 0.1 % step (zero, the maxAdd/maxRemove clamps, typed values); at least three of them (all, when fewer tell)
must hold their moved trim within 1e-6. A learned trim lands within 1e-6 of a given value with a chance well below
1e-3, so three cells give below 1e-9 per check, while records with one or two telling cells match on those alone (up
to about 1e-3 or 1e-6 per check). Trims that no cell proves (every telling cell learned again, or only clamped, zero
or shared values) are not recognised: NOT_BACK, whose text says they cannot be recognised; if they are the old ones on
a VE that contains them they count twice, so with fewer than three telling cells and trims above 1 % the text says to
check them in Tuning. A burned VE counts as containing the trims only when no cell the in-between VE raises holds its
trim-free value: an upload that landed in part and was burned keeps its returned trims for Start to finish, never
cleared at any RPM. The written VE itself is exempt: it landed whole, and such a cell holds the value VE Autotune
chose with the trims cleared. After the move, cleared trims on the trim-free VE (an Undo, or a key cycle after the ECU
saved the cleared trims before a Burn) are LOST while every trim is within 1 %: the status line says so and Start or
Apply writes the target again. Trims learned above that on the trim-free VE are OTHER to the move, so the check gives
NOT_BACK and Start or Apply makes a fresh plan that keeps the present fuel. `VeTrimDebtCheck` runs on every connection
while no move runs: old trims on a burned VE that contains them are cleared at any RPM and saved, also while the move
did not finish; old trims on the trim-free VE are left alone. The reset clears every cell of both banks, so trims
learned since in other cells are cleared and saved as zero too, and the text says so. A Burn of a VE that holds the
trims sends `ltftwrite` only after the trims were cleared on that connection and while no load of the stored trims may
still land ([tag:ve_trim_load]: the firmware serves a queued load before a queued save); it saves whatever the RAM
holds then, trims learned on the new VE included, over the moved ones.

**Live tuning.** The ECU's learned trims stay in the ECU and are counted: F already holds (1 + applied trim), so the
new VE is VE x F (the need is F - 1, no trim divides it) and the session limits count on the VE at Start. Start moves
and clears nothing and never asks for the engine to stop because of trims. Adding fuel never waits for anything about
trims. [tag:ve_trim_floor] A leaner write keeps VE x (1 + T) x C at least F x old VE x (1 - x) (`VeTrimFloor`): T is
the cell's RAM trim from a read asked for strictly after the write became due (a read of the same tick may predate the
frames that made it due) and answered within 1.25 s of its request (`TRIM_DECIDE_SECONDS`); C is the smaller of IAT x
CLT now and at the cell's newest point; x is the row's leaner step limit, at most the floor's own step of 5 % (2 % in
high-load rows, `VeTrimFloor.STEP_AHEAD` and `STEP_AHEAD_HIGH_LOAD`, `VeLiveSession.allowance`). With the default
limits of 50 % the floor's own step is the one that counts, and a user step below it makes the floor stricter
(`VeTunerStudioLimitsTest`); the floor is rounded up to the table's grid. The
read's age is enforced when the write is decided: the remaining 0.25 s of the brief's 1.5 s is a budget for Tuning's
100 ms upload debounce, and the time the upload then waits on the link is not measured. A floor at or above the old VE
writes nothing, one between the wanted and the old VE is written instead. The arithmetic alone decides (no shortcut
for a positive trim); a NaN or infinite wanted or old VE means no leaner write. Because C enters the floor also
without any trim, a tune whose temperature correction is below 1 - x (for example 0.90 with a 5 % step) holds a cell
that the data wants leaner at about (1 - x) / C x its true VE; the cell then says it is held by the correction. A late
answer counts as no read, and the unread time counts from the last usable one. The pane reads the trims when a leaner
write waits for them, every 5 s while the ECU learns, and after a reconnect, each at most every 0.5 s (a read without
answer for 3 s is given up); a read while the stored trims load counts as failed, and while the live data says they
load every earlier read stops counting. The trim read and the VE upload share the link: a read is asked for only after
the tick's writes, and never while a write is on its way or a richer write is due; a read already on the link reads in
pieces of the INI's blocking factor and stops before the next piece once an upload waits (`VeLtftTrims.readGivingWay`,
`VeAutotunePane.liveUploadWaits`), answering `GAVE_WAY`, which is neither a read nor a failure. So an upload that adds
fuel waits for at most one piece on the link, as it waits for any request on it (the live-data poll included). A
reconnect makes every earlier read stop counting, so leaner writes wait for a read on the new link; the reconnect read
compares the trims with the last read: other trims stop the session's removals with the reason (fuel is still added
and the session goes on), and a session that Start began over an owed move ends on them. No trim state pauses a richer
write. When the trims do not fit a table (shape or bank), no read counts for it (`TrimHold.MISMATCH`), nothing is
taken out, the cell says the trims do not match its cells and the live line says why. When `veOverrideMode` gives the
VE another load than the fueling load the trims are learned on ([tag:ve_trim_other_load],
`VeLiveSession.trimsOnOtherLoad`), a trim cell is another operating point, so no read counts and none is waited for or
asked by a leaner write (the Start read, the reads while the ECU learns and the reconnect check still go out). The trim
table's shape is not checked there, as it is not used. The session knows the other load from the tune at Start, so a
Start read that fails changes nothing of it. The trim
that counts for a cell is the most negative one the ECU applied (`ltftCorrecting` and `ltftCorrection1/2`) to the
clean points in the cell's data now (`VeAutotune.floorAppliedTrim`, every corner cell a point spreads to; it starts
again where the cell's data does); the floor then cuts or holds as with a read, and whether the ECU gives it back is
the table's learning or the after-Stop rule, never Move trims, which refuses a VE override; with learning on a held
cell says "The VE follows if the ECU gives it back." (`VeTableCells.TRIM_FOLLOWS_OTHER_LOAD`), as the trim's own cell
is on another load and the ECU does not learn everywhere. Where that trim is unknown the cell takes no fuel out
(`TrimHold.MISMATCH`): a point whose applied trim is not reported makes the cell's record unknown until the cell's data
starts again, and an INI that does not report it leaves every record unknown. No trims sentence shows in the live line
while fuel is taken out this way, and only
when the INI does not report it does the live line say `TRIMS_OTHER_LOAD`; **What Start does** then says live tuning only
adds fuel. Start, the ticks and the reads' times all come from the
pane's one clock (`VeAutotunePane.liveClock`). Without a fresh good read a table takes no fuel out, and after 3 s the
live line, first in its box, says so, naming the table when not all are affected: "Trims not read for N s (the ECU did
not answer in time): fuel is only added, none taken out." when the newest read failed or came late, "Trims not read
for N s while fuel is added: none is taken out until they are." when reads were put off for uploads. A cell the floor
holds or cuts is Limited with the reason, not Done or Collecting. With a trim: "Held: the ECU's trim already takes 8 %
out here. The VE follows as the ECU gives it back." where the ECU relearns (`VeLiveSession.ecuRelearns`: learning on,
not the top load row or top RPM column, whose upper half the firmware never learns, and not an overrun row below 30
kPa), otherwise that the VE stays up to 5 % ahead of the trim (2 % at high load) until the trims are moved with the engine stopped, or under a VE
override that the trims cannot be moved into the VE (`VeTableCells.TRIM_STAYS_OTHER_LOAD`). Without a trim the
tune's temperature corrections hold it, and it says so. The target box says "Trim -8 % holds it - move on" where the
ECU relearns or under a VE override, "Trim -12 % holds it - Move trims" where it does not, "Held by correction - move on", "Trims not read -
fuel only added" or "Trims do not fit - fuel only added", and the session line counts the two holds apart; a status
too wide for the box takes a font 0.8 times the size before it is cut with "...". The table's Limited mark stays under
the tracer on the cell the engine is in; the box carries the trim instead. The trims paragraph of **What Start does** comes
second: the trims stay and are counted (`VeLiveWindow.TRIMS_STAY`), how held
cells follow (by learning state, "on closed throttle (engine braking)" for overrun), and before the first session
since the console opened "If these trims were learned on the road and not on this dyno: stop the engine and use
Move trims before you press Start.", after one "Leave the trims learned during live tuning where they are: live tuning counts
them." A Start whose read failed or came while the stored trims load says that only fuel is added until they are read
(`TRIMS_UNREAD`). Under a VE override (`VeLiveWindow.TrimLoad`) no trims paragraph advises Move trims: the road
sentence says the trims cannot be moved into the VE and that live tuning counts the trim the ECU applies at each
reading (`TRIMS_ROAD_OTHER_LOAD`), the follow sentence names no table row or column, a failed read is not needed
(`TRIMS_UNREAD_OTHER_LOAD`), and an INI that does not report the applied trim gets `TRIMS_OTHER_LOAD_UNCOUNTED` alone
(only fuel is added); the paragraph that the ECU keeps learning trims shows only when no trims paragraph does. **What
Start does**, the closed-loop line of Details and the notes describe the tune's "Suspend corrections after VE edits"
(`isTuningDetectorEnabled`) as it is; no setting is changed. Off, closed loop keeps correcting and live tuning counts
its corrections, and the text recommends switching it on for dyno tuning before Start (`VeLiveWindow.CLOSED_LOOP_ON`; the change ends a
running session); on, the ECU keeps what the tune has on of accel enrichment (where
the mode is one it suspends), closed loop, trim learning and the overrun fuel cut off from Start until about 20 s after
Stop (`VeLiveWindow.keptOff`, [tag:ve_keep_armed]). Start that owes no
move goes live also while the stored trims still load or the read failed; Start asks nothing about the load
([tag:ve_trim_load]). An ECU restart ends the session (the ECU runs its burned VE and stored trims again). While unburned, the
tooltip of the not-burned line and Details say what switching the ignition off before Burn does: it undoes N changed cells,
counted against the burned VE (not the VE at Start), up to y % less fuel where fuel was added. That VE is the one read
when the console connected unless a Burn was seen on this connection; then the sentence says "the N cells changed
since the console connected ..., and any older change that was never burned", since a console started again on an ECU
with unburned changes cannot know them. After a move that sentence says that a key cycle before the Burn brings
back the old VE at N cells and, where the ECU already saved the cleared trims, up to y % less fuel. Restore starting
VE writes VE only. When the restored VE gives at least one cell less VE than the ECU runs now, it asks Restore or
Cancel unless fresh live data shows the engine stopped, saying how many cells and the largest cut, and whether the
engine is running or live data does not show it stopped (`VeLiveWindow.restoreQuestion`,
`VeAutotunePane.restoreConfirm`); it works the cut out again after the answer and writes nothing when the session went
or the cut grew. It restores at once only with the engine shown stopped or when no cell gets less VE. Restore after
an explicit Move trims writes the VE at Start, which already holds the moved trims, so it does not bring the trims
back. The whole session is one undo step in Tuning. Live tuning never pauses or slows
for a lean reading, least of all at high load: `VeLiveGuard` only warns (from the lower of the high-load setting and
75 kPa) while fuel keeps being added. A wideband that does not read (not valid, no lambda, or in its 1 s readiness wait)
only makes its cylinder wait: nothing is learned from it, no lean line counts it, and while the engine runs at or above
the running RPM (600) its card says "waiting: wideband not ready" on every frame, over any other passing reason but a
gap in the live data (below that RPM, cranking included, the RPM reason shows as with a stopped engine), while the other
cylinder is tuned and keep-armed goes on; its table is learned and written again in the same session once the wideband
reads. On an ECU that heats the widebands only while the engine runs ("Force O2 sensor heating" off) that
wait follows every engine start. After a confirmed write
`VeCellStatistics.veChanged` rescales the data around a changed cell by the fuel change at the corners its points
saw, so pull edges keep their evidence; a changed cell keeps `KEEP_SHARE` (half) of the weight of its rescaled points,
so its next correction comes sooner. Two corrections of a cell are spaced by the decisions' pace (`VeLiveWriter.tick`:
the decisions go out at most every `WRITE_INTERVAL`), not only by the table's settle after the cell's own write. A changed cell whose data rest on an edge ([tag:ve_range_edge]) keeps none, in the
clean and in the lean-only statistics: an edge reading says only "at least this far off", and rescaled to the new fuel
it would read as exact and call a far-off cell right. Its next correction comes from its readings since the write.
The cells next to it keep their rescaled data, edge readings included. Done there counts only the data taken after the write
([tag:ve_done_measured]); until enough has come in the cell shows that it is being checked. The AFR error view, the
Data view and the cell's numbers show a written cell's readings since its last change only: its error is blank, and
the tooltip says "just changed, being measured again", until they reach `VeAutotune.MIN_WEIGHT`, and its seconds of
steady data are theirs (`VeAutotune.secondsSinceChange`, `measuredAgain`, `measuredSinceWritePercent`; display only, but for
[tag:ve_removal_waits_for_since_write] below).
Those seconds are real time: each reading counts its whole duration in every cell it feeds, however close to the cell
it ran (`VeCellStatistics.Summary.time`), so 10 s held between breakpoints show 10.0 s in each of the four cells; the
learning weights and the table's total in Details stay corner-weighted. The numbers and the Data view's tooltip say
"since its last change" for a cell changed since the tune was loaded (`VeAutotune.everChanged`,
`VeTableCells.SINCE_CHANGE`), and the cell box's tooltip says that its data share counts all of the cell's data
(`VeCellTarget.ALL_DATA`). In the Data view a cell whose data the tab cleared shows "0.0" until new readings come
(`VeAutotune.dataCleared`): after a live write to it, after Apply to ECU or a move of the trims (the cells written and
those that held data, `VeAutotune.clearedByRereading`), after a hand edit in it, and after a hand edit beside it where
it held data. A blank cell holds no steady data and has had none cleared since the tab last read its tables. Every cell
is blank again, also one that ran or was tuned before, once the tab dropped all data and read the tables anew: with a
"Collected data cleared" line (a connect to an ECU with another tune, a tune load that ends live tuning or changes a
setting the data depends on) and after "Reset data". A tune load that changes only VE while no session is live counts as
a hand edit: only the changed cells and the cells beside them that held data are cleared.
At high load, where a lean cell runs the engine lean, a written cell weighs two additions: from all of its data and
from its data since the write alone. It offers the larger, and live tuning writes it as soon as either is due by its
own weight; that timing goes by the clean proposals (`VeAutotune.otherAddition`), so flagged readings never make a
cell due sooner ([tag:ve_kept_data_never_holds_fuel]). Taking fuel out, Done and every row below high load go by all of
the data, with one exception ([tag:ve_removal_waits_for_since_write]): in a warning row a removal from a cell that
keeps data from before its last write (`VeCellStatistics.keepsWrittenData`) is due only once the cell's own readings
since that write read rich (`VeAutotune.measuredSinceWritePercent` below 0, which needs `MIN_WEIGHT` of them), judged
against at most the VE alone (`Math.min(trim, 0)`): a positive trim learned after those readings never makes them read
rich, so Apply holds what live tuning (trim 0) holds. Where
the readings do not answer the fuel (a lean reading that stays lean whatever is added), the kept half, rescaled by an
addition, reads rich while the readings since the write still say lean, and would take the fuel back out. While a
removal waits for this the cell box shows "Changed · checking" or "Measured ... · more data first", the status
"Collecting", and the tooltip "Checking: the fuel here was just changed, and the data it kept asks for about N % less;
at high load fuel comes out only once readings taken since the change read rich themselves", with what those readings
measure so far (`VeLiveSession.shownProposal`, `VeCellProposal.checkingSinceWrite`); the decisions use the proposal
itself. The stopped view after Stop (also where the stopped session took no more fuel out of the table), a pane with
data and no session, and Apply follow the same rule (`VeAutotune.waitsForReadingsSinceWrite`, which `VeLiveSession`
calls too): such a cell shows as above, the "Now:" line counts it under checking, and the Apply plan makes no data
change there, as in a cell still collecting (`VeAutotune.heldForReadingsSinceWrite`). Apply is offered only where its
plan holds a change (`VeAutotune.ready`): where every change waits, Apply says "No cell has enough data to change
yet. Go on with the preview."
Below the warning rows nothing changes. Its cost: a truly rich written cell whose readings since the write
sit at the edge of the band can stay about 2 % rich (`VeKeptDataRemovalTest`). Restore starting VE leaves the cells it restores no data at all, so the data of the corrections it undoes
cannot write them back at the next Start; the cells next to them keep theirs, rescaled to the restored fuel
([tag:ve_restore_drops_data]). A Restore while a write is in flight drops that write: the writer keeps the values the
dropped write would have set (`VeLiveWriter.dropped`) and hands them to `VeLiveSession.restored`, so its cells also
lose their data (`VeAutotune.reloadVe` with the dropped image), although the RAM never held their new VE. A Restore
whose upload the ECU does not take within `VeLiveWriter.CONFIRM_SECONDS` stops live tuning and is still the undo: the
tables follow the VE Restore put in the tune, and its cells and the dropped write's lose their data
(`VeLiveWriter.abort`). Until Tuning's upload brings that VE to the ECU, the points report another VE than the tables
hold and are not learned (`VeRejectReason.ECU_VE_MISMATCH`). A remote-support session prevents live writing. A change
made in Tuning ends live tuning only where the session's cells no longer mean what they meant at Start
(`VeAutotunePane.tuneChanged`): a `KEEP` setting or a byte no setting uses keeps the session and its data; another
setting clears the data and the session goes on (`carryLive`: the tables are read again, `VeLiveSession.retable` keeps
the VE at Start, limits, Change %, Restore, counts, the trims read and the keep-armed cadence, and collecting stays
on, and the newest frame and the engine's frame history carry over, so the cards and the fuel at high load go on without
a settle wait); VE cells edited by hand or by Undo lose their data with their neighbours, the writer takes the edited VE
as what the ECU is to hold (`VeLiveWriter.tookEdit`, also with a write in flight, where only the cells that differ from
what the writer expected count as the operator's), and each edited cell starts from the operator's value
(`VeLiveSession.handEdited`), so Restore never undoes a hand edit and Change % and the session limit count from it; in
the VE from before a trim move, which Restore writes only while the ECU holds the moved trims again, the cell holds the
operator's value divided by 1 + its moved trim, on the VE grid, so it keeps the operator's fuel; the Change % caption
and the cell's tooltip say so. While Tuning still sends an edit of the operator's, live tuning waits with "Paused:
Tuning is sending your edit to the ECU." (`VeLiveWriter.EDIT_IN_TRANSIT`) for up to 10 s from the first edit the ECU
does not hold yet (further edits do not start the 10 s again) and goes on once the ECU holds it; after that the text
that the ECU may have restarted shows. Structural changes end live tuning with a plain reason (`structuralEnd`): the VE
tables' axes, the tune's size, `fuelAlgorithm`, `veOverrideMode`, `useSeparateVeForIdle`, `idleVeOverrideMode`
(`VeTuneChange.structuralField`), another set of VE tables, and a flip of what the session fixed at Start: whether the
ECU counts its trims (`ltft_correctionEnabled`) and "Suspend corrections after VE edits". A Burn keeps the
session. A tune review open in Tuning pauses it: no live write, no keep-armed write and no trim clear (`liveHold`,
`keepArmedFacts`), and it runs on once the review closes; a VE that changes while a review is open or before the pane's
next refresh after it closed (`reviewSeen`) is a loaded tune, which ends the session and clears its data: nothing of it
is left to restore. Manual write mode pauses it the same way (`VeLiveWriter.MANUAL_PAUSE`); a write already in flight
then is still confirmed when the ECU's RAM holds it, and its 10 s to confirm do not run during a review or manual write
mode but start again on the first tick after. The collected-data line (also the one after a reconnect to the same tune)
shows for 30 s; a new event replaces it and Start clears it. Another console tab in front does not stop live tuning: the
refresh timer and the frame listener keep running while live tuning runs or waits to begin, and the tab's label (never
its title, the key for icons, selection and the saved order) reads "VE Autotune - LIVE" while live tuning runs or waits
to begin (the tab component, or the first label inside it). Closing the console disposes its window, which ends live
tuning as Stop does (record and preferences saved) before the console saves its configuration; a tab dragged to a new
place in the open window keeps it. The pane takes a live write into its tables on the
refresh timer's next tick (100 ms), and only on the link the write went out on: a link that drops in that window ends
the session as a change of the tune outside live tuning, also where the ECU's RAM holds the write
(`VeAutotuneLivePaneTest.aDropRightAfterALiveWriteEndsTheSessionAsATuneChange`). The trim check's 10 s answer time
(`VeTrimDebtCheck`) is counted in `tickDebt`, which runs from that timer while the tab shows and, with the tab hidden,
while live tuning runs or waits to begin.

The closed-loop tests (`VeTrimLiveLoopTest`) run on `VeLiveDyno`: an engine whose ECU learns trims from its own
wideband the way the firmware does (half the correction, 30 s closed-loop start delay, an overrun region with a slow
trim, the learning hole), optionally with modelled wideband noise (`modelWidebands`: rear white noise at
200 Hz, front correlated noise). With that noise the front dithers by the tool's own noise response, not by the
trims: the same engine with learning off gives the same writes within a grid step.

**Rich-only trim clear.** [tag:ve_lean_rescue] An old negative trim the ECU does not unlearn (learning off, the top
load row or RPM column, overrun) takes fuel from a cylinder for as long as it exists; while closed loop runs the
short-term trim hides it, and wherever that trim is off (after a start, cold, after a cut, at idle beyond its 15 %
limit) the cylinder runs lean by the trim. F reads 1 because the VE is right, so no VE write can help. During live
tuning, with the setting "Clear old ECU trims that starve a lean cylinder" on (Settings, `VeSettingsSection.RESCUE_KEY`,
on by default and on for any stored value but "false", read at every decision), `VeLeanRescue.triggers` decides per
table from the frames alone: for the last 1 s the engine runs (600 rpm), `stftCorrectionState` is 0 (correcting), the
applied short-term trim is at least +5 % on every frame (a busy rear sensor still passes) and the applied long-term
trim at the point at most -2 %; over the last 2 s no cut on the sample gates' cut checks
(`VeSampleGates.CUT_CHECKS`: `fuelCutReason`, `dfcoActive`, `sparkCutReason`, `isLaunchCondition`, and where declared
the rolling-launch, Lua skip and traction-control channels; a missing value on one of the four named ones counts as a
cut), RPM and load known on every frame, the mean of lambda over target within 0.98 to
1.30 with a usable wideband, frames no more than 0.25 s apart; the table's last clear began at least 3 s ago. With
the setting off nothing of it reaches the link, not even a read. An INI without `stftCorrectionState` or one of the
four required cut channels, or without the applied trim per cylinder, leaves it off and Details says why; the hd81
master and lts-26lima INIs declare all of them. It also waits until the load is proven or the engine
has run on this connection (`VeLtftTrims.Proof.proven`, `Ecu.trimsLoadProven`); a risk the tuner accepted in Move trims
or Apply does not count, because stored trims that land after the read could make a planned cell positive. `VeTrimClear`
then reads that table's trims, sets every cell of the 4 x 4 block around the point's square (two cells each way,
clipped) whose trim is below -0.5 % to exactly 0, the square's own four cells first (they set the trim the ECU applies
at the point) and the most negative first within each part (`VeLeanRescue.plan`), one single chunk write per cell of
the bytes and offset `VeLtftTrims.zeroCell` builds on the trim page (`Ecu.zeroCell`, `Ecu.zeroTrimCell`; no retry, so
a failure never closes the link; no zero bytes for a trim table the INI translates), reads the table back and sends
`ltftwrite` once when a cell cleared. It never writes another value, a cell the read did not show negative, a VE, or anything with the
engine stopped, the setting off, outside a live session, on stale live data or in preview.

Without trim learning in the tune the ECU cannot move a trim, so the read's age does not matter and a slow link still
clears the whole block. While the tune learns trims, a cell gets its 0 only while the read it was planned from is
fresh (`VeTrimClear.maxReadAge`): at most 0.5 s old and too young for the ECU to have raised the cell to 0 at the
fastest rate the firmware allows (toward a short-term trim of at most +25 % with a time constant of at least 1 s),
both 0.15 s before the write reaches the ECU. So with learning on only cells below about -5 % are cleared, and only
from a fast read; a cell too old for its read is passed over for a more negative one that is not. A cell write still
waiting on the link is decided again on the link's thread right before it goes out: it is not sent after Stop or the
setting going off (both end the clear at once), once the newest frame does not show the engine running
(`Facts.runningOnLink`, kept on every frame), or once its read is too old by the live clock. A cell write unanswered after 1 s ends the
writing, and the read-back decides without counting that cell as refused. Each step goes out only while no VE upload
waits (the same rule as live tuning's own trim reads, [tag:ve_trim_floor]), and its reads give way between pieces;
once an upload waits no further cell is written, and the read-back and save wait for the link at most 5 s. A clear
never starts while one of live tuning's own trim reads is out, and those reads wait while a clear runs; its read-back
is the session's newest read, so the floor's hold ends by itself for cleared cells. The read-back decides cell by
cell: at or above -0.5 % is cleared (the ECU may have learned it meanwhile); a written cell still at its old value,
while the ECU's stored trims are proven loaded, means the ECU does not take trim writes, and the rescue is off until
the next Start; should the load read unproven by then, old values back may be a late load, so the clear just ends and
the next decision reads afresh. A lost link, Stop or an engine stop ends a clear where it is; every such state only
adds fuel, and nothing is resumed. The only memory that decides anything is each table's cool-down and that "off";
the session's records of its clears are for Details only.

With the setting on, the checks that the ECU's trims are unchanged (the read after a reconnect, Restore starting VE
after a restart) take every cell that held a negative trim and now reads 0 as unchanged
(`VeAutotunePane.withClearedTrims`), decided from the two reads alone: such a cell only gets more fuel, whoever cleared
it. With the setting off they are as without the clear. The line in its own label
beside live tuning's messages ("Rear: cleared 16 old ECU trims near 5500 rpm, 98 kPa (largest -18 %); the ECU's
short-term trim was adding +12 % to make up for them. This only adds fuel; nothing to do. The ECU was asked to save
them.") stays 30 s and never replaces a lean warning; so does the "did not take the clear ... until the next Start"
line. "Asked to save" is all the console knows: the firmware only queues `ltftwrite`, and with no storage ready the
save stays pending. Details keeps each clear until the next Start, also over a key cycle with the console left open
(time, table, cells with rpm/load and old trim, written, read back, save asked for, why it ended early, and "Now:"
what the newest trim read shows of its cells, so a key cycle that brought the old trims back shows), the cuts it
waits for in plain words, the closed-loop state and the largest negative trims of the newest read. With the setting
on, the trims paragraph of **What Start does** says the trims are counted and ends with the clear's sentence
(`VeLiveWindow.TRIMS_STAY_CLEARED`, `CLEARS_TRIMS`), so it never also says that nothing is moved.
`VeLeanRescueDynoTest` runs it on `VeLiveDyno` with a key cycle that loads the trims the ECU's flash holds;
`VeLeanRescuePaneTest.aRicherUploadNeverWaitsBehindTheClearOnTheLink` proves on one shared serial link
(`VeApplySequenceTest.FakeEcu.Link`) that an upload adding fuel reaches the ECU at most one request piece later than
without the clear, with the clear reading, writing, reading back or saving, also across a reconnect. In the console
the save does not go over that link but over the command queue (`CommandQueue.write`), whose own thread sends the one
short text command when it gets to it, without asking again whether an upload waits: at most that one command can go
out ahead of an upload that just became due. The fakes take a cell write as the bytes and offset sent, decoded as the
console reads the trims (`FakeEcu.landed`), so the tests' "only 0 into a negative cell" checks what is sent.

**Effective target.** [tag:ve_effective_target] Because F counts the IAT and CLT coefficients as intended fuel, live
tuning aims at lambda = target / (IAT x CLT): the tune's temperature enrichment stays on top of the VE, so with 4 %
added the mixture reads about 4 % richer than the target table and the ECU's closed loop, which aims at the plain
target, corrects about 4 % out. `VeEnrichment` says so, and says only that: it changes nothing that is learned or
written. What the screen says follows one latched state in the pane (`VeEnrichment.next`): it shows from 0.5 % away
from 1.00, goes only below 0.3 %, and its numbers move only once IAT x CLT moved by 0.25 %, so a correction at the
threshold or near a rounding edge does not flicker; the card, the message, **What Start does** and Details all use it.
The cylinder card then shows the effective target in the shown unit, worked out from the table value as shown so
its numbers add up, with where it comes from ("table 14.0, +4 % fuel for hot air") only in room the sentence does
not need: in the cockpit column on the sentence's second line while the sentence takes one line, side by side a
short "table 14.0, +4 % fuel" left of the reading where the sentence keeps its lines. The card never grows for it
and a warning that needs both lines keeps them; the tooltip and the accessible name always carry it. The message
lines say, on a line of their own and short enough for one line of a 1280 px screen at 150 %, what the tune adds,
for hot air, warm-up or both, that live tuning keeps it and what the mixture and the ECU's correction then read,
while live tuning runs or the checklist shows (in the future tense before Start; never a problem status). **What
Start does** has one sentence, and Details shows both coefficients and, in each readings line, the target aimed at. Two
coefficients that pull opposite ways are named without "hot" or "warm-up". A channel the INI does not declare, or
one that reads NaN, zero or less, counts as 1.00. The high-load lean warning (`VeLiveGuard`,
`VeAutotune.leannessForWarning`) compares each frame's reading with the richer of the tune's and the effective
target, unlatched, so enrichment makes it more sensitive and a correction below 1.00 never softens it; the overrun
fuel-cut sensor check keeps the tune's target.

**Warm-up wait.** [tag:ve_wait_for_warm] With the setting "Wait for warm-up enrichment to end" on
(`VeSettingsSection.WAIT_FOR_WARM_KEY`, `wait_for_warm`: on by default and when never stored, off only when stored
"false"), `VeAutotuneEngine` learns no frame whose CLT fuel coefficient (`VeMapChannels.CLT_COEFFICIENT`) is more than
0.5 % above 1.00 (`VeEnrichment.warmUp`, the same `VeEnrichment.NEUTRAL` share the texts use), for any table and in
no direction: the engine-wide reason `VeRejectReason.WARM_UP` ("Warm-up enrichment"), decided and reported right after
`AFTER_START`. A cold engine needs that fuel just to read on target, so its readings do not describe the VE of a warm
engine; counted as intended fuel (the effective target above) they make cells that read on target look lean. It is a
plain test of each frame, with the setting's value when the frame comes: no latch and no hold-off after it ends, so
the first frames at or below 1.005 are learned at once and an addition then goes out with the usual timing. A
coefficient at or below 1.005, below 1.00 included, a channel the INI does not declare and a value that is NaN, zero,
negative or infinite are learned exactly as without the rule, with the factor unchanged; the IAT coefficient is not
part of it. Preview and live tuning both follow it. For adding fuel it means, by the owner's decision: while warm-up
enrichment is on, the VE gets no fuel for a lean reading either, as under an INI coolant filter
(`VeWaitForWarmTest.aLeanHighLoadReadingGetsNoFuelDuringWarmUpAndItsFuelAtOnceAfter`: the same writes at the same
times as after the coolant filter). The rich-only trim clear ([tag:ve_lean_rescue]) is not held by the wait: it acts
on the ECU's own short-term trim, not on learned readings, so it can still set old negative trims to 0 then.
The high-load lean warning (`VeLiveGuard`) reads every frame, not learned ones, and keeps warning during warm-up; while the readings are held for warm-up enrichment (`WARM_UP`) or a sample filter
of the INI (`FILTERED`), it takes its "no more fuel here" form (`VeAutotunePane.LEAN_NO_MORE`) with the reason
`LEAN_WHY_WARM_UP` or `LEAN_WHY_FILTERED`, and the usual "adding fuel" words are back with the first frame that is
no longer held (`VeWaitForWarmTest`). The card says "waiting: warm-up enrichment", an ordinary wait. The message
lines, **What Start does** and Details say that
no readings are learned until that extra fuel ends (`VeEnrichment.waiting`, from the newest frame and never latched,
so the words never say that nothing is learned while frames are learned, nor the reverse); **What Start does** and
Details name the setting, which a tune that keeps adding coolant fuel when fully warm must clear, or nothing is ever
learned. In **What Start does** an IAT part keeps its own sentence. Details then shows a CLT coefficient that three
decimals would round to 1.005 with four (1.0051), so the number shown is above the limit it names, and its readings
lines show the target alone, without the target aimed at. The setting acts on the frames that come after a
change; it is locked while live tuning writes, so a session keeps the value it started with. With the setting off
everything is as without the rule.

**Read-out smoothing.** [tag:ve_readout_smoothing] The two big AFR (or lambda) numbers of the cylinder cards, in
the column, the strip and inline, show a calmed value; the setting "Read-out smoothing: Off / Normal / Strong" in the
Settings' "Live tuning" box (`VeSettingsSection.READOUT_KEY`, `readout_smoothing`: Normal when never stored or
damaged) chooses how calm, and it acts at once, also while live tuning writes (it is never locked). `VeReadoutSmoother`,
one per card and Swing-free, is fed in the pane's frame loop with every drained frame's reading as the card would show
it (`VeAutotune.shownReading`, read only), and read only where the card's number is formatted
(`VeAutotunePane.reading(..., shown)`); whether there is a reading and its unit come from the raw reading. It counts
in seconds: the median of the pairwise means of the readings of the last 0.5 s (Strong 0.8 s), then a hold: the
number changes at most 3 (Strong 2) times a second and only when that middle moved more than half the last digit
plus 0.3 of it (0.08 AFR, 0.008 lambda). A plain median shows readings that swing by turns as two alternating values;
the pairwise-mean median settles between them. Once the rounded middle has differed from the shown number on every
reading for `STUCK_SECONDS` (1 s) the number takes it, so it never stays a digit off; a middle that flickers across a
rounding edge changes nothing. It starts fresh from the next reading at Start, after a reconnect, when the data goes
stale, on an AFR/lambda change, on a new choice, and once the window ran empty: a reading that is missing or not ready
(`VeAutotuneEngine.liveWideband`) is only left out, and the hold goes on. A frame older than the last one by less than
the window counts as now (a remote link's clock can step back); by more, it starts fresh with that reading. Until the window has filled once after a fresh start the card shows the rounded middle of
the readings it has, on every reading, with no hold and no dead band, so one odd first reading is not held. At steady
holds Normal changes about twice a second where the raw number changes about 8 times; it shows 90 % of a clean step
within 0.7 s and at least 90 % of the peak of a 1 s lean excursion. Off is the raw value digit for digit. The learning, the writes, the LEAN card, the colours, the small target,
the status texts and the Details readings line read the raw frames (`VeReadoutSmoothingPaneTest`).

**Slow live data.** While the tab collects, `VeFrameRate` counts frames a second by their own times over 2 s; below
15 for 3 s a line of its own says "Live data 9 a second: cells below high load fill slowly."; at 8
or fewer it says "cells fill slowly." (`VeFrameRate.highLoadKeepsPace`). It goes only at 18 or more, and the number follows a smoothed rate with a 0.75 step, so polls that scatter do not make it flicker. The
console polls only the channels asked for, every 50 ms, while VE Autotune, Gauges or Tuning is the tab on screen
(`ConsoleUI.holdsEveryChannel`), and every channel every 100 ms on any other tab and while a full data log records
(`OutputChannelSnapshot.isFull`); the line adds "The full data log slows it." only while
`SensorLogger.isLoggingEveryChannel`, since full polls also come from other consumers and a profile's log asks for
its signals by name. The pane asks that only while the line shows: the check takes the monitor the connection thread
holds while it writes a log row. The pane reads live channels only from its own frames, which copy exactly the names it
subscribes (the Details window's "Channels used"): a channel read but not subscribed reads NaN live, and every name
must be one the INI declares, since one unknown name makes every poll read every channel
(`OutputChannelPollPlan.create`; `VeLivePollingTest`). At 100 ms one lost poll is a pause of
more than the engine's 0.25 s gap, after which it waits 1 s; while the line shows, the card calls that "a short pause
in the slow live data" rather than "live data paused or just started". The line itself changes no counting. Below
the high-load rows a reading counts as at most one sample of 1/25 s whatever time it covers
(`VeCellStatistics.weight`), so slower live data fills cells more slowly in proportion: at 9.17 frames a second a
steady cell near its target is due after about 2.7 s on the cell instead of 1 s, and a cell 3 % or more off, due from
10 readings, after about 1.1 s (`VeRealTimeWeightTest`). [tag:ve_high_load_real_time] In the rows from "High load
starts at" up a reading counts the time it covers, corner x min(3, dt / 0.04 s), up to
`VeCellStatistics.TIME_WEIGHTED_MAX_SAMPLES` (0.12 s), in the clean and the lean statistics (`add` and `addUnused`):
a wide-open pull fills its cells as fast at 9.17 frames a second as at 25, and a stalled link cannot make one reading
count for more. `VeAutotune.setLimits` hands the rows to both statistics, so moving "High load starts at" moves the
rule from the next reading on; the data a cell holds keeps the weight it was counted with. The thresholds 5, 10 and
25, the band, Done and the limits are the same; only the counting differs. A part-load point between two rows shares
its square with a high-load cell, so a sooner high-load write can rescale the part-load cell's shared data
(`VeHighLoadRealTimeTest`).

**Hold and passed writes.** [tag:ve_hold_average] `VeLiveSession.due` writes a cell with the full clean weight
(`VeLiveSession.dueWeight`: `DUE_WEIGHT`, about 1 s of 25 Hz data, near the target; `VeAutotune.FAST_WEIGHT`, 10,
for a cell whose measured need is `FAR_NEED`, 3 %, or more either way, at every load, [tag:ve_fast_rule]) while the
operating point holds next to it, or with less weight once no data
came near it for 0.5 s (the passed rule, a pull went past). The point holds when it stays for 1 s within a quarter
of a bin (at most 100 rpm and 3 kPa) of where it settled (`VeAutotune.holdingStill`). A wandering idle (about
36 rpm from frame to frame, a quarter of 100-125 rpm idle bins) leaves that tolerance within a few frames,
so below the high-load rows a hold also counts when the point's exponential average with a 0.5 s time constant
(`AVERAGE_SECONDS`, frame times, so the same at any frame rate) stays for 1 s within half that tolerance
(`AVERAGE_TOLERANCE_SHARE`; `VeAutotune.averageHolds`), for adding fuel and for taking it out alike, at the cell's
full weight ([tag:ve_idle_average_hold]): an idle that pulses or hunts never holds still, and with the 10 % load band
its data never pauses for the passed rule, so a cell there would otherwise wait for minutes, lean or rich. In a
warning row the averaged hold counts for adding fuel, at the cell's due weight and with no spread limit: MAP pulsation
keeps the point itself from holding still at high load, and a lean reading there always gets its fuel (a 10 % lean
90 kPa cell at 25 readings a second gets its first fuel within 4.6 s of arrival, 9 in 10 within 4.0 s). Taking fuel out
of a high-load row, and adding fuel in a high-load row that is no warning row, go by the point's own hold and the
passed rule only. A pause in the frames longer than
`VeAutotuneEngine.MAX_GAP` starts the average afresh, so nothing outlives a lost link or a restart. A 50 rpm/s roll
leaves half the tolerance of such idle bins within half a second; with the idle's jitter on top the averaged
point holds on up to about 5 % of a roll.

No setting switches the averaged hold: a stored `faster_idle_fuel` preference is ignored and left as it is.
`VeAutotune.averageHold` is a test seam that live tuning never switches on. With it on, the high-load rows count the
averaged hold too, for adding fuel only and only for a cell whose data spreads no more than `MAX_SPREAD_AVERAGE_HOLD`
(2 %), and `VeLiveWriter` sends fuel that only an averaged hold makes due between its decisions (below). With it off,
as in live tuning, `VeLiveWriter.tick` sends only `VeLiveSession.next` at least `WRITE_INTERVAL` after the last write,
with every table settled and free (no per-table pace, and no additions waiting for an upload except behind a write of
flagged readings alone, [tag:ve_reversion_adds_fuel]), and `VeLiveWriter.richerDue` counts every addition the session
would decide, also one that must still wait out `WRITE_INTERVAL`. `VeLiveWriterTest.withoutTheAveragedHold*` pins the
two places where the modes share code: nothing waits for an upload of clean changes, and an addition still waiting out
`WRITE_INTERVAL` counts for `richerDue`.

`VeLiveWriter` has one write in flight at a time. Without the averaged hold the decisions go out at least
`WRITE_INTERVAL` (1 s) after the last, with everything `VeLiveSession.next` finds due then.
[tag:ve_high_load_addition_now] In between, a clean addition due in a high-load row (`VeLiveSession.highLoadAdding`)
goes out on the next tick with no write in flight, with the other clean high-load additions due then, in both tables.
Such a write moves no pace (`sentAt`, `writtenAt`), so removals and everything below high load go out when the
decisions' pace lets them, never sooner; fuel comes out of a cell it changed only `WRITE_INTERVAL` after it
(`VeLiveSession.sentOutsidePace`). A tick on which the decisions may go sends them first, so a stream of these writes
holds a decision back by at most one upload after its pace. An addition offered on flagged readings alone keeps the
decisions' pace ([tag:ve_reversion_adds_fuel]). `VeHighLoadAdditionPaceTest` pins this. With it, the decisions keep that pace and
fuel that only an averaged hold makes due (`VeLiveSession.averaged`, which looks at the cells only while some table's
average holds and its point does not) goes out in between, due at most once a second per table. From the first such
write on the tables keep their own pace: fuel for a table becomes due at most once a second, and fuel comes out of a
table only `WRITE_INTERVAL` after the last write of any kind to it, so the frames behind a removal ran that long with
the table's newest fuel. Additions due while a write is on its way wait for it and go out on the tick that sees the ECU
hold it, each cell checked again against its data as it reads then (`VeLiveSession.stillAdding`: table written and free,
cell unlocked and still at the VE it was decided on, data still asking for fuel, sent with the VE it asks for now);
their table's pace counts from when they first became due, so an upload does not push a cylinder's next write later.
This holds also while the tables still share the one-second wait and the confirming tick is not one of the decisions'.
Any tick that is not in flight sends or drops them, so a lost link, a hold or a RAM mismatch leaves nothing waiting.
Such a wait is the one way the averaged hold can make fuel later than without it: an addition that becomes due while an
averaged-only write is on its way goes out once the ECU holds that write, one upload later than the writer without the
averaged hold would have sent it (two writes are never in flight at once). The shared one-second pace while no
averaged-only write went out is the writer's pace without the averaged hold. With the averaged hold
`VeLiveWriter.richerDue` counts only additions that may go now; while it says so the pane and `VeLiveDyno` read no
trims, so a trim read never queues ahead of fuel.

Below high load rich is corrected like lean: over 5 and 10 minutes of synthetic idle a cell 5 % rich at Start comes
within 1 % of the truth with closed loop off and on, a lean idle cell gets its first fuel within seconds, and a long
idle levels off within 1 %. The cost is writes: at 20 to 25 frames a second up to about 4 writes a minute per
idle cell from the wideband's noise, and at 9 frames a second a cell about 3 % lean for a moment after a write that
followed the noise. The rear's noisy idle reads as exhaust reversion to the gate, which below the warning rows holds
nothing back: both idle cells get their first fuel within seconds ([tag:ve_reversion_below_warning_rows]). A wideband
stuck a
little lean keeps adding fuel up to the limits. `VeIdleHoldTest` runs this on
fine idle axes (`VeLiveDyno` with its own bins) with `VeIdleTrace`, a synthetic wandering idle
(and a hunting variant), at 9, 20 and 25 frames a second with closed loop off and on; `VeHoldSweepTest` compares pulls
(at 20 and 9 frames a second), rolls and a throttle blip with and without the average.

**Taking fuel out** goes by the same weight and pass rules and the same holds as adding fuel, step by step
until the cell reads on target, however its readings scatter (a real wideband's cruise readings wander by 1 to 3 %).
It trusts the wideband as adding fuel does: nothing waits for the reading to show that it follows the fuel changes.
A wrong reading is bounded by the leaner change limits per update and per session (at high load their own), the trim
floor and, in the high-load rows, no hold of the averaged point alone. A table whose ECU trims changed after a reconnect
(`VeAutotunePane.TRIMS_CHANGED`) takes no more fuel out for the rest of the session; adding fuel never waits.

**Limits** are operator settings (`VeLimits`, preference node `ve_autotune`), one immutable object for every user
([tag:ve_autotune_step_limits]), locked while live tuning writes so a session keeps the limits in force at Start;
only the leave-alone band stays open ([tag:ve_band_live]).
The six defaults are TunerStudio's (VE Analyze Live): 50 % per update and per session, richer and leaner, at any
load, so one update may make a cell's whole change up to 50 % from its fuel at Start. Each default is the top of its
range (per update 0.5 to 50 %, per session 1 to 50 %, the leaner limits at high load also 0), so no percentage can
be above its default. The texts name a high-load pair only where it differs from the plain one ("+50 % / -50 % per
session"; "+15 % / -15 % per session (+30 % / -6 % at high load)"), and the Stop summary puts no bracket inside a
bracket (`VeLimits.stepText`, `sessionText`). **What Start does** says where high load starts beside the limits ("High
load: from 75 kPa.") where a pair differs (`VeLimits.namesHighLoad`), else in its exhaust reversion paragraph ("a
high-load cell (from 75 kPa) can get up to ..."). A text with a unit, such as
"from 70 %", goes into a `String.format` as an argument, never into its pattern. A write that would pass a limit is cut to it; unlike TunerStudio no update is refused and
there is no second limit in VE points. The risk line under the limits shows only where the high-load start gives
more rows a larger limit than by default: lower while high load allows more richer change than elsewhere, or higher
while it allows less leaner change (`VeLimits.risky`). The lean warnings and the rule that a lean reading at high
load always gets fuel are not settings and use `VeAutotune.guardedRows` ([tag:ve_autotune_guarded_rows]): raising
the high-load start never lifts them. Texts about these rules name the load of the table's first such row, "From
75 kPa up" and "Below 75 kPa" (`VeAutotune.warningLoad`, `VeLimits.warningFrom`, [tag:ve_warning_rows_text]; without
a table the MAP value of the limits): the leave-alone band's text and tooltip, the Done legend (of the table shown), the sentence of **What Start does**
on lean cylinders and the Details line on readings learned as exhaust reversion. **What Start does** says how often VE
changes (`VeLiveWindow.WRITES_SECOND_APART`): fuel is added at high load as soon as a cell needs it, every other
change at most once a second.
**Lugging filter.** [tag:ve_lug_filter] While the engine lugs (low RPM, throttle well open, below high load) the
wideband reads lean whatever the fuel, and fuel added on those readings ends up in the cells around them, high-load
ones too. `VeLimits.lugging` (the rule is explained there) makes a reading of a table whose load is MAP a lugging
reading when the filter is on, its RPM is at or below the filter's RPM, and its load (stored kPa) is at or above the
filter's load and below the start of the warning rows (`VeLimits.warningStartKpa`: the lower of "High load starts at"
and 75 kPa, the start `guardedRows` uses). `VeAutotune.evaluate` refuses it with `VeRejectReason.LUGGING` ("Engine
lugging") only where no other reason refuses it (the test comes last, directly before the factor): no cell learns
it, lean or rich, on either cylinder; a wideband that is not ready gives its own reason there, and the zone's readings
are running time for the units check as without the filter. Nothing is held or flagged,
and the filter keeps no state, so it never delays or holds a write. Every reading at or above the start of the warning
rows is learned as without the filter, whatever "High load starts at" says; no part of a reading is treated apart. The
filter judges no reading outside its zone: false lean readings at idle load or above its RPM are not caught.
Three settings sit with the limits, in the row under "High load starts at": "Do not learn while lugging" (on), "at or
below [1300] rpm, from [55] kPa", and "up to 75 kPa" beside them (keys `lug_filter_on`, `lug_filter_rpm`,
`lug_filter_kpa`; absent keys mean the defaults, damaged ones read as their defaults with the damaged note; RPM 500 to
3000, load 20 to 400 kPa, always in kPa). A filter load at or above the start of the warning rows is kept; the row says
"No zone: from 75 kPa up every reading is learned.". For a table whose load is not MAP the row is disabled ("Not used:
this table's load is not MAP.") and nothing is filtered. As with "High load starts at", a change keeps the collected
data and counts for the readings after it; while live tuning writes the row is locked with the other limits.
On the screen the card says "waiting: engine lugging" while the engine is in the zone; the Built-in checks summary
lists "Engine lugging" with its seconds and leaves them out of "steady" (`VeAutotuneEngine.luggingSeconds`); **What
Start does** adds "Not learned while lugging: at or below 1300 rpm, from 55 to 75 kPa." after the limits; a cell whose whole
box lies in the zone (`VeAutotune.lugOnly`: the box between its neighbouring breakpoints, at an edge of the table up to
its own) shows "Not learned: lugging, to 1300 rpm, from 55 kPa" as its box line and first in its tooltip. On hd81's
axes (800, 900, 1000, 1125, 1250, 1500 rpm; rows 55, 60, 65, 70, 75 kPa) these are the 12 cells from 800 to 1125 rpm
at 60, 65 and 70 kPa. Cells beside the zone lose the readings that lie in it and say nothing new: a 75 kPa cell keeps
its readings from 75 kPa up and loses those from 70 to 75 kPa, so a hold at 73 kPa does not correct it, and one at
75 kPa whose MAP dips below 75 corrects it later; holds on the zone's edges (1300 rpm, 55 kPa) are corrected later,
and a hold at 1250 rpm not at all. An engine that idles inside the zone (a big cam, 57 kPa and up) does not get its
idle tuned and its card says "waiting: engine lugging": raise the filter's load above the idle or switch it off. A lug
just outside the zone still gets fuel, which a hold inside the zone cannot take out again. With "High load starts at"
at 60 kPa or below the zone is narrow or empty. `VeLugFilterTest` and `VeLugFilterPaneTest` hold the rule and the
screen; tests that hold 1000 rpm from 55 kPa for another rule switch the filter off in their own setup
(`VeLimits.withoutLugFilter`).
[tag:ve_limits_marker] `VeLimits.save` writes all six percentages and the key `limits_chosen`. A stored set without
that key whose six values are exactly the earlier defaults (5, 2, 15, 6, 15, 30 in `VeLimits.Setting` order) reads
as never chosen and gives today's defaults, and it is not reported as damaged; any other stored set is kept as it
is, and the high-load start and "Done within" are read as before. A user who had chosen exactly those six values
gets the defaults once: the settings and **What Start does** show the limits in force, and the values entered again
are saved with the key and kept. A stored set with only some of the six values keeps those values and takes the
defaults for the rest, as long as the six together still fit; a set that does not fit gives the defaults.

**Keeping data.** Collected data survives tab switches, pauses, dropouts and reconnects to an ECU with the same INI
signature and tune. A new link is judged by the tune it read from the ECU, not the working tune: the link is
published before it has read the tune and Tuning adopts it later, so the pane waits silently until the link has it
([tag:ve_autotune_new_link]). `VeTuneChange`: VE cell edits clear those cells and their neighbours, and points
around them are not learned until ECU RAM holds the edit; `KEEP` groups (ignition, dwell, idle with the coolant idle
position table `cltIdleCorr` but not the coolant idle target RPM, ETB, fans, Lua, some outputs, names, O2 heater forcing and the lambda smoothing factor, which feeds only the
smoothed lambda channels) and bytes no INI field covers keep everything; the target table keeps everything only where
the ECU reports `targetLambda`, which each point was judged against (the edited table is the fallback without it, and
the data line says "Collected data kept: the target table changed. Each reading was judged against the target the ECU
had at that moment."); display units and any other setting clear all
data with a reason. Reset asks first above 30 s of steady data. Restore starting VE, when Start finished a move or
trims came back, reads the trims first: the moved trims back mean the VE from before the move; cleared trims, or no
restart seen, mean the starting VE; anything else writes nothing.

**Table.** RPM runs across and high load is on top whatever orientation Tuning uses, so marks, the trail and pulls
read the same on every bike. A grid follows the cells being fed except for 5 s after a hand scroll or selection;
scrolled sideways, a column partly under the load axis or cut at the edge shows no number, so a cut value never
reads as another. Locks are keyed by the table field and last until the console closes or an ECU with another tune
or INI connects. Colours: `Console.VeAutotune.richer`, `leaner`, `data`, `done`.

**Table look.** `VeCellGrid` sizes from its scroll pane's own size (not the viewport extent, which depends on the
scroll bars shown before): rows share the height (a JTable row height includes the line between rows; the remainder
goes to the top rows) between `minRow` and `MAX_ROW_FACTOR` times it, columns share the width equally, and the values'
font grows to `FONT_SHARE` of the row, up to `MAX_FONT` times the table font, while the widest value ("888.8",
"+88.8") stays whole between the cell's edges and its digits stay under the mark band; the load axis grows with it as
far as its column allows. Readable sizes come from the table font and are taken again after `updateUI` (scale or
theme); data never resizes anything. Every cell keeps an edge (`VeCellMarks.edge`: the widest frame plus a gap) on
each side and a mark band (`VeCellMarks.band`) above the digits, so no frame or mark ever covers a digit; the digits
sit at least `MARK_BAND_SHARE` of the row down. The smallest column is the widest value plus both edges; the smallest
row the mark band, the digits and an edge. The corner header names both axes ("kPa \ RPM"),
so the RPM name costs no row. Scrolled sideways, every column keeps its readable width. `VeTableView.readableWidth`
includes the vertical scroll bar, and `VeAutotunePane.Body` lets the cockpit column narrow from `VeCockpit.WIDTH`
(340) to `NARROWEST` (280 at 100 %) for it (`VeCockpit.setRoom`), so a 24-column table and the column fit at 1280x720
and 1366x768 at 100 %; `TYPICAL_TABLE_WIDTH` is that table's width before the pane has tables. Marks
(`VeCellMarks`) are sized from the room the value leaves (`Ink`) and clipped to the cell. Done is a filled badge in
the top right corner in `Console.VeAutotune.done` with a tick in the colour that reads on it and a slanted edge in the
cell's text colour kept inside the badge (so the badge stands off every cell colour of every view, also where the done
colour alone would not), plus a 2 px frame in the badge colour; the other statuses keep their ink shapes in the top
left corner, so done and a limit never share a corner. A cell changed since Start keeps a thin dotted text-colour
frame ("Changed" in the legend, with its count), except in the Change % view, where the colour says it; a fresh write
a solid 2 px one that fades. Both go over the done frame, so a done cell still shows that it changed (the dots on the
done frame) or was just written (the solid frame fading back to the done colour). A cell with no value in the view
(the Data view without data) shows no frame. The Change % view has a key on the legend row: "Less fuel", orange
through grey to blue, "more fuel". The ring is an ellipse that rings the value, the fed-cell outline is dashed and at
least 2 px, and both are the table's strongest lines, grown with the scale and the font, drawn over every mark and
frame. Each fed cell then paints itself again inside its value's band (`VeCellGrid.valueBox`: from the digits' top to
the baseline with a margin, across the cell less its edge, so the outline stays and no cut piece of the ring is left
beside a short value), so there the cell looks exactly as without the tracer and neither the
ring, the trail nor the outline ever covers or touches a digit. Cell text is black or white by luminance, which keeps
4.5:1 on every palette colour of both themes. With no tables the area says where they come from, when it has the room
for that line whole, and the legend keeps no row. A table choice that cannot be chosen (Both on a narrow pane) uses
the `veSegment` style class, so it reads fainter than an unchosen one on both themes.

The AFR error view (`VeTableCells.View.ERROR`, between Change % and Data, caption "AFR error, % (+ = lean)") shows
each cell's full measured need (`VeTableCells.needs`, the tooltip's "measured"), signed, "+3.1" reads 3.1 % lean,
"<-30.0" more than 30 % rich ([tag:ve_range_edge]);
blank below `VeAutotune.MIN_WEIGHT` of clean data. A written cell shows what its readings since its last change
measure, blank until they reach `VeAutotune.MIN_WEIGHT` ([tag:ve_done_measured]). Its colours are the Change % view's (blue and + for lean, which
needs more fuel; orange and - for rich) at the same strength, and a cell inside its band (the per-cell
`VeAutotune.doneWithin`, so a lean cell at high load only within the deadband) has the plain cell colour
(`VeCellGrid.colour` with `inBand`). The tooltip's measured number adds the difference at the cell's target
(`VeTableCells.errorText`: "+3.1 % (+0.45 AFR)", in lambda "+2.0 % (+0.020 λ)"); the target is the target table at
the cell's breakpoints (`VeAutotune.targetAt`, only when its load axis has this table's unit), else the target under
the engine.

[tag:ve_cell_need] The To do view (`VeTableCells.View.TODO`, last of the five) shows what each cell still needs, one look
per cell (`VeCellNeed`): Done (green, with the done mark), Still off (the AFR error view's number and colour, when that
number is outside the band that holds for it), Ride more (a light fill: data, but no number outside the band), No data
yet (blank) and Cannot be tuned now (hatched: locked, a table that cannot be learned or that the live session does not
write, at its session limit while live with no step left, or in the lugging corner with no data). Every look has a sign
that is no colour. The caller passes the proposal it has to `VeCellNeed.of`: asking for another one can move the done
hold ([tag:ve_done_hold]), and a failure in it gives "no data yet", so it can stop no Start, write, Stop or burn. The
table's looks are taken with the other values in `VeTableCells.compute`, at most every 200 ms and at once when a table's
stop message comes or goes. Done is the status "within the band", the same cells as the done mark and the count under
the live numbers, so the mark legend leaves its own "Done" out in this view. A locked cell has the status locked
whatever it reads, so it is hatched with its padlock. The tooltip of a cell whose table the session does not write names
only that and the cell's place, because the cell's own sentence announces an update that never comes; the cell target box
shows what it shows in the AFR error view.
The "To do" button takes no part in the arrangement: `VeTableView.choicesWidth` leaves it out, so it takes Both, a
cylinder or the column from no window, and the caption gives way for it (`ChoicesLayout`), ending in "...". The view's
legend labels are not counted in the widest legend, because they stand where the Change % view has its key.

[tag:ve_cell_marks] Done is this session's own judgement: a cell whose data, collected in this console run, reads
inside the leave-alone band (`VeCellProposal.Status.WITHIN_DEADBAND`). It is never stored. Stop and Start keep the
data and so the Done marks; Reset data and closing the console end them, and after a console restart no cell is Done
until this session has measured it. Only touched is kept between sessions: `VeCellMemory` keeps it in the settings
under `ve_autotune/cell_marks`, one child per ECU identity and VE field, at most `MAX_ECUS` (20) ECUs, the least
recently used going first. The identity is a 16 hex digit SHA-256 prefix of the configuration image's
`device_uid1..3` (the chip id the firmware puts there), where that is zero of the tune's `vinNumber`, where there is
none `shared`; so ECUs with neither chip id nor VIN, and bikes that share a VIN, share one touched list, and
connecting the other one clears it: its VE differs from the stored values, which drops the marks (on boards that
report no chip id the marks follow the VIN in the tune: a VIN edit leaves the old list behind). The stored set holds no value that names the
ECU. Each set stores its axes and per touched cell, in Base64 of `CELL_BYTES` (16) each: row, column, the VE value the
tool wrote and the time of the write; nothing else. A set whose version (`VERSION`), axes or length differ, or any
cell that fails validation, is ignored, never an exception. A mark holds only while the cell's VE equals its stored
value: a Tuning edit, another tune, Undo, Restore starting VE or a power cycle back to the burned VE drops it, and
axes or size of another kind drop the table's marks. Live tuning's own write (`VeAutotunePane.markWritten`, cells
whose VE changed as `VeLiveSession.writes` grew) and an Apply whose planned value lands (`VeCellMemory.expect`,
dropped when the sequence fails) mark the cell touched with the new value and time. `VeAutotunePane.marksTick`
checks every cell's VE against its mark. The set changes only when a mark is added or dropped, and is saved only
then: at most every `VeCellMemory.SAVE_MILLIS` (15 s) while a session runs, and at once on Stop, Clear touched marks,
an ECU change, closing the tab or the console, and when live tuning ends by itself (Undo, a write not taken), there
and again at the next refresh, once the tables are read again. Clear touched marks (the selected cells) and Clear all
touched marks… (every cell of the tables shown, after a question that names the count of touched cells; with none
touched, no question) in the tables' context menu clear touched marks only; Done is not theirs to clear. The marks are display only: nothing that learns, decides, limits or writes reads
them, and `VeCellMarksPaneTest.theMarksChangeNoWrite` checks the same writes with marks stored and with none. Touched
is a hollow triangle in the done badge's corner, its outline in the cell's text colour (`VeCellMarks.paintTouched`);
a cell that is both shows the done badge, and the legend counts every touched cell beside Done, as its tooltip says
(`VeTableView.TOUCHED_TIP`). A touched cell's
tooltip sentence ends with "The tool changed this cell on 21 Dec 08:47." (`VeTableCells.changedText`); the cell box
shows that sentence only when its line would otherwise be empty, so never for a done cell.

[tag:ve_fill_mark] The fill mark and the cell box's detail line show a change building up, and only that.
`VeTableCells.buildUp` decides for both: a collecting or changing cell with data is Collecting (too little data to
say: below `VeAutotune.MIN_WEIGHT`, or a whole change below the smallest written step) or Building; it shows
nothing of a change when it reads inside its band, while a leaner write waits for the trims, or where the live
session takes no more fuel out of the table (`Source.takesNoFuelOut`, from `VeLiveSession.removalStop`) and the cell
wants less (`VeTableCells.removalRefused`, the one answer for the line, the status "No fuel taken out - move on", the
tooltip sentence, the fill mark and the cockpit's Changing count). A just written cell whose kept data reads right
(`checking`) is Checking only while its readings since the change are too few to judge (`VeAutotune.measuredAgain`);
once they reach `MIN_WEIGHT` it is Inside when they read inside the band that holds there, else Measured
([tag:ve_done_measured]). Collecting, Building and Measured cells without a status shape carry the fill mark in the
top left corner in every view: an outline circle in the cell's text colour, empty below a quarter of the data
(`Table.builds`), that fills clockwise from twelve o'clock with the cell's weight against `VeAutotune.fullWeight` of
its need; in a live session by the proposal that decides when it is due (`Source.dueShare`, `VeLiveSession.dueShare`:
the clean proposal of a lean addition, in a written warning-row cell the larger of its two additions), so the mark is
full and the line says "data 100 %" whenever the change is due by its weight. The operating point's ring, trail and
fed-cell outline never cover a fed cell's mark: the grid paints the mark square again over them
(`VeCellGrid.paintMarkOnTop`). `VeTableCells.fill` rounds the share down to quarters
(`FILL_STEPS`, so the mark stays readable at the 6 to 9 px of a 24 x 16 table and repaints only when it moves) and is
full only once the weight reaches the full weight, when the change is due; only the table's normal recompute (at most
every `RECOMPUTE_MILLIS`) takes it, and a cell repaints when only its fill or its band changes. The detail line
(`VeCockpit.detail`) says "Wants +2.0 % · data 40 %" for a building cell: the whole need after the step limits
(`VeTableCells.wants`, what a write at full data makes; a limited cell whose limit binds keeps its offered step), never
below the smallest written step, and the share of its data rounded down (`VeTableCells.dataPercent`, 100 only once the
change is due). The other states say "Collecting · data 30 %" (no number for the change), "Inside the band · no
change", "Changed · checking", "Measured -3.0 % · more data first" and "No more fuel taken out"; the status under it
gives no second number: "More fuel next", "Less fuel soon" while the data of a removal comes in, "Less fuel due" once
all of it is there, "Changing with Apply". "Less fuel due" does not say "move on": the removal goes out once the point
holds still on the cell or no reading has reached it and the cells next to it for 0.5 s, so running in the next cell
keeps it waiting (`VeDueRemovalWaitsTest`). A done cell's line says what Done judges, the cell's own error and the band
that holds for it, "Average 4.4 % rich · band ± 5 %" ("Average on target" below 0.05 %; at high load a lean cell's band
is ± 0.5 %), since the live reading beside it can be further off, except while the other cylinder's line takes the row
([tag:ve_both_done]). A cell waiting for the trims, a held one and a
limited one that changes nothing say nothing there, their status says it. In the AFR error view the AFR difference follows in brackets, "Wants
+2.0 % · data 40 % · (+0.29 AFR)": the per cent is already the value in the box, and a narrow box leaves the bracket
out first, then the leading "Wants ", "Collecting · " or "Average ", and shows the data share alone last (`VeCellTarget.fitted`).
Where no target table gives a target at the cell the bracket takes the target the engine runs at. The compact box
leaves out the offsets line, never the detail line. The box reserves the detail line in every state, so it never
changes height while cells change; a blank AFR error shows "-" in the box, never "0", and a cell with no change is
blank in the Change % view in the box as in the table. The offsets and detail lines use the cards' secondary size
(`VeCellTarget.LINE_SCALE`). The step that takes a cell to its session limit shows as a coming change, with the change that step makes, until it
lands ([tag:ve_session_limit_step]); then the status says "Session limit - move on" and the line, short enough for the
box, "Session limit, still 12 % lean - Stop, then Start", at a reading's edge "Session limit, more than 45 % lean -
Stop, then Start" (no "still": it fits the box at 277 px in the console's light and dark look); a cell is at its
session limit only while live tuning runs, so after Stop the cell shows its own state instead; the
tooltip sentence says it in full with its advice (`VeTableCells.sessionLimitAdvice`): where the cell still reads lean (at an edge too) what else reads lean, "spark (plugs, coils), an exhaust leak, injectors at full duty, low fuel
pressure, or the wideband itself"; where it reads rich or has no reading outside its band, to check the engine and the wideband, since those causes read lean, never rich. After Stop nothing says "next", "soon", "due" or "next update": the
status says "Start would change it", the sentence "a new Start adds 7.4 %", the tooltip "after Start"
([tag:ve_after_stop]); the tooltip names no change where the status names none (a refused removal, unread trims).
With the engine not running the box shows no cell and no distances, and the cards say why at once, past the 0.5 s
filter ([tag:ve_engine_stopped]): at fresh RPM 0 the box says "Engine stopped" and the cards "waiting: engine
stopped"; above 0 and below `VeSampleGates.MIN_RPM` (cranking, an idle that dips) "RPM below 600" and "waiting: RPM
below 600". In the AFR error view an edge cell shows whole per cent in the table ("<-30", ">+45"), and a number that
rounds to zero shows "0.0", never "-0.0"; so does the AFR bracket, "(0.00 AFR)", "(0.000 λ)". It is all display
only.

**Screen.** The main button starts live tuning (the feature is used live on the dyno); Apply to ECU... works on a
paused preview. A waiting reason shows only after 0.5 s, so the status does not flicker; a fuel cut, an ignition cut and
acceleration enrichment show at once (`VeStatus.Line.atOnce`), since their readings are set aside from the first
frame. A waiting text, once shown, stays at least 1 s (`VeStatus.SHOWN_SECONDS`), also over "learning", so the card
may still say "waiting" up to 1 s after learning began again; a problem, what the operator must do, "stopped" and every
at-once line pass at once. Every state change
refreshes the session line at once; counts in it change at most once a second, while the cockpit's counts follow
the box at once. "Not burned yet" is said once, on the line of its own above the live and session lines ([tag:ve_burn]). Live tuning's line sits above the session line. While it writes it says "Live tuning: 21 cells
changed.", the cells of both tables whose VE differs from Start ([tag:ve_changed_count]), and Details how many times it
wrote; the session line says "Rear: 11 changed, 9 done; Front: 10 changed, 7 done."; after Stop it gives the
result first, "Stopped. This session: Rear: 21 cells changed, largest -24.3 %; ...", rebuilt from what the tables
hold, so a write that was on its way at Stop counts once the ECU took it, and the session line follows with "Now:"
and the cells' state in the box's words (want a change, done, checking, collecting): done exactly where the table
marks the cell Done, so the line and the legend agree, and a just-changed cell being checked counts under checking
also where its readings since read inside the band. Where live tuning ends by itself because Undo brought the
starting VE back, its line is rebuilt the same way once the tables are read again: "Live tuning stopped: Undo
brought the starting VE back. Rear: no cell changed; Front: no cell changed. Nothing was changed." That last sentence never stands beside a count of changed cells. Where
the tune changed outside live tuning, the end counts what the session changed and compares it with the VE the tune
holds now (`VeLiveSession.heldChanges`): "The VE no longer holds these changes." or "The VE no longer holds all of
these changes."; so does a result after Stop once a new link brings an ECU with another tune. Where live tuning ends on
a new connection whose ECU runs the VE burned last instead of the session's, the end says that the ECU restarted and
how many cells not burned are gone (`VeAutotunePane.lostWithRestart`). After several writes the words are the same
whether Tuning takes the ECU's tune before or after the tab's next look. After only one write they depend on that order:
the session can also go on, say "0 cells changed" and write again from the VE the ECU runs. Words only; with a move of the trims that was not burned, or one made at
Start, the end keeps its other words. The key-off sentence
counts the cells that differ from the burned VE ("this and earlier sessions"), from what the ECU holds. A result line
goes when the operator starts another action: Start, Stop, Apply, Restore, Move trims, Reset data and Clear touched
marks (`actionStarted`, [tag:ve_result_line]); a finished Apply's line does not come back after Start; Clear touched
marks and Clear all touched marks… say how many touched marks they cleared ("Touched marks cleared on 2 cells.") and
"No touched marks to clear." where none was to clear. "Collected data cleared at
08:47: ..." carries the clock time and names the setting in Tuning's words ("a setting" where no dialog names it:
raw INI names stay in Details); it goes at the next Start or Reset data. The message areas glue a number to its unit and "after Stop" with no-break spaces when
they wrap ([tag:ve_no_break]). The load read-out keeps one decimal in kPa and two in psi. The Rear and Front buttons
carry this session's changed count ("Rear · 21", the name alone at 0) and turn bold while their table's cells show
the just-written frame. Both is disabled, not only faint, where the two tables do not fit readably; its tooltip says
the sizes.
Settings open by themselves when an invalid limit blocks Start; open Settings hide the intro card, and filters and
limits sit side by side when both fit whole. A tune or INI the tab cannot read gives one plain
sentence (`VeAutotunePane.UNREADABLE`), its exception goes to the console's log. Raw channel names, INI options and per-reason times appear only in the
Details window and tooltips; `VeAutotuneScreenTest` checks the main screen for camelCase and snake_case names.

**Burn.** [tag:ve_burn] The tab burns through Tuning's own "Burn to ECU" (`UIContext.burnTune`,
`TuningPane.burnToEcu`, `TuningToolbarWidget.burnForTab`), so a Burn takes every unburned change of the tune, not
only the VE. The operator's Stop always burns, without asking, also after a session that changed no cell: once the last
live write is through, also where the ECU never took it. In Manual write mode it does not wait for a write that is held
back: the Burn sends the working tune to the RAM first, that write and any other unsent edit included. Restore starting
VE with no session live always burns once the ECU took its write; in Manual write mode both wait for Auto. An edit, Undo
or a loaded tune that changes the VE while a Burn is still owed drops that Burn (`VeAutotunePane.burnWhenTaken`): none
of them ever sends one. The tab's "Burn to ECU" button is on whenever the ECU is
connected, its tune is read and taken in, and no Burn runs (`VeAutotunePane.mayBurn`), live or stopped, and live tuning runs
on through the link's silence. A link counts as connected from the moment its port opens, while the working tune is
still the one of the ECU before: until the tab has seen the new ECU's tune and Tuning has taken it in
(`VeAutotunePane.tuneUnread`), the button and Restore are off, and an owed Burn waits. Tuning alone knows the second:
`TuningPane.tuneLink` is the link its working tune was read from or written to, set wherever a tune comes to belong to
a link and never to "the link connected now"; `TuningPane.holdsConnectedTune` compares it with the connected link, and
`UIContext.isTuneTakenIn` hands that to the tab. A new place that takes a link's tune in has to set `tuneLink` too, or
the tab waits until the next connection. The tab's Burn is checked once more where it is sent: the toolbar compares the
link it is about to send to with `tuneLink` (`TuningToolbarWidget.burnForTab`), and otherwise sends nothing, not even a
restore point, and gives "The connected ECU's tune is not taken in yet." to the message log. The toolbar's own Burn,
Write and Discard have no such check. Where Tuning ends with the tune of a link that is gone (its question about offline
edits answered after the ECU came back over a new link), the button and Restore stay off, without a reason on screen,
until the ECU connects again. The tab looks by its own 100 ms timer, which goes on while the tab is hidden as long as a
Burn is owed; Tuning tells it nothing. The not-burned line compares VE tables and can be wrong about the ECU's flash, so it only
words the state: neither the button nor these Burns ask it. Nothing else burns: not a session that ends by itself, not
Reset data, not closing the tab, not Apply, not a reconnect. An ECU with another tune that connects before a Burn that
Stop or Restore owes went out gets none; the same ECU gets it once its tune is read and taken in. While a move of the trims is half
done ([tag:ve_trim_move], `VeTrimDebt.moving`) nothing burns, the button is off, and the lines and the button's tooltip
say to finish the move first. That holds only for a record of this firmware and these VE tables
(`VeAutotunePane.burnRefused`), also while the tune's trim correction is switched off; a Burn leaves another ECU's
half-done record as it is. Moved trims whose clear is not saved do not hold a Burn back. The not-burned line (bold, one line always
kept) says "N cells not burned yet. Stop or Burn to ECU keeps them." while live and "... Press Burn to ECU to keep
them." otherwise; after a Burn it reads "Burned" until a later write. A live write counts from when it is sent,
not from when it is confirmed, as soon as the line would read "Burned" otherwise: the ECU may hold it while its answer is
out or lost, or the link is gone. After a Burn the line also needs the ECU's RAM, as the console knows it, to hold the burned VE (`VeAutotunePane.lastRam`):
an Undo back to the burned VE reads "not burned yet" until the ECU took it (Manual write mode holds
it back). An Undo over a live write whose answer is out counts that write until the link's thread is past it, or until
the ECU is back where the link went meanwhile (`VeAutotunePane.writeReplaced`). While Restore's write is on its way the
line never reads "Burned": it counts what the console's copy of the RAM still holds beyond the burned VE, and is empty
where that is nothing. A new connection to an ECU with another tune keeps the VE burned last to compare with: the ECU may
have kept its power and run cells its flash lacks, while Tuning held an edit it had not got. Another ECU with the same
INI, or one that restarted on a VE the tab does not know as burned, can therefore read "not burned yet" until one Burn.
With the engine stopped and cells not burned the
first cell box's band reads "Burn now: N cells not burned" and the line takes the action colour. A Burn that fails or
cannot be sent changes nothing on screen: its reason goes to the message log, and it is not tried again by itself.
The tab's Burn is the toolbar's job (pending uploads first, on the link's own thread) except for the packet itself:
`BinaryProtocol.burn()` returns without sending and without a word while the connection took no write, although the
ECU's RAM may hold cells written over an earlier connection. The tab therefore sends `burnPage(0)`, which always sends
and answers whether the ECU took it (`TuningToolbarWidget.sendBurn`): one more try where `burn()` would make one, then
the Burn failed, and the link stays open. The toolbar's own button keeps `burn()`. Tuning reports its Burn also where
`burn()` sent nothing; the tab then neither says "Burned" nor saves cleared trims. It cannot tell the two apart from
the ECU's RAM: an edit can land, or the tune be read again, between that Burn and its report. The toolbar decides it on
the link's thread, where writes and burns have one order (`unburnedWriteOn`, `burnTakenOf`), and only a Burn whose
packet the ECU took reaches the tab (`UIContext.addTuneBurnTakenListener`). A main-page write that goes around
`TuningToolbarWidget.uploadMain` is not known there, so the tab may then say "not burned yet" after Tuning's Burn, never
the reverse. While another Burn runs (`UIContext.isTuneBurnRunning`), the tab's button is off, and
Stop's or Restore's Burn waits and then goes out as well: that other one may have sent nothing. The toolbar drops the outcome of its own Burn when its connection
count moved on meanwhile, which a page the console reads again (`triggeredPageRefresh`) does on the same link too; a
tab's Burn is always reported (`TuningToolbarWidget.tellTab`): taken on the same link counts as burned, all else as not
burned with the reason in the message log. Should an outcome still never come, the tab stops waiting once no Burn runs
(`VeAutotunePane.freeLostBurn`), says so in the message log and its button is on again.
The texts about cleared trims that wait to be saved name this tab's button: Tuning's own may send nothing there. Where
the session ended on another INI, the text names the button in Tuning: this tab may find no VE table in that tune.

**A copy of the tune at every Start.** [tag:restore_points] Each Start that leads to a running session keeps the tune
it starts from as a restore point (`VeStartCopy`, called from `VeAutotunePane.beginLive` after `writer.start`, so
before the first live write). A cancelled or refused Start, a Start whose owed move of the trims fails, Preview only,
Apply and Move trims keep none. The point is `MANUAL` with the note "Before VE Autotune": a reason of its own would need a
change in `java_console/io`. It is saved with `saveAlways`, because after a session the newest "Before burn" point can already
hold the same tune under another name. The pages are cloned on the event thread, and the write runs on a thread of
its own that is not a daemon; Start never waits for it. That thread outlives the one that made it, but closing the
console ends the process, and a copy being written at that moment can be missing or cut off. A save that fails shows
`VeStartCopy.FAILED` in the tab until the next Start that runs (`copyState`); the session does not notice. The pane has
no store unless `ConsoleUI` sets one (`keepCopiesIn`), so tests of the tab write no files. Test INIs with a mocked page
list (`VeAutotuneTestModel.ini`) give an empty .msq: compare the images given to the saver instead.

**Any font.** Linux draws the console in DejaVu Sans, a fifth wider than Segoe UI; the tab's tests run in whatever
font the machine has and assert rules, not pixels of one font (`VeAnyFontTest` stretches the machine's font to known
widths). In the two fonts the tests meet on Windows, Segoe UI and Java's own Arial, a check asks in full; `VeTestFonts`
says by the product's measure of the font where it may ask for less, and runs a check in the console's own look. Whether
a font is wide is a property of the font alone (`VeStatusStrip.widthInSizes`: one size, no hinting): hinted widths jump
with the console's scale and the Graphics, so a decision by pixels changes sides.
[tag:ve_sentence_lines] `VeStatusStrip.fitLines` keeps as many sentence lines as the longest problem needs in a font wider than the console's on Windows, from the arrangement's width, so nothing moves when a problem comes; a pane
narrower than `VeCockpit.STRIP_WHOLE_FROM` keeps the usual lines, because the table needs the height.
[tag:ve_wide_font] In such a font the cell box's detail line takes a second line in place of the offsets, and its band
shrinks further before it is cut. `VeCellGrid.hanging` gives digits that hang below the baseline (Georgia) their room.
[tag:ve_box_fonts] The cell box paints many times a second and takes its fonts from `VeCellTarget.derived`: a
`deriveFont` at every paint fills the heap with soft references.

**Cockpit.** `VeCockpit` holds RPM and load (load in the shown table's unit, room for five RPM digits), one
`VeStatusStrip` card per cylinder (level icon and colours, the name and a bold sentence at 1.45x the label font in
every arrangement, wrapped to two kept lines, more in a wide font, and ending with "..." only beyond them, the measured AFR or lambda as the
largest number of the pane with its target; tooltip, accessible text and Details keep the whole sentence), the
`VeCellTarget` box of each shown table (both in the Both view) with the cell's short status from
`VeCockpit.cellStatus` and one bold detail line between the offsets and the status ([tag:ve_fill_mark] above; the
compact strip leaves out the offsets), then the done / changing / collecting / no data yet counts of the shown tables, counted with the session line
(no data yet in an array of its own, `VeAutotunePane.noDataCounts`: the cells of that look, [tag:ve_cell_need]). The
line's height comes from a fixed text with the largest counts, never from the numbers shown
([tag:ve_fixed_status_height]), and the strip's live column is wide enough for it in two lines;
a line of counts never starts or ends with its separator. A danger card is filled with the level's strong colour
(`Console.Status.disconnected.foreground`) and written in its light one; an action card keeps its tint with a frame
and an edge bar. `VeAutotunePane.Body` picks the arrangement: wide (`VeCockpit.wideFor`, 1100 px at 100 %, and only
when the table keeps every column beside the column, 340 px narrowing to 280 px at 100 %), a column right of the table
over the full body height, with the messages under the table only; narrow, a flat strip above
the table with the cards between the live numbers and a compact target; narrow and low (the strip would leave fewer
than `LOW_ROWS` table rows, as at 1280x720 with 150 %), the cards move to the full width over the table with the
reading on one line and one kept sentence line (every problem fits it whole there, or on the lines a wide font needs),
and the live numbers, target and
counts form a narrow column beside the table. The wide column's live numbers, cards and counts are never cut
(`[tag:ve_cockpit_column_floor]`): open Settings give way first (`VeSettingsSection.kept`). While live tuning or a
preview collects, the floor also keeps a target box (`MIN_TARGET_HEIGHT`, which leaves the cell itself about 60 px at
100 %; short of its full height it leaves the offsets line out); otherwise only the target box is left out when the
column is short. Without cylinders (not connected) the cockpit shows one general card and keeps no room for the
cylinder cards or the counts; the strip then puts the live numbers side by side, so the checklist under it gets the
height. In the target box the cell's status ("Both done - move on", "Collecting"...) is the largest text after the value
(`VeCellTarget.STATUS_SCALE`, bold on its level's band), then where the engine is (`STATE_SCALE`); the neighbours' axis
values use the normal font in the muted colour. With room to spare the column's box grows up to
`TALLEST_TARGET` times its width. In a column card the target
sits stacked under a small "target" caption beside the AFR, bold and smaller than it. In the target box the value has its own band (top, or left in a low wide box) so
the crosshair never crosses a digit, the marker stays whole inside the cell, the value is never larger than the AFR,
and leaning toward a neighbour reads "TOWARD ..." in the accent colour. Messages sit below the table at full width (two
kept lines for live tuning's state and the session line, none for the others: they take lines only while they have
text) and grow without moving the table's top
edge; each area keeps the most lines it took at its present width, so a line that goes at Stop moves nothing
([tag:ve_fixed_status_height]). The result card is the one thing that moves the table at Stop, on purpose; OK gives the
room back. The checklist card
sits above the table and never covers the table's choices or the messages: short of room it scrolls inside, with
"What Start does", "Don't show again" and Hide on its caption row; "How to ride" moves into that row over its sentences
where it fits there, which saves a line. Under both columns stand the lines to know before Start at the full width, each
wrapped to at most three lines ([tag:ve_start_at_once]).
[tag:ve_start_at_once]: Start opens no window and asks nothing, except about VE tables changed since an owed
trim move. It tunes every VE table that can be learned; there is no way to choose them.
`VeLiveWindow.Chooser` is a test seam: the console's own, `EVERY_TABLE`, returns the tables that can be learned, and only
a test's chooser cancels or leaves a table out. What a tuner must know before Start stands on the checklist card
(`VeStartLines`): exhaust leaks, the copy of the tune, what Stop burns, the target at the lowest and the highest load,
and, only in their states, learned trims that Move trims can move, the wait after Stop, and the checklist's item to switch
on "Suspend corrections after VE edits". While a session runs with closed loop on and that setting off, `closedLoopNote`
says it under the table. The card's lines need VE tables: without them nothing can start, and on a low screen at 150 % the
card has just the room for the checklist. The full text (`VeLiveWindow.text`, `whatStartDoesText`) is behind the card's
button **What Start does**, in a window that blocks nothing. Only a live session ends the card for the console run, set in
`beginLive`: a preview leaves it. The card and the result card never show together. Start and Stop are one button and Stop burns, so the
button ignores a second mouse click within 500 ms (`setMultiClickThreshhold`; keys and `doClick()` are not affected), and a
press while Start's own trim read is out does nothing (`startReading`). `applyReading` alone does not tell that: it is also
set for the reads of Move trims and Apply, where Start refuses with the reason. Preview only pressed during that read
drops the Start (`dropStartRead`): the last press wins, and the answer starts nothing. A console or tab closed during
that read starts nothing either; a hidden tab keeps listening until then. The tables are checked again after a
test's chooser, before the "no table" answer, so a table that can no longer be learned is named with its
reason.
[tag:ve_result_card]: the result card (`VeResultCard`, its texts from `VeSessionResult`) stands in the checklist's place
and waits while that one shows. Only the Stop button's own path opens it (`VeAutotunePane.stopLive`, once the Burn
is asked for, which goes out after the last write); a session that ends in any other way gives none. Its numbers are the
To do view's looks (`VeTableCells.Table.need`), counted again at each `refresh()`, and it asks for no proposal. "Look at
these first" comes from the cells `VeLiveSession.summary()` counted at the session limit at Stop (`limitCells()`) and
stays the same until the card closes.
OK, a Start that got through or that waits for an owed trim move, Preview only, a Restore that was sent and every
rebuild of the tables (`configure`) close it; a lost link, a burn, a hand edit, Undo and a cancelled Start or Restore do not. Its height is its own height, less
where the table's choices and first row need the room, and never less than its title row and one line; the rest scrolls
inside, and it takes no part in the choice of the arrangement. "Show" switches to the To do view and outlines the line's
cells, for the second line only those that need more time, not those with no data yet; it is off where the line has none.
The outline (`VeCellGrid.paintOutlines`) covers nothing a cell shows: it is cut around the value and at the squares
of the shape or fill circle and the badge (`VeCellMarks.cutOut`), and leaves the outermost line to the done and changed
frames. "Show" never selects any, so Lock cells does not act on them, and it scrolls only after the tables are laid out. A
`RuntimeException` in any of its steps drops the card and goes to the log.
`VeSessionResultTest` covers the texts, `VeResultCardPaneTest` the card in the pane.
On the dark theme the quieter buttons use the `veAction` style class so
a disabled one reads as disabled. The table's own cell paint, fonts and marks are `VeCellGrid`'s; the cockpit only
reads its steadied aim (`VeCellGrid.steadyAim`, see below), colours, texts and sizes (`readableWidth`, `heightFor`).
`VeCockpitTest` covers the arrangements, the fixed table top, open Settings, the checklist's room, the card texts, the
target per shown table through the chooser's own event and the counts.

[tag:ve_both_done] With two VE tables a done cell's band speaks for both cylinders (`VeBothCells`, called from
`VeCockpit.targets`; display only, and an exception in it leaves the cell's own words). It acts only where the cell's own
status is `VeCockpit.DONE`; every other status, and a tune with one table, keeps its own. The other cylinder's cell is
the one of its own steadied point, and the first that matches wins: no such point, "Rear done, Front not done"; that
cell is done, "Both done - move on" (in every state, also after Stop); live tuning does not write now (preview, paused,
stopped), "Rear done, Front not done"; a lasting reason (see below) keeps the other cylinder from learning,
"Rear done - move on"; its cell needs data a hold brings, "Rear done - hold for Front"; anything else, "Rear done, Front
not done". "hold for" is an allow-list of statuses that fails safe, and it never shows when either cell is in a row of
`VeAutotune.guardedRows`: nobody is asked to hold a high load. The reasons are the latest frame's `VeAutotune.reason`
through `VeBothCells.holdCures`; a new `VeRejectReason` must be classified there
(`VeBothCellsTest.everyReasonIsClassified`).
`VeAutotunePane.BothCylinders.lasting` puts them in the card's words: the wait for the wideband is
`VeAutotunePane.widebandWaits`, shared with the card, and a fuel or ignition cut is asked before it, because a cut makes
the wideband read out of range; a table that cannot be learned is asked before "not tuned in this session", because
`VeLiveSession.writable` is false for both. With one table on screen the bold row says what the other cylinder's cell
needs ("Front: Wants +3.0 % · data 40 %") or the lasting reason; it takes the place of the cell's own line, so nothing in
the box moves, and a narrow box never leaves out the name (`VeCellTarget.fittedOther`) and takes the short band before
it cuts one. A reason from the frames of the moment (the wait for the wideband, and every `VeAutotune.reason` a hold does
not cure) lasts only once it stood for `VeAutotunePane.LASTING_SECONDS` (3 s) without a break, on `statusClock`: a
wideband may drop out for a second, and right after a write one reading may name the new VE. `BothCylinders.count` counts
it for each table at every `showFrames`, by the newest frame; another such reason goes on counting, a refresh without
one starts from zero. While the tab's own write is on its way, a VE of the ECU that differs from the table's is no
reason. A table that is not tuned in this session or cannot be learned, and a cell that lies wholly in the lugging zone,
count at once.

**Steadied target box.** The target box shows `VeSteadyAim`, fed with every frame of `showFrames` and its frame time;
the table's tracer and dashed outline keep the raw aim of `setPoint` (the box's TIP says the table's ring is not
steadied). Nothing learned or written reads it. It keeps the last `REGION_SECONDS` (10 s) of points, a second,
display-only window beside the engine's on purpose, and its own average (`DISPLAY_SECONDS`, 0.3 s, restarted after a
gap over `VeAutotuneEngine.MAX_GAP` or a frame back in time); it never reads the averaged hold point
([tag:ve_hold_average]), so no display tuning can change a write. The box's cell, state and named neighbour come from
the points' median, kept against bands widened by the wander (half the P10-P90 range in bins; the plain
bands for the first second after a start) and capped (`VeCellAim.MAX_HYSTERESIS`, `MAX_LEAN_HYSTERESIS`), so a point
back at the cell centre always reads ON CELL. When the average leaves the median by more than four times the wander
(0.1 to 0.55 bins) the region starts again from the last half second and for `HOLD_SECONDS` the box follows the
average with half the old wander as band. From the synthetic idle's full wander (`VeSteadyAimTest`, 281 moves of one
cell per frame rate, up and down, in RPM and load, from anywhere within 0.35 bin of a cell centre) 90 % of the moves
show within 0.4 s after the move ends, 6 % take longer than 0.5 s and the slowest about 1.1 s, at 9, 20 and 25 Hz.
More than 60 % of the points in a neighbour switch the cell. The ring covers the middle 80 % of the points, clipped to
the box; each neighbour that holds at least 10 % of the points is "touching": its edge of the box gets an accent bar
that scales with the box, its label is bold in the accent colour, and the state reads "ON CELL - touching 1125 rpm",
or "touching 900 and 1125 rpm" for both sides. On an axis that TOWARD names, a touch of the other side is not put in
words. One neighbour holding about as many points as the cell reads "BETWEEN 1000 and 1125 rpm" ("BETWEEN CELLS" on
both axes), with BETWEEN's grey dot. In the tight strip the cell's own RPM and load stay in the caption before the
wander's words: `VeCellAim.shortStateText` ("ON CELL", "TOWARD 1250 rpm", "BETWEEN CELLS") goes first, and the state
row under a wider box takes the short words where the whole ones would be cut. The edge labels keep room for the bold
font. At a synthetic wandering idle the box changes its cell under 2 and its first word under 6 times a minute,
against several hundred times raw.

**Calm crosshair.** The crosshair is drawn at one point, `VeSteadyAim.Drawn`: the box's own exponential average of
every frame with `CROSSHAIR_SECONDS` (0.5 s, counted in seconds, each reading held until the next), never the median,
so it does not swap places when the steadied aim counts a move. `VeCockpit.targetOf` hands it on with the target
(`Target.withDrawn`); a target without it (no point, tests that build one) is drawn as given. `VeCalmAim`, one per
shown target in `VeCellTarget`, carries it to each paint on the display's clock: the frames' clock is put on the
display's by the smallest delay a frame came with (`DELAY_CREEP` lets it grow slowly), and where a new batch of frames
moves the curve, the crosshair takes it over within `CATCH_SECONDS` instead of jumping. Its place is kept in table
positions: when the shown cell changes to a neighbour (diagonal too), the field's picture (the dashed on-cell shape of
the new and the old cell, the ring, the crosshair) slides there in `SLIDE_SECONDS` (0.25 s), so the crosshair crosses
the field's edge in one movement; a change of more cells at once, of the axes or after a restart of the steadied
point snaps. The caption, the value, the neighbour labels, the edge bars and the status change at once; the cell shown
is the steadied aim's, frame for frame. While a slide runs, or the glide's next tick would move the crosshair
`VeCellTarget.ARRIVED_PIXELS` (half a pixel) or more, a Swing timer ticks `GLIDE_PER_SECOND` (30) times a second. The
rest of a glide too small for that goes on with each batch of frames, so ordinary engine jitter, whose newest reading
always lies a few pixels away, does not keep the timer running. A tick or a new frame that leaves the crosshair on its
pixel, with no slide and no new words, repaints nothing. The timer runs only while the pane allows it
(`VeAutotunePane.boxGlides`: tab shown, fresh live data, collecting or live tuning) and the box can be seen
(`VeCellTarget.canBeSeen`: neither it nor a parent hidden, as the layout does with Settings open on a low screen, and
the window not minimised); it stops at Stop, without data, on a hidden tab, a lost link, a closed window
(`removeNotify` too). The state words change once new words held `WORDS_HOLD` (0.3 s), at most
every `WORDS_GAP` (0.5 s); the offsets line is rounded to `VeCellAim.Axis.offsetStep` (10 rpm, 0.5 of a one-decimal
load, 0.05 of a two-decimal one), never a signed zero, and refreshed at most every `OFFSETS_GAP` (0.7 s). A
new cell updates both lines at once; so do words for a point past the cell's edge or outside the table, which never
wait, and the offsets come with them. The status line and the detail line are not slowed; the accessible text carries the offsets line as the box
shows it (rounded and calmed) and the box's tooltip is its fixed explanation. [tag:ve_box_colour] The shown cell's
colour fills only the value's band; the field and the box frame keep `CalibrationColorPalette.middle()`, so a change
of cell changes the colour of that band alone (`VeCellTarget.WHOLE_BOX_FILL` brings the whole-box fill back). The value's
ink follows the band's colour, the field's marks the field's. `VeCalmCrosshairTest` covers each part at 9 and 25
frames a second on a fake clock, the timer's rest under jitter and while the box cannot be seen, the idle states of
the pane's timer and the band colour in both looks.

Keep display smoothing independent of sample acceptance and fuel changes. The readout
and crosshair deliberately lag the current poll. Use raw readings for warnings and
analysis. Supply filter verdicts to `VeFilterRow` and cell categories to `VeSessionResult`
so repainting or changing the display rate cannot advance tuning state.
`VeCellMemory` records display marks only. Its fallback key is shared when neither
MCU ID nor VIN is available, so a mark cannot establish ECU identity or confirm a write.
