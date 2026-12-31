package com.rusefi.autotune;

import com.opensr5.ConfigurationImage;
import com.opensr5.ini.IniFileModel;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Tracks which ECU trim readings the session can use for corrections and Restore. The consumer thread owns this
 * state and sends immutable read requests to the link thread.
 */
public final class LiveTrims {
    private static final long REFRESH_MS = 2000;
    private static final long MAX_AGE_MS = 5000;
    private final LtftTrims layout;
    private final LtftTrims.Proof proof = new LtftTrims.Proof();
    private final ConfigurationImage baseline;
    private final List<Autotune> tables;
    private final String unsupported;
    private Map<String, Double> latest = Collections.emptyMap();
    private Request pending;
    private long nextRead = Long.MIN_VALUE;
    private long expires;
    private double[][][] verified;
    private String problem = "Waiting for live LTFT status";

    LiveTrims(IniFileModel ini, ConfigurationImage baseline, List<Autotune> tables) {
        this.baseline = baseline;
        this.tables = tables;
        layout = LtftTrims.of(ini);
        unsupported = layout == null ? "LTFT page unavailable"
            : !LtftTrims.veUsesFuelingLoad(ini, baseline) ? "VE and LTFT use different load axes" : null;
    }

    /** Separate reads for a move never reuse the grid cache. */
    public Request page() {
        return new Request(layout, 0);
    }

    public double[][][] parse(byte[] bytes) {
        return layout.parse(bytes, baseline.getByteOrder());
    }

    public void channels(Set<String> names) {
        Collections.addAll(names, LtftTrims.LOAD_CHANNELS);
        names.add(SampleGates.RPM);
    }

    public static final class Request {
        public final int page, offset, size;
        private final long started;

        private Request(LtftTrims layout, long now) {
            page = layout.page;
            offset = layout.offset;
            size = layout.size;
            started = now;
        }
    }

    void frame(AutotuneFrame frame) {
        latest = frame.values;
        int before = proof.restarts();
        boolean ran = proof.frame(frame, this);
        if (proof.restarts() != before || !hasStatus()
                || verified != null && proof.beforeRun(latest, this)) {
            invalidate("Waiting for ECU trim load");
        } else if (ran && verified == null) {
            pending = null;
            nextRead = Long.MIN_VALUE;
        }
    }

    private boolean hasStatus() {
        return AutotuneFrame.value(latest, LtftTrims.LOAD_PENDING) == 0
            && Double.isFinite(AutotuneFrame.value(latest, LtftTrims.LOAD_ERROR));
    }

    public void disconnect() {
        latest = Collections.emptyMap();
        proof.forget();
        invalidate("Waiting for live LTFT status");
    }

    private void invalidate(String reason) {
        pending = null;
        nextRead = Long.MIN_VALUE;
        problem = reason;
        if (verified != null) {
            verified = null;
            for (Autotune table : tables) {
                table.setTrims(null);
            }
        }
    }

    /** Monotonic milliseconds, including time queued behind other link operations. */
    public Request request(long now) {
        if (pending != null && now - pending.started >= MAX_AGE_MS) {
            invalidate("Live LTFT read timed out");
        }
        if (verified != null && now >= expires) {
            invalidate("Live LTFT expired");
        }
        if (unsupported != null || !hasStatus() || pending != null || now < nextRead) {
            return null;
        }
        pending = new Request(layout, now);
        nextRead = now + REFRESH_MS;
        return pending;
    }

    /** A correction due now needs a read requested after it became due. Keep failed reads rate limited. */
    void requestSoon(long now) {
        if (verified != null && pending == null) {
            nextRead = Math.min(nextRead, Math.max(now, expires - MAX_AGE_MS + 250));
        }
    }

    public void complete(Request request, byte[] bytes, long now) {
        if (request == null || pending != request) {
            return;
        }
        pending = null;
        if (bytes == LtftTrims.GAVE_WAY_BYTES) {
            nextRead = now;
            return;
        }
        double[][][] read = layout.parse(bytes, baseline.getByteOrder());
        String error = null;
        if (now - request.started >= MAX_AGE_MS || !hasStatus()) {
            error = "Live LTFT expired";
        } else if (read == null) {
            error = "Missing or invalid live LTFT";
        } else if (!proof.proven(latest, read, this) || proof.beforeRun(latest, this)) {
            error = "ECU trim load unconfirmed";
        } else {
            error = ApplyReview.plan(baseline, tables, read).refusal;
        }
        if (error != null) {
            invalidate(error);
            nextRead = now + REFRESH_MS;
            return;
        }
        install(read, request.started);
    }

    private void install(double[][][] read, long started) {
        verified = read;
        expires = started + MAX_AGE_MS;
        nextRead = started + REFRESH_MS;
        for (Autotune table : tables) {
            table.setTrims(read[table.trimBank - 1], ApplyPlan.FIRMWARE_REMOVE_LIMIT);
        }
    }

    /** Immutable page reference that survives disposal of the preview feed at Start. */
    public static final class AtStart {
        final double[][][] page;

        private AtStart(double[][][] page) {
            this.page = page;
        }
    }

    public AtStart atStart(long nowMillis) {
        return readyToClear(nowMillis) ? new AtStart(verified) : null;
    }

    public boolean supportsClear() {
        return unsupported == null;
    }

    public LtftTrims.ZeroCell zeroCell(int bank, int row, int col) {
        return supportsClear() ? layout.zeroCell(bank, row, col, baseline.getByteOrder()) : null;
    }

    public LtftTrims.Load load(double[][][] read) {
        if (!hasStatus()) {
            return LtftTrims.Load.PENDING;
        }
        return proof.proven(latest, read, this) ? LtftTrims.Load.LOADED : LtftTrims.Load.UNPROVEN;
    }

    boolean readyToClear(long now) {
        return supportsClear() && pending == null && verified != null && now < expires
            && load(verified) == LtftTrims.Load.LOADED;
    }

    void clearing() {
        invalidate("Checking LTFT after rescue");
    }

    void readBack(double[][][] read, double asked) {
        if (load(read) == LtftTrims.Load.LOADED && ApplyReview.plan(baseline, tables, read).refusal == null) {
            install(read, (long) (asked * 1000));
        }
    }

    public String status() {
        return verified != null ? "Live LTFT verified" : (unsupported == null ? problem : unsupported) + " · grid excludes trims";
    }

    double requestedAtSeconds() {
        return (expires - MAX_AGE_MS) / 1000.0;
    }

    double[][][] verified() {
        return verified;
    }

    ApplyReview review() {
        return verified == null ? new ApplyReview(status()) : ApplyReview.plan(baseline, tables, verified);
    }
}
