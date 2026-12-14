package org.cleanpipe.extractor.stream;

import java.io.Serializable;

/**
 * A single normalized engagement point from a video's "Most Replayed" heatmap timeline.
 */
public class HeatmapMarker implements Serializable {
    private static final long serialVersionUID = 1L;

    private final long startMillis;
    private final long durationMillis;
    private final double intensity;

    public HeatmapMarker(final long startMillis,
                         final long durationMillis,
                         final double intensity) {
        this.startMillis = Math.max(0L, startMillis);
        this.durationMillis = Math.max(0L, durationMillis);
        this.intensity = Math.max(0.0, Math.min(1.0, intensity));
    }

    public long getStartMillis() {
        return startMillis;
    }

    public long getDurationMillis() {
        return durationMillis;
    }

    public double getIntensity() {
        return intensity;
    }
}
