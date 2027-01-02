# Console (Java/Swing) Notes

Swing invariants, headless tests, keyboard shortcuts, themes and Java version constants.

### Sensor gauge validity

`GaugeValidity` [tag:sensor_gauge_validity] matches `<output channel>Valid` case-insensitively
against the loaded INI's scalar/bit and expression output channels. Firmware bits use the measured
output's name (`RPMValue` → `RPMValueValid`). Derived displays declare corresponding INI
expressions (`selectedAfrLambda1Valid = { lambdaValueValid }`), so the Tuner needs no
sensor-specific alias table. Renaming a bit must preserve its position in `output_channels.txt`.
CLT and IAT reuse their existing error bits: `coolantValid = { isCltError ? 0 : 1 }` and
`intakeValid = { isIatError ? 0 : 1 }`. Use numeric ternary results: live output evaluation
does not support bare boolean negation as a numeric expression. Their unit-converted gauge channels also need
`coolantTemperatureValid` and `intakeTemperatureValid` aliases. An error indicator
alone does not provide the `<output channel>Valid` name required by the gauge.
Do not infer validity from gauge titles, `Active` expressions, tune settings, or cached channels
that the current INI does not declare. Zero means invalid; unread (NaN) means unknown.
`GaugeScale` resolves thresholds from tune settings, not live output frames. Keep validity out
of INI scale expressions: unresolved live flags would discard the normal danger thresholds.

The View menu's **Show invalid gauge overlays** preference applies to dashboard, detached,
Tuning-strip and calibration-dialog gauges. Its subscriptions follow each owner's active state
and are removed on replacement or destruction. Use frame callbacks, not change-only callbacks:
a disconnect clears the overlay, and the same zero flag in the next frame must restore it.
Paint after children and outside the circular gauge's artwork cache so a validity-only change
repaints the overlay without changing the title, units, numeric value, or cached dial.

`LogChart` applies the same case-insensitive `<channel>Valid` convention through
`LogValidity`. The INI supplied when opening the log maps `[Datalog]` labels back to
channel identifiers: `CLT` is `coolant`, and `Valid: Rpm` is `RPMValueValid`.
Computed validity outputs are not recorded by `SensorLogger`; evaluate their INI
expressions using recorded dependencies (e.g. `coolantValid` uses `Error: CLT`).
Never substitute live ECU readings or tune/PC defaults for missing log inputs.
Recorded validity columns take precedence; cycles and missing inputs remain unknown.
Without an INI, literal column-name matching still works. Derived results are cached
per visited sample for the immutable log. Explicit zero flags mask display samples as NaN before smoothing and
pixel-column aggregation, so neither operation bridges invalid intervals. Missing or
unknown validity flags leave samples visible. This is display-only: statistics, scales,
and exports still use the recorded values. The dashboard overlay preference does not
control log traces.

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

### Tuning editor units

For a conditional array scale, `ArrayIniField.getMultiplier()` can represent
the first branch even when the tune selects the second. Resolve scale and
translation against the same main settings image as the axis and limits,
including when the data comes from a secondary page. The displayed value
is `(raw + translate) * scale`. The offset passed to
`ConfigurationImage.setScalarValue` is therefore `translate * scale`.
PC variable defaults already use display units. Check the stored bytes
after an edit, since matching labels and limits alone can hide a unit error.

`TuningBins` keeps the conversion local to the editor. The target table uses
the same bytes for lambda (`raw / 147`) and gasoline-scale AFR (`raw / 10`).
Switching units can put a stored value outside the new display limits. Clamp
only edited cells, and compare reference values in the current display units.
Displayed decimals can be coarser than one stored step (lambda shows 0.01, a
step is 1/147), so table copy uses `TuningBins.copyText`, not the cell text.
For the live marker, convert a plain ECU channel to the axis units once;
an expression channel such as `afrTableYAxisDisplay` already converts it.

`CalibrationFieldFactory.displayField` resolves a scalar's scale and offset
for the editor while keeping the original INI field for tune I/O. Compare
stored bytes when reporting edits: 99 and 100 km/h both display as 62 mph
at zero decimal places. A selector on the current page, such as the target
table load override, can also change the conversion for an open editor.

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

The [operator guide and bench checklist](../ve-autotune.md) cover preview, live writes and reports.

See the [feature audit and replay checks](../../java_tools/autotune-replay/README.md#feature-audit-against-ve-autotune)
for the reference coverage and the session boundaries that intentionally differ.

Keep reusable analysis in `com.rusefi.autotune` in `:models`. Its tests run with
`bash gradlew :models:test --tests 'com.rusefi.autotune.*'` without the Swing console
or a connected ECU. Replay and the Swing tab share `AutotuneSession`. Replay remains read-only.
[Build 16](https://github.com/benassi124/rusefi/pull/1) was adapted from
`54574b5b1b08`. Keep the existing replay fixtures pinned. The read-only
Both tab combines two compatible snapshots through VeJointNeed. It has no
bank index in the writer. VeStatus.OnTarget times the cylinder colour
independently of the Done classification. Locked fits use the verified trim
and never enter proposals. A retained fit survives a hand edit as display
evidence only and is discarded on unlock.

The grid reads proposals and hit counts from immutable snapshots, with rows reversed
only for display. The grid marker follows the newest poll. The cockpit crosshair
uses VeSteadyAim on each poll to damp jitter near bin boundaries and resets when
the feed stops. Readings and rejection
reasons follow the latest judged point, which can lag behind while the engine waits
for wideband data. Collecting never writes a tune. Pause and let the delayed
samples settle before confirming Apply. Review uses the selected banks for ride
data. The changed cells tab shows the complete proposal, including trim-only cells.
Tuning owns the working image, undo grouping and RAM uploads. A proposed edit
is confirmed only once the ECU RAM image matches. Manual upload mode requires
Write to ECU in Tuning. Preview Apply requires a separate Burn of the working tune.

When LTFT correction is enabled the live grid and Review plan share a verified
secondary-page read. The link queue reads at most once every two seconds in
steady state. Reads expire five seconds after the request. Disconnects, stale
feeds, a new ECU boot and pending loads invalidate the request and its data.
The grid labels missing trim data and Review plan waits for verification.
Offline reviews use supplied working pages, which cannot establish ECU state.

With LTFT enabled both banks participate in the trim transfer even when ride
data for one is excluded. Moving trims requires a stopped engine, automatic RAM
uploads, a local USB serial number and a firmware signature. Store records under
`~/.rusefi/ve-trims`, keyed by USB serial and checked against firmware and VE
layout. Save before the first edit. Re-read trims and verify the intermediate VE
in RAM before clearing, then verify the clear before the final upload. Undo
restores VE only. The intermediate and final edits share an undo step.

On reconnect, inspect verified data first. Resuming a partial move or clearing
returned trims needs explicit confirmation and a fresh check on the same link.
Only an acknowledged main-page Burn records burned VE. The trim save command
is separate and its acknowledgement does not prove flash contents. A changed
connection invalidates callbacks even before the timer ticks. Live lean rescue
monitors negative trims by default. Clearing individual LTFT cells requires
opt-in at each Start. The link rechecks eligibility before sending and verifies
read-back before requesting the separate LTFT save. Cockpit smoothing affects
only the displayed readings. Sampling and tuning use unsmoothed values.
The dashboard derives the effective AFR or lambda target from the first active
table's temperature corrections. Details preserves the original table target.

Live tuning requires confirmation of the selected banks and starts a new sample queue.
The shared cockpit shows both banks while the selected table supplies the load
units. The grid, target and To Do counts use the same snapshot. Cell evidence
shows the share of full blending weight. The quarter-circle indicator tracks
the live writer's hold weight. Reaching 100% still leaves other write checks.
The threshold can be crossed in the tick that sends the edit. Display the
writer’s pending VE for that cell until RAM confirms it. Polling the previous
frame cannot predict that crossing. Never delay the writer for a repaint.
Data shows each contributing reading's full steady duration since the last
change. Cleared cells show zero and untouched empty cells stay blank. Error
waits for minimum fresh weight after a write even when blending retains older data.
Only RAM-confirmed live and Apply changes create persistent touched marks.
Marks are keyed by ECU identity and VE field, checked against axes and current
VE, and kept separate from session evidence. Without a UID or VIN the marks
share a fallback identity. The Done badge takes precedence over Touched.
VeCellNeed classifies the displayed error against its band. A temporary hold can
block a write while the cell still needs work. Paired guidance uses each bank's
own steadied point. Never ask for a hold in either bank's guarded rows. Lean
warnings use the interpolation weights at the actual lean reading.

After Stop, VeTableView overlays the stopped readings on the empty preview
until collection starts. Current locks take precedence. The result card and
highlights follow the displayed categories for banks selected in the run.
Session-limit membership and residual error stay fixed at Stop. The overlay
must never supply evidence to Apply or the next live session.
Flagged fuel tracks additions already in VE across compatible table rebuilds.
Account for Apply and trim moves only after RAM confirmation. A suspended preview
can reuse collected readings on the same link and INI after RAM matches again.
Pass hand edits through TuneChange first. A new subscription starts paused and
must ignore late trim reads from the previous subscription. Check queued polls
for ECU restarts even when hiding the tab to invalidate stale Burn and Restore.
An edit confirmed after its live upload deadline requires another Start.
Outside live tuning the grid uses Autotune.shownProposal so it agrees with Apply
when retained data suggests a removal before fresh readings confirm it.
Keep done-cell hysteresis disabled in production. DoneHoldTest demonstrates
that retaining the old data can delay an addition when a rich cell turns lean.

DelayParityTest compares simulated live writes, timing, statuses and cell
statistics against the ve-autotune traces in the models test resources under
`com/rusefi/autotune/delay-parity`. Keep these inputs independent of the engine
under test. The one-millisecond perturbation test checks trace sensitivity.

Details reports feed rate from poll timestamps and resets it on resubscription.
Only a full sensor log warrants the warning about polling every channel.
Subscribe to isTuningNow only when declared in the INI. Treat it as diagnostic
only while closed loop or coasting fuel cut updates the flag. Preview freshness
uses poll arrival time because EDT processing can lag behind the link. A late
final upload cannot enable Burn or Restore after the confirmation deadline.
The trim recovery record follows RAM-confirmed VE edits in memory. Checkpoint
it at Stop so subsequent Burn can recognize the moved trims even when live
tuning has moved VE far from the original table. The connection that started
the recovery owns its result, even if the final poll sees another connection.
A queued trim clear rechecks the working image and RAM at dispatch. On resume,
require new LTFT proof even when the preview reuses collected VE evidence.
A link replacement or structural tune change ends live authorization.
When Start matches a recorded move, Restore needs fresh proof of cleared
or returned trims. For returned trims remove their contribution from hand
edits to avoid counting fuel twice. Block Restore on ambiguous proof.
For a move after Stop, capture the verified trim page before unsubscribing
the preview at Start. LiveTuning.followMove accepts one successful Apply
whose full result matches the plan on the original link. StartFuel folds
the original trims into the hand-edit-aware baseline. Require fresh zero
trims at confirmation and submission. A different image, a second move,
lean rescue or a previous move at Start invalidates this path. These
restrictions keep the existing trim recovery record unambiguous. See
VeLivePaneReferenceTraceTest.restoreFuelAfterConfirmedApply.
A failed recovery record save must leave the connection eligible to retry.

A monitored bank keeps its Done cells in the cockpit totals. Its other cells
are excluded from the live To Do counts. The session report includes only
banks selected for writing.
The CSV freezes start and confirmed stop RAM while the result card can
refresh its counts. Keep the delayed sample verdict separate from the live
position. Missing CAN wideband readiness bits block that bank during live
tuning. Offline logs can omit the bits and analog widebands bypass this check.

The Before you start tab and confirmation share the learner’s target values and
wideband readiness checks. Start snapshots the main and working secondary pages
before automatic edits and saves a named restore point asynchronously. Save
failure warns the operator without stopping the run. Restore compares actual
restore bytes against RAM and reports the largest VE reduction. If an engine
previously confirmed stopped may be running after confirmation, review again.

LiveWriter groups automatic VE edits through Tuning. Grouped uploads use exact
byte ranges because bulk uploads include nearby unchanged bytes and the firmware
detects a rear VE write by address. LiveSession uses the original
VE for cumulative limits, the sample clock for delayed readings and the monotonic
request time for LTFT freshness. KeepArmed rechecks the same RAM bytes on the link
thread and drains late answers before releasing the link. Switching console tabs
keeps the same feed and polling timer during live tuning or sample collection.
Swing can dispose an already hidden pane without a showing change, so also watch
displayability. Closing the pane, losing fresh data or changing the connection
ends the run. Stop does not undo changes
or cancel an upload already sent. A separate timer watches that last upload even
when the tab is hidden. Restore starting VE reuses the live undo group only when
the working image and RAM still match the confirmed result on the original link.
LiveTuning.restore rejects active and pending writes even after Stop. RAM can
still hold the starting bytes while the first upload is on its way, so comparing
those bytes alone can falsely confirm a restore.
Only an operator Stop requests an automatic Burn of outstanding live edits.
The original upload deadline still applies while stopping. Interruptions and
Restore never request Burn. A mid-run Burn pauses writes until Tuning finishes.
Only the ECU's main-page acknowledgement settles it. A falling ECU uptime or
a new LTFT load invalidates the result and ends live writing.

TuneChange classifies a synced edit before reusing evidence. VE hand edits clear
the edited cells and their interpolation neighbors and become those cells' new
restore values. Incompatible settings end the run. Right-click a grid cell to
lock automatic corrections. Locks carry into live tuning and the confirmed result.
Reset discards them. The Session result tab uses the snapshot at Stop and its
Show actions outline cells in storage coordinates mapped to reversed grid rows.
The dashboard reports sustained lean operation across all banks. This warning
does not inhibit writes. LiveReferenceTraceTest compares simulated runs with
the original decision traces at both the 2% and 5% deadbands. VeKeepArmedLinkTest
uses a simulated serial stream to exercise ordering and timeout recovery.

The INI supplies the initial filter thresholds. Drain buffered polls before changing
them so the new threshold only affects future readings. Reset clears evidence and
keeps the thresholds for the same INI. In VE limits, Use limits validates the
whole set before saving and recalculating offers from existing evidence.
Per-update and session limits distinguish adding and removing fuel at high load.
During live tuning only the leave-alone band is editable. Use band or Enter
applies the validated value. A lean cell in a guarded row still uses at most
0.5% tolerance. Restore disables the entire panel.
High-load thresholds
follow the displayed axis units. Lugging settings use kPa for MAP-based tables.
Replay continues to use defaults. Run the UI tests with
`bash gradlew :ui:test --tests 'com.rusefi.ui.widgets.tune.Ve*'`.

Each subscription owns its queue. Stamp collection state and acquisition time at the
poll boundary so Start/Pause cannot reclassify buffered readings. The EDT drains the
batch outside the queue lock. Preserve remote acquisition intervals across network
bursts. Queue overflow and resubscription start a fresh timing segment to avoid
interpolating across lost readings. A paused tab releases its feed when hidden and retains
its evidence. Reset, changed link, disconnect, RAM mismatch or a different working tune
discards the delayed session. A fresh session starts paused.

The active INI maps can share a target table while using distinct measured mixture and EGO
channels. The VE and target load axes can also follow different output channels. Evaluate
array scale expressions against the same tune as the live readings. The default array
multiplier can represent lambda while the connected ECU reports AFR.
Use the current poll's resolved channel map on the connection thread for analysis.
The general sensor cache retains old values when a channel is missing from a poll.

Keep display smoothing independent of sample acceptance and fuel changes. The readout
and crosshair deliberately lag the current poll. Use raw readings for warnings and
analysis. Supply filter verdicts to `VeFilterRow` and cell categories to `VeSessionResult`
so repainting or changing the display rate cannot advance tuning state.
`VeCellMemory` records display marks only. Its fallback key is shared when neither
MCU ID nor VIN is available, so a mark cannot establish ECU identity or confirm a write.
