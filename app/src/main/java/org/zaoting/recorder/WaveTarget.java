package org.zaoting.recorder;

import android.os.Build;
import java.io.*;
import java.util.*;

/** Only a complete PCM file with a durable header and sidecar is made visible to the archive. */
final class WaveTarget implements SoundGate.Target {
    private final Store store;
    private final long start;
    private final String setup,place,type,sessionId;
    private final List<ListenSession.PartRef> recorded=new ArrayList<>();
    private OutputStream out;
    private Store.Clip pending;
    private File temp;

    WaveTarget(Store store,long start,SoundGate.Config cfg) {
        this(store,start,cfg,"");
    }

    WaveTarget(Store store,long start,SoundGate.Config cfg,String sessionId) {
        this.store=store;
        this.start=start;
        this.sessionId=sessionId==null?"":sessionId;
        place=store.place();
        type=store.type();
        setup=Build.MANUFACTURER+" "+Build.MODEL+" · 噪停记录 "+BuildConfig.VERSION_NAME+" · "+TimeZone.getDefault().getID()
            +" · PCM 48 kHz / 16 位单声道 · 无应用录音增益 · "+cfg.description()
            +" · 06–22 时 / 其余 "+store.prefs.getInt("day",55)+"/"+store.prefs.getInt("night",45)
            +" dB · 持续 "+store.prefs.getInt("minMs",10)+" ms · 偏移 "+store.prefs.getInt("correction",0)+" dB";
    }

    List<ListenSession.PartRef> recorded() {
        return new ArrayList<>(recorded);
    }

    @Override public void open(long offset,int part,String reason) throws IOException {
        if (store.availableBytes()<=Store.RESERVE) throw new IOException("空间不足 200 MiB");
        File f=new File(store.dir,"audio-"+start+"-"+part+"-"+UUID.randomUUID().toString().substring(0,8)+".wav");
        if (f.exists()) throw new IOException("文件名冲突");
        temp=new File(f+".part");
        if (!temp.createNewFile()) throw new IOException("无法创建音频");
        pending=new Store.Clip(f,start+offset,0,type,place,part,Collections.emptyList(),Collections.emptyList(),
            setup+" · 开始原因 "+reason,sessionId,offset);
        save(pending);
        out=new BufferedOutputStream(new FileOutputStream(temp),65536);
        out.write(WaveFile.header(0));
    }
    private static void save(Store.Clip clip) throws IOException {
        try { clip.save(); } catch (Exception e) { throw new IOException("无法保存录音目录",e); }
    }
    @Override public void write(byte[] b,int pos,int n) throws IOException { out.write(b,pos,n); }

    @Override public void finish(long length,List<Signal.Event> events,List<Long> marks) throws IOException {
        out.close();
        out=null;
        long actual=WaveFile.finish(temp);
        if (actual!=length) throw new IOException("写入时长异常");
        Store.Clip clip=new Store.Clip(pending.file(),pending.start(),actual,type,place,pending.part(),
            events,marks,pending.setup(),pending.session(),pending.offset());
        save(clip);
        if (!temp.renameTo(clip.file())) throw new IOException("保存音频未完成");
        recorded.add(new ListenSession.PartRef(clip.file().getName(),clip.part(),clip.offset(),actual,
            events.size(),marks.size(),false));
        Evidence.seal(clip);
    }

    static List<ListenSession.RecoveredPart> recoverParts(Store store) {
        File[] temps=store.dir.listFiles((d,n)->n.startsWith("audio-") && n.endsWith(".wav.part"));
        List<ListenSession.RecoveredPart> recovered=new ArrayList<>();
        if (temps!=null) for (File temp:temps) {
            File wav=new File(temp.getPath().substring(0,temp.getPath().length()-5));
            if (wav.exists()) continue;
            try {
                Store.Clip old=Store.Clip.read(new File(wav+".json"));
                if (temp.length()<WaveFile.HEADER+SoundGate.BYTES) continue;
                long length=WaveFile.finish(temp);
                Store.Clip clip=new Store.Clip(wav,old.start(),length,old.type(),old.place(),old.part(),old.events(),
                    old.marks(),old.setup()+" · 异常中断后恢复，尾部或标记可能不完整",old.session(),old.offset());
                save(clip);
                store.lock(clip,true);
                if (temp.renameTo(wav)) {
                    recovered.add(new ListenSession.RecoveredPart(clip.session(),clip.start(),
                        new ListenSession.PartRef(clip.file().getName(),clip.part(),clip.offset(),length,
                            clip.events().size(),clip.marks().size(),true)));
                }
            } catch (Exception e) { android.util.Log.w("Audio","保留未完成的分段",e); }
        }
        return recovered;
    }

    static int recover(Store store) {
        return recoverParts(store).size();
    }
}
