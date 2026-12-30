package org.zaoting.recorder;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.AtomicFile;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.*;

final class Store {
    static final String[] TYPES = {"生活噪音", "装修施工", "脚步与撞击", "设备低频", "交通噪音", "其他噪音"};
    static final long RESERVE = 200L * 1024 * 1024;
    final File dir;
    final SharedPreferences prefs;

    Store(Context context) {
        dir = new File(context.getFilesDir(), "captures");
        if (!dir.isDirectory()) dir.mkdirs();
        prefs = context.getSharedPreferences("local", Context.MODE_PRIVATE);
    }

    String type() { return prefs.getString("type", TYPES[0]); }
    String place() { return prefs.getBoolean("location", false) ? prefs.getString("label","") : ""; }
    int limit(long time) {
        Calendar calendar = Calendar.getInstance();
        calendar.setTimeInMillis(time);
        int hour = calendar.get(Calendar.HOUR_OF_DAY);
        return hour >= 6 && hour < 22 ? prefs.getInt("day",55) : prefs.getInt("night",45);
    }

    boolean clean() { return prefs.getBoolean("clean",true); }

    Signal.Options options() {
        return new Signal.Options(clean()?0:prefs.getInt("low",0), clean()?0:prefs.getInt("full",0),
            prefs.getInt("detectLow",0), prefs.getInt("detectFull",0),
            prefs.getInt("minMs",10), prefs.getInt("correction",0));
    }

    static String stamp(long time) {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA).format(new Date(time));
    }
    static String clock(long time) { return stamp(time).substring(11); }
    static String duration(long ms) {
        long s = Math.max(0,ms / 1000);
        return (s >= 3600 ? String.format(Locale.ROOT,"%02d:", s/3600) : "")
            + String.format(Locale.ROOT,"%02d:%02d", s/60%60, s%60);
    }

    record Clip(File file, long start, long length, String type, String place,
                int part, List<Signal.Event> events, List<Long> marks, String setup,
                String session, long offset) {
        Clip(File file, long start, long length, String type, String place,
             int part, List<Signal.Event> events, List<Long> marks, String setup) {
            this(file, start, length, type, place, part, events, marks, setup, "", -1L);
        }
        boolean audio() { return file.getName().endsWith(".wav"); }
        File meta() { return new File(file.getPath() + ".json"); }
        File baseline() { return new File(file.getPath()+".sha256"); }
        private boolean delete() {
            if (file.exists() && !file.delete()) return false;
            new AtomicFile(baseline()).delete();
            return !meta().exists() || meta().delete();
        }

        void save() throws Exception {
            JSONArray rows = new JSONArray();
            for (Signal.Event e : events)
                rows.put(new JSONArray().put(e.from()).put(e.to()).put(e.peak()));
            JSONObject json = new JSONObject().put("time",start).put("length",length)
                .put("type",type).put("location",place).put("part",part).put("events",rows)
                .put("marks",new JSONArray(marks)).put("setup",setup);
            if (session!=null && !session.isEmpty()) json.put("session",session);
            if (offset>=0) json.put("offset",offset);
            AtomicFile out = new AtomicFile(meta());
            FileOutputStream stream = out.startWrite();
            try {
                stream.write(json.toString().getBytes(StandardCharsets.UTF_8));
                out.finishWrite(stream);
            } catch (Exception e) {
                out.failWrite(stream);
                throw e;
            }
        }

        static Clip read(File file) throws Exception {
            String path = file.getAbsolutePath();
            JSONObject j = new JSONObject(new String(new AtomicFile(file).readFully(), StandardCharsets.UTF_8));
            ArrayList<Signal.Event> events = new ArrayList<>();
            JSONArray rows = j.getJSONArray("events");
            for (int i = 0; i < rows.length(); i++) {
                JSONArray row = rows.getJSONArray(i);
                events.add(new Signal.Event(row.getLong(0), row.getLong(1), row.getDouble(2)));
            }
            ArrayList<Long> marks = new ArrayList<>();
            JSONArray manual = j.optJSONArray("marks");
            if (manual!=null) for (int i=0;i<manual.length();i++) marks.add(manual.getLong(i));
            return new Clip(new File(path.substring(0,path.length()-5)), j.getLong("time"),
                j.getLong("length"), j.getString("type"), j.getString("location"),
                j.getInt("part"),events,marks,j.optString("setup","旧版录制，未记录具体参数"),
                j.optString("session",""),j.optLong("offset",-1L));
        }
    }

    List<Clip> list() {
        ArrayList<Clip> result = new ArrayList<>();
        File[] files = dir.listFiles((d,n) -> n.endsWith(".mp4.json") || n.endsWith(".wav.json"));
        if (files != null) for (File file : files) {
            try {
                Clip c = Clip.read(file);
                if (c.file.isFile()) result.add(c);
            } catch (Exception ex) { Log.e("Store", "Unreadable index " + file,ex); }
        }
        result.sort((a,b) -> Long.compare(b.start, a.start));
        return result;
    }

    // Space available right now, without asking Android to evict another app's caches.
    long availableBytes() { return new android.os.StatFs(dir.getPath()).getAvailableBytes(); }

    boolean locked(Clip c) {
        return prefs.getBoolean("lock:"+c.file.getName(),!c.marks.isEmpty());
    }
    void lock(Clip c,boolean on) {
        synchronized (Store.class) {
            prefs.edit().putBoolean("lock:"+c.file.getName(),on).apply();
        }
    }
    private static final String STAGED = "materials.staged";
    private static final String MATTER = "matter:";

    String matter(String key) {
        return key == null || key.isEmpty() ? "" : prefs.getString(MATTER + key, "");
    }
    void setMatter(String key, String name) {
        if (key == null || key.isEmpty()) return;
        String clean = name == null ? "" : name.trim();
        synchronized (Store.class) {
            SharedPreferences.Editor editor = prefs.edit();
            if (clean.isEmpty()) editor.remove(MATTER + key);
            else editor.putString(MATTER + key, clean);
            editor.apply();
        }
    }
    Map<String, String> matters() {
        Map<String, String> result = new HashMap<>();
        prefs.getAll().forEach((k, v) -> {
            if (k != null && k.startsWith(MATTER) && v instanceof String s && !s.isEmpty()) {
                result.put(k.substring(MATTER.length()), s);
            }
        });
        return result;
    }
    List<String> allMatters() {
        TreeSet<String> set = new TreeSet<>(matters().values());
        return new ArrayList<>(set);
    }

    Set<String> staged() {
        Set<String> saved = prefs.getStringSet(STAGED, null);
        return saved == null ? new HashSet<>() : new HashSet<>(saved);
    }
    boolean isStaged(Clip c) {
        return c != null && staged().contains(c.file.getName());
    }
    void stage(Clip c) {
        if (c == null) return;
        synchronized (Store.class) {
            Set<String> set = staged();
            if (set.add(c.file.getName())) prefs.edit().putStringSet(STAGED, set).apply();
        }
    }
    boolean toggleStage(Clip c) {
        if (c == null) return false;
        synchronized (Store.class) {
            Set<String> set = staged();
            boolean added = set.add(c.file.getName());
            if (!added) set.remove(c.file.getName());
            prefs.edit().putStringSet(STAGED, set).apply();
            return added;
        }
    }
    void clearStaged() {
        synchronized (Store.class) {
            prefs.edit().remove(STAGED).apply();
        }
    }

    boolean remove(Clip c) {
        synchronized (Store.class) {
            if (locked(c) || !c.delete()) return false;
            Set<String> set = staged();
            SharedPreferences.Editor editor = prefs.edit()
                .remove("lock:"+c.file.getName())
                .remove(MATTER+c.file.getName());
            if (set.remove(c.file.getName())) editor.putStringSet(STAGED, set);
            editor.apply();
            return true;
        }
    }

    // Opt-in only. Files exported to MediaStore are never removed.
    boolean enoughSpace() {
        if (availableBytes() > RESERVE) return true;
        if (!prefs.getBoolean("loop", false)) return false;
        List<Clip> clips = list();
        Collections.reverse(clips);
        for (Clip c : clips) {
            if (c.events.isEmpty() && c.marks.isEmpty() && remove(c) && availableBytes() > RESERVE) return true;
        }
        return availableBytes() > RESERVE;
    }
}
