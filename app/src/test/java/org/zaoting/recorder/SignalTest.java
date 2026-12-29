package org.zaoting.recorder;

import org.junit.Test;
import static org.junit.Assert.*;

public class SignalTest {
    private short[] tone(double hz) {
        short[] a = new short[Signal.BLOCK];
        for (int i=0;i<a.length;i++) a[i] = (short)(3276 * Math.sin(2*Math.PI*i*hz/Signal.RATE));
        return a;
    }
    private Signal.Reading analyze(double frequency, int offset) {
        Signal s = new Signal(new Signal.Options(0,0,0,0,10,offset));
        Signal.Reading r = null;
        for (int i=0; i<100; i++) r = s.process(tone(frequency));
        return r;
    }
    @Test public void responseAndCalibration() {
        assertEquals(77,analyze(1000,0).db(),.2);
        assertEquals(82,analyze(1000,5).db(),.2);
        assertEquals(57.9,analyze(100,0).db(),.4);
        assertEquals(0,analyze(0,0).db(),.01);
    }
    @Test public void gainDoesNotAffectMeasurement() {
        short[] a = tone(100);
        short[] b = a.clone();
        Signal flat = new Signal(new Signal.Options(0,0,0,0,10,0));
        Signal boosted = new Signal(new Signal.Options(40,30,0,0,10,0));
        assertEquals(flat.process(a).db(),boosted.process(b).db(),.001);
        assertArrayEquals(tone(100),a);
        assertTrue(Math.abs(b[120]) > 30000);
        for (short value : b) assertTrue(Math.abs((int)value) < 32768);
    }
    @Test public void sensitivitySpansBlocks() {
        Signal s = new Signal(new Signal.Options(0,0,0,0,30,0));
        assertEquals(0,s.process(tone(1000)).peak(),.01);
        assertTrue(s.process(tone(1000)).peak() > 70);
    }
    @Test public void clusterAndClip() {
        Signal.Events events = new Signal.Events();
        events.hit(1000,68);
        events.hit(4200,75);
        events.hit(10000,60);
        assertEquals(2,events.clipped(0,11000).size());
        assertEquals(new Signal.Event(0,6200,75),events.clipped(0,11000).get(0));
        assertEquals(new Signal.Event(0,800,60),events.clipped(9000,9800).get(0));
        assertTrue(events.clipped(6300,7600).isEmpty());
    }
    @Test public void exportBounds() {
        assertTrue(new Exports.Range(0,1000).valid(1000));
        assertFalse(new Exports.Range(-1,500).valid(1000));
        assertFalse(new Exports.Range(100,100).valid(1000));
        assertFalse(new Exports.Range(500,1100).valid(1000));
    }

    @Test public void detectionGainLeavesRecordingUntouched() {
        Signal flat = new Signal(new Signal.Options(0,0,0,0,10,0));
        Signal boosted = new Signal(new Signal.Options(0,0,0,12,10,0));
        short[] pcm = tone(1000);
        double db = flat.process(pcm).db();
        assertEquals(12, boosted.process(pcm).db()-db, .01);
        assertArrayEquals(tone(1000),pcm);
    }

    @Test public void boundaryKeepsBothHalves() {
        Signal.Events events = new Signal.Events();
        events.hit(599500,84);
        events.hit(600700,74);
        assertEquals(new Signal.Event(597500,600000,84),events.clipped(0,600000).get(0));
        assertEquals(new Signal.Event(0,2700,84),events.clipped(600000,610000).get(0));
    }

    @Test public void clockFormatting() {
        assertEquals("00:00", Store.duration(0));
        assertEquals("10:00", Store.duration(600000));
        assertEquals("24:00:01", Store.duration(86401000));
    }
}
