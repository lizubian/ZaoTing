package org.zaoting.recorder;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.media.*;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;

import java.io.*;
import java.nio.ByteBuffer;

final class Exports {
    record Range(long from, long to) {
        boolean valid(long length) { return from >= 0 && to > from && to <= length; }
    }

    static void save(ContentResolver resolver, Store.Clip clip, Range range) throws Exception {
        if (range != null && !range.valid(clip.length())) throw new IOException("时间范围超出本段录制");
        String name = "ZT_" + clip.start() + (range == null ? "" : "_" + range.from + "-" + range.to) + ".mp4";
        ContentValues values = new ContentValues();
        values.put(MediaStore.Video.Media.DISPLAY_NAME,name);
        values.put(MediaStore.Video.Media.MIME_TYPE,"video/mp4");
        values.put(MediaStore.Video.Media.RELATIVE_PATH,"Movies/ZaoTing");
        values.put(MediaStore.Video.Media.IS_PENDING,1);
        Uri uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI,values);
        if (uri == null) throw new IOException("无法在相册创建文件");
        try {
            if (range == null) {
                try (InputStream in = new FileInputStream(clip.file());
                     OutputStream out = resolver.openOutputStream(uri,"w")) {
                    if (out == null) throw new IOException("无法写入相册");
                    byte[] buffer = new byte[256*1024];
                    int n;
                    while ((n = in.read(buffer)) > 0) out.write(buffer,0,n);
                }
            } else {
                try (ParcelFileDescriptor fd = resolver.openFileDescriptor(uri,"rw")) {
                    if (fd == null) throw new IOException("无法写入相册");
                    trim(clip.file(),range,fd.getFileDescriptor());
                }
            }
            values.clear();
            values.put(MediaStore.Video.Media.IS_PENDING,0);
            if (resolver.update(uri,values,null,null) == 0) throw new IOException("相册保存失败");
        } catch (Exception failure) {
            resolver.delete(uri,null,null);
            throw failure;
        }
    }

    // Copy encoded samples, retaining a decodable first frame and the original A/V offsets.
    private static void trim(File file, Range range, FileDescriptor fd) throws IOException {
        MediaExtractor input = new MediaExtractor();
        MediaMuxer output = null;
        try {
            input.setDataSource(file.getPath());
            output = new MediaMuxer(fd, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            int[] tracks = new int[input.getTrackCount()];
            int video = -1, capacity = 1024*1024;
            for (int i = 0; i < tracks.length; i++) {
                MediaFormat fmt = input.getTrackFormat(i);
                tracks[i] = output.addTrack(fmt);
                if (fmt.getString(MediaFormat.KEY_MIME).startsWith("video/")) video = i;
                capacity = Math.max(capacity,fmt.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE,0));
            }
            if (video < 0) throw new IOException("缺少视频轨道");
            input.selectTrack(video);
            input.seekTo(range.from*1000,MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
            long base = Math.max(0,input.getSampleTime());
            for (int i=0; i<tracks.length; i++) if (i!=video) input.selectTrack(i);
            input.seekTo(base, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
            output.start();
            ByteBuffer bytes = ByteBuffer.allocateDirect(capacity);
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            boolean wroteVideo = false;
            while (input.getSampleTrackIndex() >= 0 && input.getSampleTime() < range.to*1000) {
                long time = input.getSampleTime();
                if (time >= base) {
                    bytes.clear();
                    int n = input.readSampleData(bytes,0);
                    if (n < 0) break;
                    int flag = (input.getSampleFlags() & MediaExtractor.SAMPLE_FLAG_SYNC) != 0
                        ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0;
                    info.set(0,n,time-base,flag);
                    int track = input.getSampleTrackIndex();
                    output.writeSampleData(tracks[track],bytes,info);
                    if (track == video) wroteVideo = true;
                }
                input.advance();
            }
            if (!wroteVideo) throw new IOException("选择的区间内没有画面");
            output.stop();
        } finally {
            input.release();
            if (output != null) output.release();
        }
    }
}
