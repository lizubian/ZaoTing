package org.zaoting.recorder;

import android.content.*;
import android.net.Uri;
import android.provider.MediaStore;
import android.util.AtomicFile;
import android.util.Log;

import java.io.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import java.util.zip.*;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.zaoting.recorder.Journal.Entry;

final class Evidence {
    static final ExecutorService IO = Executors.newSingleThreadExecutor();
    record Check(String digest,String origin,boolean first) {}

    static void seal(Store.Clip clip) {
        IO.execute(()->{
            try { check(clip,null,true); }
            catch (Exception ex) { Log.w("Evidence","Initial digest unavailable",ex); }
        });
    }

    static String digest(InputStream in, OutputStream copy) throws Exception {
        MessageDigest md=MessageDigest.getInstance("SHA-256");
        byte[] buf=new byte[256*1024];
        int count;
        while ((count=in.read(buf))!=-1) {
            md.update(buf,0,count);
            if (copy!=null) copy.write(buf,0,count);
        }
        StringBuilder hex=new StringBuilder();
        for (byte b:md.digest()) hex.append(String.format(Locale.ROOT,"%02x",b & 255));
        return hex.toString();
    }

    // Serialized on IO. Compare the actual bytes copied, never replace a mismatching baseline.
    static Check check(Store.Clip clip,OutputStream copy,boolean justRecorded) throws Exception {
        String hash;
        try (InputStream in=new FileInputStream(clip.file())) { hash=digest(in,copy); }
        synchronized (Store.class) {
            if (!clip.file().isFile()) throw new IOException("找不到原片");
            AtomicFile baseline=new AtomicFile(clip.baseline());
            if (clip.baseline().exists()) {
                String[] parts=new String(baseline.readFully(),UTF_8).split("\n",2);
                if (parts.length!=2 || !parts[0].equals(hash))
                    throw new IOException("原片与已存指纹不一致，请保留现场文件并检查备份");
                return new Check(hash,parts[1],false);
            }
            String origin=(justRecorded?"录制完成后":"事后首次计算，无法验证此前状态")+" · "+Store.stamp(System.currentTimeMillis());
            FileOutputStream out=baseline.startWrite();
            try {
                out.write((hash+"\n"+origin).getBytes(UTF_8));
                baseline.finishWrite(out);
            } catch (IOException e) {
                baseline.failWrite(out);
                throw e;
            }
            return new Check(hash,origin,true);
        }
    }

    static String saveCase(ContentResolver resolver,List<Entry> entries,Map<String,String> matters,
                           CasePack.ExportMode mode,boolean includeLocation,String draft) throws Exception {
        String name="ZT-"+System.currentTimeMillis()+".zip";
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
                    CasePack.pack(zip,entries,matters,mode,includeLocation,draft,
                        (clip,copy)->check(clip,copy,false).digest());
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

    static String save(ContentResolver resolver,List<Entry> entries,String draft) throws Exception {
        String name="ZT-"+System.currentTimeMillis()+".zip";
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
                    pack(zip,entries,draft);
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

    static void pack(ZipOutputStream zip,List<Entry> entries,String draft) throws Exception {
        zip.setLevel(Deflater.NO_COMPRESSION);
        StringBuilder index=new StringBuilder("材料目录  |  噪停记录\n生成时间 "+Store.stamp(System.currentTimeMillis())
            +"  "+TimeZone.getDefault().getID()+"（以下日期均按导出设备当前时区显示）\n"
            +"原片来自应用录制，设备时钟、地点备注、分类及手记未经第三方核验。分贝与自动标记只供查找时段，不能认定违法或声源。\n"
            +"SHA-256 仅用于核对文件字节，不能证明采集时间、地点或真实性。请另存校验值并保留原设备。\n");
        StringBuilder sums=new StringBuilder();
        int n=0;
        for (Entry entry:entries) {
            index.append("\n〔").append(++n).append("〕").append(Store.stamp(entry.time())).append('\n');
            Store.Clip c=entry.clip();
            if (c==null) {
                index.append("个人手记（本人陈述） · 最后保存 ").append(Store.stamp(entry.note().saved()))
                    .append('\n').append(entry.note().line()).append('\n');
            } else {
                String path="originals/"+c.file().getName();
                zip.putNextEntry(new ZipEntry(path));
                Check check=check(c,zip,false);
                zip.closeEntry();
                sums.append(check.digest()).append("  ").append(path).append('\n');
                index.append(path).append(" · 第 ").append(c.part()).append(" 段 · ").append(c.length()).append(" ms · ")
                    .append(c.file().length()).append(" 字节\n").append(c.type()).append(" · 地点备注 ")
                    .append(c.place().isEmpty()?"未填":c.place()).append('\n').append(c.setup())
                    .append("\nSHA-256 ").append(check.digest()).append(" · ").append(check.origin())
                    .append("\n手动标记（毫秒偏移） ").append(c.marks()).append("\n自动标记（起止毫秒 / 估算峰值）\n");
                for (Signal.Event e:c.events()) index.append(e.from()).append("–").append(e.to())
                    .append(" / ").append(Math.round(e.peak())).append(" dB\n");
            }
            index.append("拟说明的事实及对应时段 ____________________\n");
        }
        index.append("\n另附材料及来源 __________   提交人签名 __________   提交日期 __________\n");
        write(zip,"材料目录.txt",index.toString());
        write(zip,"沟通草稿.txt",draft);
        write(zip,"打印版.html",printable(draft,index.toString()));
        if (sums.length()>0) write(zip,"SHA256SUMS.txt",sums.toString());
    }

    // Standalone printable copy. All statements remain text, even with embedded markup.
    static String printable(String draft,String index) {
        return """
            <!doctype html><html lang="zh-CN"><meta charset="utf-8">
            <meta http-equiv="Content-Security-Policy" content="default-src 'none'; style-src 'unsafe-inline'">
            <meta name="viewport" content="width=device-width, initial-scale=1">
            <title>沟通草稿与材料目录</title>
            <style>
              *{box-sizing:border-box}body{margin:0;background:#f5f6f0;color:#172f2a;font:16px/1.85 sans-serif}
              main{max-width:820px;margin:auto;padding:4vw 1rem}
              section{background:white;border-radius:18px;padding:5%;margin-bottom:24px}
              small{color:#33695c;letter-spacing:.08em}h1{font-size:1.5rem;margin:0 0 1em;border-bottom:2px solid #226555}
              article{white-space:pre-wrap;overflow-wrap:anywhere}
              @page{size:A4;margin:20mm}
              @media print{body{background:white;color:black;font:11pt/1.65 serif}section,main{padding:0;margin:0}
                section+section{break-before:page}h1{border-color:black}small{color:black}}
            </style><main><section><small>噪停记录　/　01</small><h1>沟通草稿</h1><article>
            """ + escape(draft) + "</article></section><section><small>噪停记录　/　02</small><h1>附件目录</h1><article>"
            + escape(index) + "</article></section></main></html>";
    }

    private static String escape(String input) {
        return input.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;");
    }

    private static void write(ZipOutputStream zip,String path,String text) throws IOException {
        zip.putNextEntry(new ZipEntry(path));
        zip.write(text.getBytes(UTF_8));
        zip.closeEntry();
    }
}
