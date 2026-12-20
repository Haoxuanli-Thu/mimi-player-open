package app.mimi.player;

import android.media.audiofx.Visualizer;
import android.util.Log;

/**
 * Live spectrum of MIMI's own audio output for the player-page visualizer.
 * LibVLC plays through an AudioTrack bound to {@link VlcAudioPlayer#audioSessionId()}, so the Visualizer only sees
 * this app's sound. Android requires RECORD_AUDIO for any Visualizer; nothing is recorded or stored.
 */
final class SpectrumTap implements SpectrumWorker.Capture {
    interface Listener { void frame(int[] bands); }

    static final int BANDS = 32;
    private static final double LOW_HZ = 45, HIGH_HZ = 16_000;
    private final int session;
    private Visualizer visualizer;

    SpectrumTap(int session) { this.session = session; }

    @Override public boolean start(Listener listener) {
        stop();
        if (session <= 0) return false;
        try {
            Visualizer tap = new Visualizer(session);
            visualizer = tap;
            if (tap.setEnabled(false) != Visualizer.SUCCESS) return false;
            int[] sizes = Visualizer.getCaptureSizeRange();
            int size = Math.max(sizes[0], Math.min(1024, sizes[1]));
            if (tap.setCaptureSize(size) != Visualizer.SUCCESS
                    || tap.setScalingMode(Visualizer.SCALING_MODE_NORMALIZED) != Visualizer.SUCCESS) return false;
            int listenerStatus = tap.setDataCaptureListener(new Visualizer.OnDataCaptureListener() {
                @Override public void onWaveFormDataCapture(Visualizer v, byte[] waveform, int samplingRate) {}
                @Override public void onFftDataCapture(Visualizer v, byte[] fft, int samplingRate) {
                    listener.frame(bands(fft, samplingRate));
                }
            }, Math.min(Visualizer.getMaxCaptureRate(), 30_000), false, true);
            return listenerStatus == Visualizer.SUCCESS && tap.setEnabled(true) == Visualizer.SUCCESS;
        } catch (RuntimeException unavailable) {
            stop();
            Log.w("MimiSpectrum", "Visualizer unavailable (" + unavailable.getClass().getSimpleName() + ")");
            return false;
        }
    }

    @Override public void stop() {
        Visualizer tap = visualizer;
        visualizer = null;
        if (tap == null) return;
        try { tap.setEnabled(false); } catch (RuntimeException ignored) {}
        try { tap.release(); } catch (RuntimeException ignored) {}
    }

    /** Log-spaced band levels 0..100 from Visualizer FFT bytes (re0, reN/2, re1, im1, ...). */
    static int[] bands(byte[] fft, int samplingRateMilliHz) {
        int[] out = new int[BANDS];
        int bins = fft.length / 2;
        if (bins < 2 || samplingRateMilliHz <= 0) return out;
        double binHz = samplingRateMilliHz / 1000.0 / fft.length;
        double high = Math.min(HIGH_HZ, binHz * (bins - 1));
        for (int b = 0; b < BANDS; b++) {
            double f0 = LOW_HZ * Math.pow(high / LOW_HZ, b / (double) BANDS);
            double f1 = LOW_HZ * Math.pow(high / LOW_HZ, (b + 1) / (double) BANDS);
            int k0 = Math.max(1, (int) Math.floor(f0 / binHz));
            int k1 = Math.min(bins - 1, Math.max(k0, (int) Math.ceil(f1 / binHz)));
            double peak = 0;
            for (int k = k0; k <= k1; k++) {
                double re = fft[2 * k], im = fft[2 * k + 1];
                peak = Math.max(peak, Math.hypot(re, im));
            }
            // Byte FFT tops out near 45 dB; lift the treble a little so the right side is not always flat.
            double db = 20 * Math.log10(peak + 1) + b * 0.22;
            out[b] = (int) Math.round(Math.max(0, Math.min(1, (db - 8) / 34)) * 100);
        }
        return out;
    }
}
