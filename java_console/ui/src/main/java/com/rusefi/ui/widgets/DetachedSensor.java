package com.rusefi.ui.widgets;

import com.opensr5.ini.GaugeModel;
import com.opensr5.ini.IniFileModel;
import com.rusefi.core.Sensor;
import com.rusefi.core.preferences.storage.Node;
import com.rusefi.ui.UIContext;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.*;
import java.awt.*;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.MouseEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.util.Collections;

/**
 * A movable, always-on-top gauge window with a shared hover-to-close affordance. It shows the
 * gauge the way its slot did: round as a circular window, text and bars as a rounded card, with
 * the slot's scale settings.
 */
public class DetachedSensor {
    private static final String NAME = "name";
    private static final String WIDTH = "width";
    private static final String HEIGHT = "height";
    private static final String DISPLAY = "display";
    public static final int DEFAULT_WIDTH = 320;
    public static final String XPOS = "xpos";
    public static final String YPOS = "ypos";

    private final JPanelWithListener gaugeWrapper = new JPanelWithListener(new BorderLayout());
    private final JFrame frame;
    private final DetachedGaugePanel content;
    private String gaugeName;
    private final GaugeDisplayKind kind;
    private GaugeScaleOverrides overrides;
    @NotNull
    private final UIContext uiContext;
    private boolean closed;

    public DetachedSensor(UIContext uiContext, String gaugeName, int width) {
        this(uiContext, gaugeName, GaugeDisplayKind.ROUND, GaugeScaleOverrides.NONE, new Dimension(width, width));
    }

    /**
     * @param kind how the slot showed the gauge; a live graph, which is not a gauge body, opens round
     * @param size window size; null for the kind's default
     */
    public DetachedSensor(UIContext uiContext, String gaugeName, GaugeDisplayKind kind, GaugeScaleOverrides overrides,
                          @Nullable Dimension size) {
        this.uiContext = uiContext;
        this.kind = kind == null || kind == GaugeDisplayKind.LIVE_GRAPH ? GaugeDisplayKind.ROUND : kind;
        this.overrides = overrides == null ? GaugeScaleOverrides.NONE : overrides;
        boolean round = this.kind == GaugeDisplayKind.ROUND;
        frame = createFrame();
        content = new DetachedGaugePanel(gaugeWrapper, this::close, shape -> {
            if (frame.getGraphicsConfiguration().getDevice().isWindowTranslucencySupported(
                    GraphicsDevice.WindowTranslucency.PERPIXEL_TRANSPARENT)) {
                frame.setShape(shape);
            }
        }, DetachedGaugeHover.SHARED, round);
        this.gaugeName = gaugeName;
        updateTitle();
        SensorGauge.createGaugeBody(uiContext, gaugeName, gaugeWrapper, this::onChange, Collections.emptyList(),
            this.kind, this.overrides);
        if (size == null) {
            Component display = gaugeWrapper.getComponentCount() == 0 ? null : gaugeWrapper.getComponent(0);
            size = round || display == null ? new Dimension(DEFAULT_WIDTH, DEFAULT_WIDTH) : display.getPreferredSize();
        }
        content.setPreferredSize(DetachedGaugePanel.clampSize(round, size.width, size.height, frame));
        frame.setContentPane(content);
        frame.setMinimumSize(DetachedGaugePanel.minimumSize(round));
        frame.pack();
        uiContext.DetachedRepositoryINSTANCE.add(this);

        frame.setDefaultCloseOperation(JFrame.DO_NOTHING_ON_CLOSE);
        frame.addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent event) {
                close();
            }

            @Override
            public void windowClosed(WindowEvent event) {
                close();
            }
        });
        frame.addComponentListener(new ComponentAdapter() {
            @Override
            public void componentMoved(ComponentEvent event) {
                savePosition();
            }

            @Override
            public void componentResized(ComponentEvent event) {
                savePosition();
            }
        });
    }

    private static JFrame createFrame() {
        GraphicsDevice device = GraphicsEnvironment.getLocalGraphicsEnvironment().getDefaultScreenDevice();
        GraphicsConfiguration configuration = device.getDefaultConfiguration();
        // Use an alpha-capable configuration for smooth transparent edges where
        // available. Native window shaping also works without per-pixel alpha.
        if (device.isWindowTranslucencySupported(GraphicsDevice.WindowTranslucency.PERPIXEL_TRANSLUCENT)) {
            for (GraphicsConfiguration candidate : device.getConfigurations()) {
                if (candidate.isTranslucencyCapable()) {
                    configuration = candidate;
                    break;
                }
            }
        }
        JFrame frame = new JFrame(configuration);
        frame.setUndecorated(true);
        // Undecorated NORMAL windows still receive a rectangular compositor
        // frame/shadow on WSLg. POPUP bypasses that frame (X11 override-redirect).
        frame.setType(Window.Type.POPUP);
        frame.setAlwaysOnTop(true);
        frame.getRootPane().setWindowDecorationStyle(JRootPane.NONE);
        frame.getRootPane().setOpaque(false);
        if (configuration.isTranslucencyCapable()
                && device.isWindowTranslucencySupported(GraphicsDevice.WindowTranslucency.PERPIXEL_TRANSLUCENT)) {
            frame.setBackground(new Color(0, 0, 0, 0)); // [tag:fixed_color] transparent window
            // Swing clears its translucent back buffer to the root's background.
            // FlatLaf supplies an opaque theme color even for a non-opaque root,
            // which otherwise leaves a pale halo behind the antialiased rim.
            frame.getRootPane().setBackground(frame.getBackground());
        } else {
            frame.setBackground(GaugeStyle.detachedBackground());
        }
        frame.addPropertyChangeListener("graphicsConfiguration", event ->
            SwingUtilities.invokeLater(() -> restoreTransparency(frame)));
        return frame;
    }

    private static void restoreTransparency(JFrame frame) {
        if (!frame.isDisplayable() || frame.isOpaque()) {
            return;
        }
        GraphicsConfiguration configuration = frame.getGraphicsConfiguration();
        if (!configuration.isTranslucencyCapable() && configuration.getDevice()
                .isWindowTranslucencySupported(GraphicsDevice.WindowTranslucency.PERPIXEL_TRANSLUCENT)) {
            // X11 can replace the alpha visual with the destination screen's
            // opaque default when moving between monitors. Reapply transparency
            // after that peer change so AWT selects an alpha-capable visual.
            Color background = frame.getBackground();
            frame.setBackground(new Color(background.getRGB()));
            frame.setBackground(background);
        }
    }

    private void savePosition() {
        if (!closed) {
            uiContext.DetachedRepositoryINSTANCE.saveConfig();
        }
    }

    private void close() {
        if (closed) {
            return;
        }
        closed = true;
        content.dispose();
        gaugeWrapper.removeAllChildrenAndListeners();
        uiContext.DetachedRepositoryINSTANCE.remove(this);
        frame.dispose();
    }

    public void show(MouseEvent event) {
        show(event.getLocationOnScreen());
    }

    public void show(Point screenLocation) {
        frame.setLocation(screenLocation);
        frame.setVisible(true);
    }

    public void onChange(String gaugeName) {
        this.gaugeName = gaugeName;
        // Scale settings were chosen for the previous channel.
        overrides = GaugeScaleOverrides.NONE;
        updateTitle();
        savePosition();
    }

    private void updateTitle() {
        IniFileModel iniFile = uiContext.iniFileState.getIniFileModel();
        GaugeModel gaugeModel = iniFile == null ? null : iniFile.getGauge(gaugeName);
        frame.setTitle(gaugeModel == null ? gaugeName : gaugeModel.getTitle());
    }

    public void saveConfig(Node child) {
        child.setProperty(NAME, gaugeName);
        boolean round = kind == GaugeDisplayKind.ROUND;
        child.setProperty(DISPLAY, kind.getKey());
        child.setProperty(WIDTH, round ? Math.min(frame.getWidth(), frame.getHeight()) : frame.getWidth());
        child.setProperty(HEIGHT, round ? Math.min(frame.getWidth(), frame.getHeight()) : frame.getHeight());
        overrides.writeTo(child);
        child.setProperty(XPOS, frame.getLocation().x);
        child.setProperty(YPOS, frame.getLocation().y);
    }

    public static void create(UIContext uiContext, Node child) {
        String gaugeName = child.getProperty(NAME, Sensor.RPMGauge.name());
        GaugeDisplayKind kind = GaugeDisplayKind.lookup(child.getProperty(DISPLAY, GaugeDisplayKind.ROUND.getKey()));
        int width = child.getIntProperty(WIDTH, DEFAULT_WIDTH);
        int height = child.getIntProperty(HEIGHT, width);
        int xpos = child.getIntProperty(XPOS, 0);
        int ypos = child.getIntProperty(YPOS, 0);
        DetachedSensor sensor = new DetachedSensor(uiContext, gaugeName, kind, GaugeScaleOverrides.read(child),
            new Dimension(width, height));
        sensor.frame.setLocation(xpos, ypos);
        sensor.frame.setVisible(true);
    }

    JFrame getFrameForTests() {
        return frame;
    }
}
