package org.zaoting.recorder;

import android.media.*;
import android.os.SystemClock;
import android.view.Surface;

import java.io.*;
import java.nio.*;
import java.util.*;

/** Audio input comes from the mic thread, video from the GL thread. Access is serialized here. */
final class Movie {
    static final int WIDTH = 720, HEIGHT = 1280;
    private static final long SEGMENT_US = 10 * 60_000_000L;
    private static final long FRAME_US = 20000;
    private final Store store;
    final String type, place;
    final boolean watermark;
    private final String setup;
    private final List<Long> marks = new ArrayList<>();
    long startTime;
    private long epoch;
    private final Signal.Events events = new Signal.Events();
    private MediaCodec video, audio;
    private final MediaFormat[] formats = new MediaFormat[2];
    private final int[] ids = new int[2];
    private final MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
    private MediaMuxer mux;
    private File file;
    private long base, last, lastVideo, nextAudio, lastSpaceCheck;
    private int part;
    private boolean closed, hasVideo, hasAudio;
    private record Packet(int track, long pts, int flags, ByteBuffer bytes) {}
    private final ArrayDeque<Packet> pending = new ArrayDeque<>();

    Movie(Store store) {
        this.store = store;
        type = store.type();
        place = store.place();
        watermark = !store.clean();
        Signal.Options o = store.options();
        setup = android.os.Build.MANUFACTURER+" "+android.os.Build.MODEL+" · 噪停记录 "+BuildConfig.VERSION_NAME
            +" · "+TimeZone.getDefault().getID()+(store.prefs.getBoolean("front",false)?" · 前置":" · 后置")
            +(watermark?" · 画面有水印":" · 无水印")+" · 录音增益（低频/全频）"+o.low()+"/"+o.full()
            +" dB · 识别增益（低频/全频）"+o.detectLow()+"/"+o.detectFull()+" dB · 偏移 "+o.correction()
            +" dB · 标记阈值（06–22/其余）"+store.prefs.getInt("day",55)+"/"+store.prefs.getInt("night",45)
            +" dB · 最短 "+o.minMs()+" ms";
    }

    synchronized long mark() {
        if (closed) return -1;
        long ms = elapsedUs()/1000;
        marks.add(ms);
        return ms;
    }

    Surface open() throws IOException {
        if (!store.enoughSpace()) throw new IOException("剩余空间不足 200 MB");
        MediaFormat v = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC,WIDTH,HEIGHT);
        v.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
        v.setInteger(MediaFormat.KEY_BIT_RATE, 2500000);
        v.setInteger(MediaFormat.KEY_FRAME_RATE, 24);
        v.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);
        v.setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0);
        video = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
        video.configure(v,null,null,MediaCodec.CONFIGURE_FLAG_ENCODE);
        Surface input = video.createInputSurface();
        video.start();
        MediaFormat a = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC,Signal.RATE,1);
        a.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
        a.setInteger(MediaFormat.KEY_BIT_RATE,128000);
        audio = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC);
        audio.configure(a,null,null,MediaCodec.CONFIGURE_FLAG_ENCODE);
        audio.start();
        startTime = System.currentTimeMillis();
        epoch = SystemClock.elapsedRealtimeNanos();
        return input;
    }

    long elapsedUs() { return (SystemClock.elapsedRealtimeNanos() - epoch)/1000; }

    synchronized void onFrame() throws Exception {
        if (!closed) drain(video,0,false);
    }

    synchronized void onAudio(short[] samples, Signal.Reading reading, int threshold) throws Exception {
        if (closed) return;
        long now = elapsedUs();
        if (now - lastSpaceCheck >= 5_000_000) {
            lastSpaceCheck = now;
            if (!store.enoughSpace()) throw new IOException("空间不足，已停止录制");
            if (now-lastVideo > 5_000_000)
                throw new IOException("未收到有效画面");
        }
        if (reading.peak() >= threshold)
            events.hit(now/1000, Math.max(reading.peak(),reading.db()));
        drain(audio,1,false);
        int index = audio.dequeueInputBuffer(30000);
        if (index < 0) throw new IOException("音频编码超时");
        ByteBuffer bytes = audio.getInputBuffer(index);
        bytes.clear();
        bytes.order(ByteOrder.nativeOrder()).asShortBuffer().put(samples);
        if (nextAudio == 0 || Math.abs(nextAudio - now) > 150_000)
            nextAudio = Math.max(nextAudio, now - FRAME_US);
        audio.queueInputBuffer(index,0,samples.length * 2,nextAudio,0);
        nextAudio += FRAME_US;
        drain(audio,1,false);
    }

    private void drain(MediaCodec codec, int track, boolean end) throws Exception {
        int attempts = 0;
        while (true) {
            int i = codec.dequeueOutputBuffer(info,end ? 10000 : 0);
            if (i == MediaCodec.INFO_TRY_AGAIN_LATER) {
                if (end && attempts++ < 60) continue;
                return;
            }
            if (i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                formats[track] = codec.getOutputFormat();
                if (formats[0] != null && formats[1] != null && mux == null) {
                    newPart(0);
                    while (!pending.isEmpty()) write(pending.remove());
                }
            } else if (i >= 0) {
                try {
                    if (info.size > 0 && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                        ByteBuffer b = codec.getOutputBuffer(i);
                        b.position(info.offset).limit(info.offset + info.size);
                        long pts = Math.max(0,info.presentationTimeUs);
                        if (mux != null) write(new Packet(track,pts,info.flags,b.slice()));
                        else {
                            if (pending.size() > 240) throw new IOException("音视频编码器启动超时");
                            ByteBuffer copy = ByteBuffer.allocateDirect(info.size);
                            copy.put(b).flip();
                            pending.add(new Packet(track,pts,info.flags,copy));
                        }
                    }
                } finally { codec.releaseOutputBuffer(i,false); }
                if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) return;
            }
        }
    }

    private void newPart(long pts) throws IOException {
        part++;
        base = pts;
        hasVideo = hasAudio = false;
        file = new File(store.dir,startTime+"-"+part+".mp4");
        if (file.exists() || new File(file+".json").exists())
            file = new File(store.dir,startTime+"-"+part+"-"+UUID.randomUUID()+".mp4");
        mux = new MediaMuxer(file.getPath(),MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        for (int i=0;i<2;i++) ids[i] = mux.addTrack(formats[i]);
        mux.start();
    }

    private void write(Packet p) throws Exception {
        if (p.track == 0 && p.pts - base >= SEGMENT_US
                && (p.flags & MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0) {
            finishPart(p.pts);
            newPart(p.pts);
        }
        if (p.pts < base) return;
        MediaCodec.BufferInfo sample = new MediaCodec.BufferInfo();
        sample.set(0,p.bytes.remaining(),p.pts-base,p.flags);
        mux.writeSampleData(ids[p.track],p.bytes,sample);
        if (p.track == 0) { hasVideo = true; lastVideo = p.pts; }
        else hasAudio = true;
        last = Math.max(last,p.pts);
    }

    private void finishPart(long end) throws Exception {
        if (mux == null) return;
        MediaMuxer finished = mux;
        mux = null;
        try { finished.stop(); } finally { finished.release(); }
        if (!hasVideo || !hasAudio || end <= base) {
            file.delete();
            return;
        }
        List<Long> offsets = new ArrayList<>();
        for (long ms:marks) if (ms>=base/1000 && ms<end/1000) offsets.add(ms-base/1000);
        Store.Clip clip = new Store.Clip(file,startTime+base/1000,(end-base)/1000,type,place,
            part,events.clipped(base/1000,end/1000),offsets,setup);
        clip.save();
        Evidence.seal(clip);
    }

    synchronized boolean close() throws Exception {
        if (closed) return false;
        closed = true;
        try {
            if (video != null && audio != null) {
                video.signalEndOfInputStream();
                drain(audio,1,false);
                int i = audio.dequeueInputBuffer(50000);
                if (i >= 0) audio.queueInputBuffer(i,0,0,nextAudio,MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                drain(video,0,true);
                drain(audio,1,i >= 0);
            }
        } finally {
            try { finishPart(Math.max(last+FRAME_US,marks.isEmpty()?0:marks.get(marks.size()-1)*1000+1000)); }
            finally {
                if (video != null) video.release();
                if (audio != null) audio.release();
            }
        }
        return hasVideo && hasAudio;
    }
}
