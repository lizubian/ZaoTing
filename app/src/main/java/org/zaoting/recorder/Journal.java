package org.zaoting.recorder;

import android.util.Log;
import org.json.JSONArray;
import java.util.*;

/** User statements are separate from automatic camera/clock observations. */
final class Journal {
    static final String INCIDENT="现场补记", CONTACT="沟通处理", AGAIN="再次发生";
    record Note(String id,long time,long saved,String kind,String where,String detail,String result) {
        String line() {
            return kind+" · "+where+" · "+detail+(result.isEmpty()?"":"\n"+result);
        }
    }
    record Entry(Store.Clip clip,Note note) {
        long time() { return clip!=null ? clip.start() : note.time(); }
        String key() { return clip!=null ? clip.file().getName() : note.id(); }
        String title() { return clip!=null ? (clip.audio()?"录音 · ":"")+clip.type()+"  ·  "+Store.duration(clip.length()) : note.kind()+"  ·  "+note.where(); }
        String detail() {
            if (clip==null) return note.detail();
            return (clip.place().isEmpty()?"":clip.place()+"  ·  ")+clip.marks().size()+" 处手动标记   "+clip.events().size()+" 处自动标记";
        }
    }

    static void save(Store store,Note n) {
        String row=new JSONArray().put(n.time()).put(n.saved()).put(n.kind()).put(n.where())
            .put(n.detail()).put(n.result()).toString();
        store.prefs.edit().putString(n.id(),row).apply();
    }

    static List<Entry> all(Store store) {
        ArrayList<Entry> entries=new ArrayList<>();
        for (Store.Clip clip:store.list()) entries.add(new Entry(clip,null));
        store.prefs.getAll().forEach((key,value)->{
            if (!key.startsWith("note:")) return;
            try {
                JSONArray row=new JSONArray((String)value);
                entries.add(new Entry(null,new Note(key,row.getLong(0),row.getLong(1),row.getString(2),
                    row.getString(3),row.getString(4),row.getString(5))));
            } catch (Exception e) { Log.w("Journal","Unreadable note",e); }
        });
        entries.sort(Comparator.comparingLong(Entry::time).reversed());
        return entries;
    }
}
