package org.zaoting.recorder;

import org.junit.Test;
import java.io.IOException;
import java.util.List;
import static org.junit.Assert.*;
import static org.zaoting.recorder.RecordingAccess.Step.*;

public class ReadinessTest {
    private final SoundGate.Config night=new SoundGate.Config(SoundGate.MANUAL,30,10,12,480,60);

    @Test public void separatesMicrophoneRuntimeAndNotificationSwitches() {
        assertEquals(MICROPHONE,RecordingAccess.next(false,true,false,false));
        assertEquals(REQUEST_NOTICE,RecordingAccess.next(true,true,false,false));
        // A HarmonyOS device can have a disabled app switch below Android API 33.
        assertEquals(APP_NOTICE,RecordingAccess.next(true,false,false,true));
        assertEquals(APP_NOTICE,RecordingAccess.next(true,false,false,false));
        assertEquals(CHANNEL_NOTICE,RecordingAccess.next(true,false,true,false));
        assertEquals(READY,RecordingAccess.next(true,false,true,true));
    }

    @Test public void tabletColumnsRespectWindowAndFontSize() {
        assertFalse(Ui.twoColumns(599,1));
        assertTrue(Ui.twoColumns(600,1));
        assertTrue(Ui.twoColumns(640,1));
        assertTrue(Ui.twoColumns(1024,1.3f));
        assertFalse(Ui.twoColumns(640,1.3f));
        assertFalse(Ui.twoColumns(390,.85f));
    }

    @Test public void trialIsImmediateAndLeavesTheNightPlanIntact() {
        SoundGate.Config test=night.trial();
        assertEquals(60000L,test.length());
        assertEquals(0,test.delayMin());
        assertEquals(SoundGate.FULL,test.mode());
        assertEquals(480,night.durationMin());
        assertEquals(60,night.delayMin());
        assertEquals(SoundGate.MANUAL,night.mode());
    }

    @Test public void preflightUsesChargingStateAndRealPlanSize() {
        long space=Store.RESERVE+night.length()*WaveFile.BYTES_MS;
        assertFalse(new ListeningHealth(space,5,false,false,false).blocked().isEmpty());
        assertTrue(new ListeningHealth(space,5,true,false,false).blocked().isEmpty());
        assertFalse(new ListeningHealth(Store.RESERVE,100,true,false,false).blocked().isEmpty());
        ListeningHealth tight=new ListeningHealth(space,50,false,false,false);
        assertTrue(tight.shortOnSpace(night));
        assertFalse(tight.shortOnSpace(night.trial()));
        assertTrue(new ListeningHealth(space+1,80,false,true,false).warning(night).contains("后台"));
        assertTrue(new ListeningHealth(space+1,80,false,false,true).warning(night).contains("省电"));
    }

    @Test public void distinguishStartLatencyFromMajorGaps() {
        assertFalse(ListeningHealth.missingAudio(60000,59880));
        assertTrue(ListeningHealth.missingAudio(60000,52000));
        assertTrue(ListeningHealth.missingAudio(night.length(),night.length()-3001));
    }

    @Test public void twelveHourContinuousStreamCountsBytesAcrossAllSegments() throws IOException {
        class Count implements SoundGate.Target {
            long bytes;
            int closed;
            public void open(long start,int part,String reason) {
                assertEquals(closed+1,part);
                assertEquals(closed*600000L,start);
            }
            public void write(byte[] b,int from,int count) { bytes+=count; }
            public void finish(long ms,List<Signal.Event> events,List<Long> marks) {
                assertEquals(600000L,ms);
                assertEquals(++closed*ms*WaveFile.BYTES_MS,bytes);
            }
        }
        Count target=new Count();
        SoundGate gate=new SoundGate(new SoundGate.Config(SoundGate.FULL,30,10,12,720,0),target);
        short[] quiet=new short[Signal.BLOCK];
        Signal.Reading reading=new Signal.Reading(25,25,25,25,null,null);
        for (long t=0;t<gate.cfg.length();t+=SoundGate.FRAME) gate.accept(quiet,reading,55,t%3600000==0);
        gate.close();
        assertEquals(72,gate.parts);
        assertEquals(12,gate.periods.size());
        assertEquals(12,gate.manual);
        assertEquals(60,gate.history.snapshot().length);
        assertEquals(gate.cfg.length(),gate.savedMs);
        assertEquals(4147200000L,target.bytes);
    }
}
