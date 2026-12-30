package org.zaoting.recorder;

import java.util.ArrayList;
import java.util.List;

/** Stateful 48 kHz mono analysis. Samples before recording gain drive the meter. */
final class Signal {
    static final int RATE = 48000;
    static final int BLOCK = 960;
    record Options(int low, int full, int detectLow, int detectFull, int minMs, int correction) {}
    record Reading(double db, double peak, double blockDb, double impulse, float[] bars, float[] wave, double lowDb) {
        Reading(double db, double peak, double blockDb, double impulse, float[] bars, float[] wave) {
            this(db, peak, blockDb, impulse, bars, wave, 0);
        }
        static final Reading EMPTY = new Reading(0, 0, 0, 0, new float[30], new float[120], 0);
    }
    record Event(long from, long to, double peak) {}

    static final class Events {
        private final ArrayList<Event> items = new ArrayList<>();

        void hit(long ms, double peak) {
            long begin = Math.max(0, ms - 2000);
            if (!items.isEmpty() && begin <= items.get(items.size() - 1).to + 500) {
                Event prior = items.remove(items.size() - 1);
                begin = prior.from;
                peak = Math.max(peak, prior.peak);
            }
            items.add(new Event(begin, ms + 2000, peak));
        }

        List<Event> clipped(long begin, long end) {
            ArrayList<Event> result = new ArrayList<>();
            for (Event e : items) {
                long a = Math.max(e.from, begin), b = Math.min(e.to, end);
                if (b > a) result.add(new Event(a - begin, b - begin, e.peak));
            }
            return result;
        }
    }

    // First-order sections from the A-weighting poles, bilinear transform at 48 kHz.
    private static final class Section {
        final double pole, scale, sign;
        double previous, out;

        Section(double hz, boolean high) {
            double f = Math.PI * hz / RATE;
            pole = (1 - f) / (1 + f);
            scale = (high ? 1 : f) / (1 + f);
            sign = high ? -1 : 1;
        }

        double apply(double x) {
            out = scale * (x + sign * previous) + pole * out;
            previous = x;
            return out;
        }
    }

    private final Section[] aWeight = {
        new Section(20.599, true), new Section(20.599, true),
        new Section(107.653, true), new Section(737.862, true),
        new Section(12194.217, false), new Section(12194.217, false)
    };
    private final Options config;
    private final double recordLow, recordGain, detectLow, detectGain;
    private final float[] spectrum = new float[30];
    private final double[] samples = new double[BLOCK];
    private double bass, bass2, smoothed;
    private int consecutive, frames, cursor;

    Signal(Options config) {
        this.config = config;
        window = new double[Math.max(1, Math.min(30, config.minMs))];
        recordLow = gain(config.low) - 1;
        recordGain = gain(config.full);
        detectLow = gain(config.detectLow) - 1;
        detectGain = gain(config.detectFull);
    }

    private static double gain(int db) { return Math.pow(10, db / 20.0); }

    private double level(double power) {
        // The 100 dB reference is nominal. A device-specific offset needs a reference meter.
        return Math.max(0, 100 + config.correction + 10 * Math.log10(Math.max(power, 1e-16)));
    }

    Reading process(short[] pcm) {
        double power = 0, lowPower = 0, oneMs = 0, hit = 0, max = 0, impulse = 0;
        final double alpha = 1 - Math.exp(-2 * Math.PI * 250 / RATE);
        for (int i = 0; i < BLOCK; i++) {
            double x = pcm[i] / 32768.0;
            bass += alpha * (x - bass);
            bass2 += alpha * (bass - bass2);
            lowPower += bass2 * bass2;
            double v = (x + detectLow * bass2) * detectGain;
            samples[i] = v;
            max = Math.max(max, Math.abs(v));
            for (Section f : aWeight) v = f.apply(v);
            double sq = v * v * 1.584893; // +2 dB normalization at 1 kHz
            power += sq;
            oneMs += sq;
            if ((i + 1) % 48 == 0) {
                // Minimum sustained level over the requested number of milliseconds.
                double db = level(oneMs / 48);
                impulse = Math.max(impulse, db);
                window[cursor] = db;
                cursor = (cursor + 1) % window.length;
                consecutive = Math.min(consecutive + 1, window.length);
                if (consecutive == window.length) {
                    double minimum = Double.MAX_VALUE;
                    for (double sample : window) minimum = Math.min(sample, minimum);
                    hit = Math.max(hit, minimum);
                }
                oneMs = 0;
            }
            if (recordLow != 0 || recordGain != 1) {
                double enhanced = (x + recordLow * bass2) * recordGain;
                double abs = Math.abs(enhanced);
                if (abs > .85) enhanced = Math.copySign(.85 + .149 * Math.tanh((abs - .85) / .149), enhanced);
                pcm[i] = (short) Math.round(enhanced * 32767);
            }
        }
        double mean = power / BLOCK;
        smoothed = frames++ == 0 ? mean : smoothed * .84 + mean * .16;
        if ((frames & 3) == 1) updateSpectrum();
        float[] wave = new float[120];
        for (int i = 0; i < wave.length; i++)
            wave[i] = (float) (samples[8 * i] / Math.max(.002, max));
        return new Reading(level(smoothed), hit, level(mean), impulse, spectrum.clone(), wave, level(lowPower / BLOCK));
    }

    private final double[] window;

    private void updateSpectrum() {
        // Log-spaced Goertzel filters for the live spectrum.
        for (int b = 0; b < spectrum.length; b++) {
            double frequency = 50 * Math.pow(320, b / 29.0);
            double coeff = 2 * Math.cos(2 * Math.PI * frequency / RATE);
            double s1 = 0, s2 = 0;
            for (double x : samples) {
                double s0 = x + coeff * s1 - s2;
                s2 = s1;
                s1 = s0;
            }
            double magnitude = Math.sqrt(Math.max(0, s1*s1 + s2*s2 - coeff*s1*s2)) / BLOCK;
            float normalized = (float) Math.min(1, Math.max(0, (20 * Math.log10(magnitude + 1e-9) + 85) / 80));
            spectrum[b] = Math.max(normalized, spectrum[b] * .78f);
        }
    }
}
