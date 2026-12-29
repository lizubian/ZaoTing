package org.zaoting.recorder;

import java.io.*;
import java.nio.*;
import java.nio.file.*;
import java.util.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class ListeningTest {
    private static final class Sink implements SoundGate.Target {
        final ByteArrayOutputStream data=new ByteArrayOutputStream();
        final List<Long> starts=new ArrayList<>(),lengths=new ArrayList<>(),marks=new ArrayList<>();
        List<Signal.Event> latest;
        public void open(long start,int part,String reason) { starts.add(start); }
        public void write(byte[] bytes,int from,int n) { data.write(bytes,from,n); }
        public void finish(long ms,List<Signal.Event> events,List<Long> marks) {
            lengths.add(ms); latest=events; this.marks.addAll(marks);
        }
    }
    private final Sink target=new Sink();
    private final short[] pcm=new short[Signal.BLOCK];
    private SoundGate gate(int mode,int rise) {
        return new SoundGate(new SoundGate.Config(mode,1,1,rise,1,0),target);
    }
    private static Signal.Reading db(int level,int impulse) {
        return new Signal.Reading(level,level,level,impulse,null,null);
    }
    private void feed(SoundGate gate,int count,int level) throws IOException {
        for (int i=0;i<count;i++) gate.accept(pcm,db(level,level),55,false);
    }

    @Test public void unmarkedSamplesAreDiscardedEvenWhenLoud() throws IOException {
        SoundGate gate=gate(SoundGate.MANUAL,12);
        feed(gate,160,90);
        assertEquals(1000,gate.buffered());
        gate.close();
        assertEquals(0,target.data.size());
        assertEquals(0,gate.buffered());
        assertTrue(target.starts.isEmpty());
    }

    @Test public void ringWrapRetainsExactChronologyAndTail() throws IOException {
        SoundGate gate=gate(SoundGate.MANUAL,12);
        for (int n=0;n<=120;n++) {
            Arrays.fill(pcm,(short)(n-100));
            gate.accept(pcm,db(30,30),55,n==70);
        }
        assertFalse(gate.saving);
        gate.close();
        assertEquals(Arrays.asList(400L),target.starts);
        assertEquals(Arrays.asList(2020L),target.lengths);
        assertEquals(Arrays.asList(1000L),target.marks);
        ShortBuffer shorts=ByteBuffer.wrap(target.data.toByteArray()).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer();
        for (int n=20;n<=120;n++) for (int i=0;i<Signal.BLOCK;i++) assertEquals(n-100,shorts.get());
        assertFalse(shorts.hasRemaining());
    }

    @Test public void relativeDetectionNeedsWarmupAndRejectsStableNoise() throws IOException {
        SoundGate gate=gate(SoundGate.AUTO,12);
        feed(gate,200,40);
        assertEquals(-1,gate.background.level);
        feed(gate,140,28);
        assertEquals(28,gate.background.level);
        assertFalse(gate.saving);
        feed(gate,1,39);
        assertFalse(gate.saving);
        feed(gate,1,40);
        assertTrue(gate.saving);
        assertEquals("相对背景",gate.reason);
        gate.close();
        assertEquals(1020,gate.savedMs);
        assertEquals(1020,target.latest.get(0).to());
    }

    @Test public void briefImpulseAndRetriggerExtendOneEvent() throws IOException {
        SoundGate gate=gate(SoundGate.AUTO,12);
        feed(gate,250,28);
        gate.accept(pcm,db(29,49),55,false);
        assertEquals("短促冲击",gate.reason);
        feed(gate,49,25);
        feed(gate,1,70);
        feed(gate,50,25);
        gate.close();
        assertEquals(Arrays.asList(3020L),target.lengths);
        assertEquals(1,gate.automatic);
        assertEquals(1,target.latest.size());
    }

    @Test public void fixedOnlyNeverUsesAdaptiveTrigger() throws IOException {
        SoundGate gate=gate(SoundGate.AUTO,0);
        feed(gate,500,24);
        gate.accept(pcm,db(53,90),55,false);
        assertFalse(gate.saving);
        gate.accept(pcm,db(55,55),55,false);
        assertTrue(gate.saving);
        assertEquals("固定阈值",gate.reason);
        gate.close();
    }

    @Test public void continuousSegmentBoundariesAndManualOffsets() throws IOException {
        SoundGate gate=new SoundGate(new SoundGate.Config(SoundGate.FULL,30,10,12,1,0),target,100);
        feed(gate,5,30);
        gate.accept(pcm,db(60,60),55,true);
        feed(gate,5,30);
        gate.close();
        assertEquals(Arrays.asList(0L,100L,200L),target.starts);
        assertEquals(Arrays.asList(100L,100L,20L),target.lengths);
        assertEquals(Arrays.asList(0L),target.marks);
        assertEquals(220*96,target.data.size());
    }

    @Test public void adjacentSavesNeverDuplicateEarlierSamples() throws IOException {
        SoundGate gate=gate(SoundGate.MANUAL,12);
        gate.accept(pcm,db(10,10),55,true);
        feed(gate,55,10);
        gate.accept(pcm,db(10,10),55,true);
        gate.close();
        assertEquals(Arrays.asList(0L,1020L),target.starts);
        assertEquals(1140,gate.savedMs);
        assertEquals(1140*96,target.data.size());
    }

    @Test public void originalPcmProducesARealTrigger() throws IOException {
        Signal signal=new Signal(new Signal.Options(0,0,0,0,10,0));
        SoundGate gate=gate(SoundGate.AUTO,12);
        for (int i=0;i<250;i++) gate.accept(pcm,signal.process(pcm),70,false);
        assertFalse(gate.saving);
        for (int i=0;i<pcm.length;i++) pcm[i]=(short)(1000*Math.sin(2*Math.PI*i/48));
        short[] before=pcm.clone();
        gate.accept(pcm,signal.process(pcm),80,false);
        gate.close();
        assertArrayEquals(before,pcm);
        assertEquals(1,gate.automatic);
    }

    @Test public void hourlySummaryUsesCaptureTimeNotSavedDuration() throws IOException {
        SoundGate gate=new SoundGate(new SoundGate.Config(SoundGate.MANUAL,15,10,12,120,0),target);
        Signal.Reading quiet=db(22,22);
        for (int i=0;i<180000;i++) gate.accept(pcm,quiet,50,false);
        gate.accept(pcm,db(53,55),50,true);
        gate.close();
        assertEquals(2,gate.periods.size());
        assertEquals(0,gate.periods.get(0).manual);
        assertEquals(1,gate.periods.get(1).manual);
        assertEquals(15020,gate.savedMs);
        String report=ListenLog.summary(100,200,gate.cfg,gate,"手动停止");
        assertTrue(report.contains("01:00:00"));
        assertTrue(report.contains("1 段 / 00:15"));
        assertTrue(report.contains("53 dB"));
    }

    @Test public void shortClipSurvivesEarlyStopWithoutInventingTail() throws IOException {
        SoundGate gate=gate(SoundGate.AUTO,0);
        feed(gate,3,22);
        gate.accept(pcm,db(59,61),55,true);
        gate.close();
        assertEquals(Arrays.asList(60L),target.marks);
        assertEquals(Arrays.asList(80L),target.lengths);
        assertEquals(80,target.latest.get(0).to());
        assertEquals(1,gate.automatic);
        assertEquals(1,gate.manual);
    }

    @Test public void chartUsesOnlyCompletedSecondsAndRetainsMarkers() {
        SoundGate.History history=new SoundGate.History();
        history.frame(10,true,false,20);
        assertEquals(0,history.snapshot().length);
        history.frame(17,false,false,1000);
        assertTrue(history.snapshot()[0].auto());
        assertEquals(17,history.snapshot()[0].level());
        for (int i=2;i<=61;i++) history.frame(i,false,i==2,1000L*i);
        assertEquals(60,history.snapshot().length);
        assertTrue(history.snapshot()[0].manual());
        assertFalse(history.snapshot()[0].auto());
        assertEquals(61,history.snapshot()[59].level());
    }

    @Test public void waveformUsesSignedLittleEndianSamples() throws IOException {
        Path file=Files.createTempFile("listen",".wav");
        try {
            try (OutputStream out=Files.newOutputStream(file)) {
                out.write(WaveFile.header(8));
                out.write(new byte[]{0,0,0,64,0,-128,1,0});
            }
            assertArrayEquals(new float[]{0,.5f,1,1f/32768},WaveFile.envelope(file.toFile(),4),0.000001f);
        } finally { Files.deleteIfExists(file); }
    }

    @Test public void partialRecoveryAndWavSliceAreSampleExact() throws IOException {
        Path file=Files.createTempFile("listen",".wav.part");
        try {
            byte[] audio=new byte[96*60+7];
            new Random(59).nextBytes(audio);
            try (OutputStream out=Files.newOutputStream(file)) {
                out.write(WaveFile.header(0)); out.write(audio);
            }
            assertEquals(60,WaveFile.finish(file.toFile()));
            ByteArrayOutputStream copy=new ByteArrayOutputStream();
            WaveFile.slice(file.toFile(),new Exports.Range(20,60),copy);
            ByteBuffer bytes=ByteBuffer.wrap(copy.toByteArray()).order(ByteOrder.LITTLE_ENDIAN);
            assertEquals(48000,bytes.getInt(24));
            assertEquals(16,bytes.getShort(34));
            assertEquals(3840,bytes.getInt(40));
            assertArrayEquals(Arrays.copyOfRange(audio,1920,5760),Arrays.copyOfRange(bytes.array(),44,3884));
        } finally { Files.deleteIfExists(file); }
    }
}
