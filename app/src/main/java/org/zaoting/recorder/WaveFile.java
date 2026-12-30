package org.zaoting.recorder;

import java.io.*;
import java.nio.*;
import java.util.*;

/** Mono 16-bit PCM. Only the compact canonical header written here is used for slicing. */
final class WaveFile {
    static final int HEADER=44, BYTES_MS=Signal.RATE*2/1000;

    static byte[] header(long size) {
        if (size<0 || size>0xffffffffL-36 || size%2!=0) throw new IllegalArgumentException("WAV 长度无效");
        ByteBuffer b=ByteBuffer.allocate(HEADER).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(0x46464952).putInt((int)(size+36)).putInt(0x45564157);
        b.putInt(0x20746d66).putInt(16).putShort((short)1).putShort((short)1);
        b.putInt(Signal.RATE).putInt(Signal.RATE*2).putShort((short)2).putShort((short)16);
        b.putInt(0x61746164).putInt((int)size);
        return b.array();
    }

    static long finish(File temp) throws IOException {
        try (RandomAccessFile file=new RandomAccessFile(temp,"rw")) {
            long size=file.length()-HEADER;
            if (size<BYTES_MS*20) throw new IOException("未获得完整音频帧");
            size-=size%(20*BYTES_MS);
            file.setLength(HEADER+size);
            file.seek(0);
            file.write(header(size));
            file.getFD().sync();
            return size/BYTES_MS;
        }
    }

    static float[] envelope(File wav,int bins) throws IOException {
        float[] peaks=new float[bins];
        try (RandomAccessFile source=new RandomAccessFile(wav,"r")) {
            source.seek(HEADER);
            long total=(source.length()-HEADER)/2;
            byte[] block=new byte[32768];
            long offset=0;
            float max=1;
            for (int i=0;i<bins;i++) {
                long end=total*(i+1)/bins;
                int peak=0;
                while (offset<end) {
                    int n=(int)Math.min(end-offset,block.length/2);
                    source.readFully(block,0,n*2);
                    for (int j=0;j<2*n;j+=2)
                        peak=Math.max(peak,Math.abs((block[j]&255)|(block[j+1]<<8)));
                    offset+=n;
                }
                peaks[i]=peak;
                max=Math.max(max,peak);
            }
            for(int i=0;i<bins;i++) peaks[i]/=max;
        }
        return peaks;
    }

    record SliceSource(File wav,Exports.Range range) {}

    static long concat(List<SliceSource> sources,OutputStream out) throws IOException {
        if (sources==null || sources.isEmpty()) throw new IOException("没有可导出的音频片段");
        long totalBytes=0;
        for (SliceSource item:sources) {
            try (RandomAccessFile source=new RandomAccessFile(item.wav(),"r")) {
                long durationMs=(source.length()-HEADER)/BYTES_MS;
                if (!item.range().valid(durationMs)) throw new IOException("音频范围错误");
                totalBytes+=(item.range().to()-item.range().from())*BYTES_MS;
            }
        }
        out.write(header(totalBytes));
        byte[] buf=new byte[65536];
        for (SliceSource item:sources) {
            try (RandomAccessFile source=new RandomAccessFile(item.wav(),"r")) {
                source.seek(HEADER+item.range().from()*BYTES_MS);
                long remain=(item.range().to()-item.range().from())*BYTES_MS;
                while (remain>0) {
                    int n=(int)Math.min(remain,buf.length);
                    source.readFully(buf,0,n);
                    out.write(buf,0,n);
                    remain-=n;
                }
            }
        }
        return totalBytes/BYTES_MS;
    }

    static void slice(File wav,Exports.Range range,OutputStream out) throws IOException {
        try (RandomAccessFile source=new RandomAccessFile(wav,"r")) {
            if (!range.valid((source.length()-HEADER)/BYTES_MS)) throw new IOException("音频范围错误");
            source.seek(HEADER+range.from()*BYTES_MS);
            long remain=(range.to()-range.from())*BYTES_MS;
            out.write(header(remain));
            byte[] buf=new byte[65536];
            while (remain>0) {
                int n=(int)Math.min(remain,buf.length);
                source.readFully(buf,0,n);
                out.write(buf,0,n);
                remain-=n;
            }
        }
    }
}
