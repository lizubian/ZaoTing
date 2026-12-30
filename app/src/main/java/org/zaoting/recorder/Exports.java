package org.zaoting.recorder;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.media.*;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;

import java.io.*;
import java.nio.ByteBuffer;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.*;
import static java.nio.charset.StandardCharsets.UTF_8;

final class Exports {
    record Range(long from, long to) {
        boolean valid(long length) { return from >= 0 && to > from && to <= length; }
    }

    static String saveSpan(ContentResolver resolver,ListenSession session,SessionIndex.SpanPlan plan) throws Exception {
        if (plan==null || plan.isEmpty()) throw new IOException("所选时段没有可导出的录音");
        LinkedHashMap<String,String> digests=new LinkedHashMap<>();
        for (SessionIndex.SpanSlice slice:plan.slices()) {
            Store.Clip clip=slice.clip();
            String name=clip.file().getName();
            if (!digests.containsKey(name)) {
                digests.put(name,Evidence.check(clip,null,false).digest());
            }
        }
        String name="ZT-span-"+System.currentTimeMillis()+".zip";
        ContentValues values=new ContentValues();
        values.put(MediaStore.Downloads.DISPLAY_NAME,name);
        values.put(MediaStore.Downloads.MIME_TYPE,"application/zip");
        values.put(MediaStore.Downloads.RELATIVE_PATH,"Download/ZaoTing");
        values.put(MediaStore.Downloads.IS_PENDING,1);
        Uri uri=resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI,values);
        if (uri==null) throw new IOException("无法创建下载文件");
        try {
            try (OutputStream output=resolver.openOutputStream(uri,"w")) {
                if (output==null) throw new IOException("无法写入下载目录");
                try (ZipOutputStream zip=new ZipOutputStream(new BufferedOutputStream(output,262144))) {
                    packSpan(zip,session,plan,digests);
                }
            }
            values.clear();
            values.put(MediaStore.Downloads.IS_PENDING,0);
            if (resolver.update(uri,values,null,null)!=1) throw new IOException("保存未完成");
            return name;
        } catch (Exception e) {
            resolver.delete(uri,null,null);
            throw e;
        }
    }

    static void packSpan(ZipOutputStream zip,ListenSession session,SessionIndex.SpanPlan plan,
                         Map<String,String> sourceDigests) throws IOException {
        if (plan==null || plan.isEmpty()) throw new IOException("所选时段没有可导出的录音");
        zip.setLevel(Deflater.NO_COMPRESSION);
        List<List<SessionIndex.SpanSlice>> runs=plan.contiguousRuns();
        boolean singleClean=!plan.hasGaps() && runs.size()==1;
        StringBuilder sums=new StringBuilder();
        for (int i=0;i<runs.size();i++) {
            String outName=singleClean?"跨段试听副本.wav":"连续片段_"+(i+1)+".wav";
            List<WaveFile.SliceSource> sources=new ArrayList<>(runs.get(i).size());
            for (SessionIndex.SpanSlice slice:runs.get(i)) {
                sources.add(new WaveFile.SliceSource(slice.clip().file(),new Range(slice.clipFromMs(),slice.clipToMs())));
            }
            zip.putNextEntry(new ZipEntry(outName));
            MessageDigest md;
            try { md=MessageDigest.getInstance("SHA-256"); }
            catch (java.security.NoSuchAlgorithmException e) { throw new IOException("无法计算校验值",e); }
            DigestOutputStream hashing=new DigestOutputStream(zip,md);
            WaveFile.concat(sources,hashing);
            hashing.flush();
            zip.closeEntry();
            StringBuilder hex=new StringBuilder();
            for (byte b:md.digest()) hex.append(String.format(Locale.ROOT,"%02x",b&255));
            sums.append(hex).append("  ").append(outName).append('\n');
        }
        zip.putNextEntry(new ZipEntry("来源说明.txt"));
        zip.write(plan.manifest(session,sourceDigests).getBytes(UTF_8));
        zip.closeEntry();
        zip.putNextEntry(new ZipEntry("SHA256SUMS.txt"));
        zip.write(sums.toString().getBytes(UTF_8));
        zip.closeEntry();
    }

    static String report(ContentResolver resolver,String text) throws IOException {
        String name="ZT-report-"+System.currentTimeMillis()+".txt";
        ContentValues values=new ContentValues();
        values.put(MediaStore.Downloads.DISPLAY_NAME,name);
        values.put(MediaStore.Downloads.MIME_TYPE,"text/plain");
        values.put(MediaStore.Downloads.RELATIVE_PATH,"Download/ZaoTing");
        values.put(MediaStore.Downloads.IS_PENDING,1);
        Uri uri=resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI,values);
        if (uri==null) throw new IOException("无法创建报告");
        try {
            try (OutputStream out=resolver.openOutputStream(uri,"w")) {
                if (out==null) throw new IOException("无法写入报告");
                String document="噪停记录 · 个人监听报告\n\n"+text
                    +"\n\n本报告由设备本地生成，设备时钟未经独立核验。自动标记可误报、漏报。"
                    +"估算声级仅用于对照，无法替代规范监测或认定噪声来源、责任和违法事实。\n";
                out.write(document.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            }
            values.clear();
            values.put(MediaStore.Downloads.IS_PENDING,0);
            if (resolver.update(uri,values,null,null)!=1) throw new IOException("报告保存失败");
            return name;
        } catch (IOException | RuntimeException ex) {
            resolver.delete(uri,null,null);
            throw ex;
        }
    }

    static void save(ContentResolver resolver, Store.Clip clip, Range range) throws Exception {
        if (range != null && !range.valid(clip.length())) throw new IOException("时间范围超出本段录制");
        boolean audio=clip.audio();
        String name = "ZT_" + clip.start() + (range == null ? "" : "_" + range.from + "-" + range.to) + (audio?".wav":".mp4");
        ContentValues values = new ContentValues();
        values.put(MediaStore.Video.Media.DISPLAY_NAME,name);
        values.put(MediaStore.Video.Media.MIME_TYPE,audio?"audio/wav":"video/mp4");
        values.put(MediaStore.Video.Media.RELATIVE_PATH,audio?"Music/ZaoTing":"Movies/ZaoTing");
        values.put(MediaStore.Video.Media.IS_PENDING,1);
        Uri uri = resolver.insert(audio?MediaStore.Audio.Media.EXTERNAL_CONTENT_URI:MediaStore.Video.Media.EXTERNAL_CONTENT_URI,values);
        if (uri == null) throw new IOException("无法在公共目录创建文件");
        try {
            if (range == null) {
                try (InputStream in = new FileInputStream(clip.file());
                     OutputStream out = resolver.openOutputStream(uri,"w")) {
                    if (out == null) throw new IOException("无法写入公共目录");
                    byte[] buffer = new byte[256*1024];
                    int n;
                    while ((n = in.read(buffer)) > 0) out.write(buffer,0,n);
                }
            } else if (audio) {
                try (OutputStream out = resolver.openOutputStream(uri,"w")) {
                    if (out==null) throw new IOException("无法创建音乐文件");
                    WaveFile.slice(clip.file(),range,out);
                }
            } else {
                try (ParcelFileDescriptor fd = resolver.openFileDescriptor(uri,"rw")) {
                    if (fd == null) throw new IOException("无法写入公共目录");
                    trim(clip.file(),range,fd.getFileDescriptor());
                }
            }
            values.clear();
            values.put(MediaStore.Video.Media.IS_PENDING,0);
            if (resolver.update(uri,values,null,null) == 0) throw new IOException("公共目录保存失败");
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
