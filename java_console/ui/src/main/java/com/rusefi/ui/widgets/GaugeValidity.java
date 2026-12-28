package com.rusefi.ui.widgets;

import com.opensr5.ini.IniFileModel;
import com.rusefi.core.SensorCentral;
import com.rusefi.core.SensorSubscription;
import com.rusefi.io.ConnectionStatusLogic;
import com.rusefi.ui.ViewSettings;

import javax.swing.*;
import java.awt.*;

/**
 * [tag:sensor_gauge_validity] Sensor validity is live data, independent of the gauge title and scale.
 * Paint after the gauge's children, outside any cached dial artwork. No extra component intercepts
 * mouse events or changes the gauge's layout. Owners must forward their active state and cleanup.
 */
public final class GaugeValidity {
    private final JComponent component;
    private final ViewSettings settings;
    private final String channel;
    private final SensorCentral.ResponseListenerToken token;
    private final Runnable settingsListener = this::applySettings;
    private final ConnectionStatusLogic.Listener connectionListener = connected -> {
        if (!connected) {
            setInvalid(false);
        }
    };
    private volatile boolean invalid;
    private volatile boolean enabled;
    private volatile boolean active = true;
    private volatile boolean disposed;

    public GaugeValidity(ViewSettings settings, IniFileModel ini, String valueChannel, JComponent component) {
        this.component = component;
        this.settings = settings;
        channel = findChannel(ini, valueChannel);
        component.putClientProperty(GaugeValidity.class, this);
        if (channel != null) {
            token = SensorCentral.getInstance().addListener(this::readValue, new SensorSubscription(channel));
            settings.addListener(settingsListener);
            ConnectionStatusLogic.INSTANCE.addListener(connectionListener);
            applySettings();
        } else {
            token = null;
        }
    }

    static String findChannel(IniFileModel ini, String valueChannel) {
        if (ini == null) {
            return null;
        }
        return findOutput(ini, valueChannel + "Valid");
    }

    private static String findOutput(IniFileModel ini, String name) {
        for (String channel : ini.getAllOutputChannels().keySet()) {
            if (channel.equalsIgnoreCase(name)) {
                return channel;
            }
        }
        for (String channel : ini.getExpressionOutputChannels().keySet()) {
            if (channel.equalsIgnoreCase(name)) {
                return channel;
            }
        }
        return null;
    }

    private void readValue() {
        // Missing data is NaN, not false. A configured but unread validity bit is not an error.
        setInvalid(SensorCentral.getInstance().getValue(channel) == 0);
    }

    private void setInvalid(boolean invalid) {
        if (this.invalid != invalid) {
            this.invalid = invalid;
            component.repaint();
        }
    }

    private void applySettings() {
        enabled = settings.isGaugeValidityShown();
        updateActive();
    }

    public void setActive(boolean active) {
        this.active = active;
        updateActive();
    }

    private void updateActive() {
        if (token != null && !disposed) {
            token.setActive(active && enabled);
            if (active && enabled && ConnectionStatusLogic.INSTANCE.isConnected()) {
                readValue();
            }
        }
        component.repaint();
    }

    public void remove() {
        disposed = true;
        if (token != null) {
            token.remove();
            settings.removeListener(settingsListener);
            ConnectionStatusLogic.INSTANCE.removeListener(connectionListener);
        }
        component.putClientProperty(GaugeValidity.class, null);
        component.repaint();
    }

    static boolean isInvalid(JComponent component) {
        GaugeValidity state = (GaugeValidity) component.getClientProperty(GaugeValidity.class);
        return state != null && !state.disposed && state.active && state.enabled && state.invalid;
    }

    static void paint(JComponent component, Graphics graphics) {
        if (!isInvalid(component) || component.getWidth() < 20 || component.getHeight() < 20) {
            return;
        }
        Graphics2D g = (Graphics2D) graphics.create();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            Font font = UIManager.getFont("Label.font");
            if (font == null) {
                font = new Font(Font.SANS_SERIF, Font.BOLD, 14);
            }
            float size = Math.max(10, Math.min(24, Math.min(component.getWidth() / 6f, component.getHeight() / 5f)));
            g.setFont(font.deriveFont(Font.BOLD, size));
            FontMetrics metrics = g.getFontMetrics();
            int width = metrics.stringWidth("Invalid") + 16;
            int height = metrics.getHeight() + 6;
            int x = (component.getWidth() - width) / 2;
            int y = (component.getHeight() - height) / 2;
            g.setColor(GaugeStyle.cardBottom());
            g.fillRoundRect(x, y, width, height, 8, 8);
            g.setColor(GaugeStyle.danger());
            g.drawRoundRect(x, y, width, height, 8, 8);
            g.drawString("Invalid", x + 8, y + 3 + metrics.getAscent());
        } finally {
            g.dispose();
        }
    }
}
