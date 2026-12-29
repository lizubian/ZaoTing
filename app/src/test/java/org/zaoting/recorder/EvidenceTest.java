package org.zaoting.recorder;

import org.junit.Test;
import java.io.*;
import java.util.*;
import java.util.zip.*;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.Assert.*;
import static org.zaoting.recorder.Journal.*;

public class EvidenceTest {
    private Entry note(String kind,String text,long ms) {
        return new Entry(null,new Note("note:1",ms,ms+2000,kind,"卧室",text,"备注"));
    }

    @Test public void digestAndCopyUseIdenticalBytes() throws Exception {
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        String hash=Evidence.digest(new ByteArrayInputStream("abc".getBytes(UTF_8)),bytes);
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",hash);
        assertArrayEquals("abc".getBytes(UTF_8),bytes.toByteArray());
        assertNotEquals(hash,Evidence.digest(new ByteArrayInputStream("abd".getBytes(UTF_8)),null));
    }

    @Test public void copySpansUnevenBlocks() throws Exception {
        byte[] source=new byte[650013];
        new Random(10).nextBytes(source);
        ByteArrayOutputStream copy=new ByteArrayOutputStream();
        String digest=Evidence.digest(new ByteArrayInputStream(source),copy);
        assertEquals(digest,Evidence.digest(new ByteArrayInputStream(copy.toByteArray()),null));
        assertArrayEquals(source,copy.toByteArray());
    }

    @Test public void blankDraftsDoNotAssertExamples() {
        for (int i=0;i<Drafts.NAMES.length;i++) {
            String draft=Drafts.compose(i,Collections.emptyList());
            assertTrue(draft.contains("【填写】"));
            assertFalse(draft.contains("相关记录"));
            for (String sample:Drafts.EXAMPLES) assertFalse(draft.contains(sample));
            assertFalse(draft.contains("梧桐苑"));
            assertFalse(draft.contains("物业上门劝阻"));
        }
    }

    @Test public void statementNamesContactAndRecurrenceInOrder() {
        List<Entry> entries=Arrays.asList(note(INCIDENT,"敲击声",1000),note(CONTACT,"工单 4567",2000),note(AGAIN,"再次听见",3000));
        String draft=Drafts.compose(3,entries);
        assertTrue(draft.indexOf("敲击声")>=0);
        assertTrue(draft.indexOf("敲击声")<draft.indexOf("工单 4567"));
        assertTrue(draft.indexOf("工单 4567")<draft.indexOf("再次听见"));
        assertTrue(draft.contains("〔3〕"+Store.stamp(3000)));
        assertTrue(draft.contains("再次发生"));
    }

    @Test public void notesOnlyPackageIncludesNoUnselectedDataOrMedia() throws Exception {
        List<Entry> selected=Arrays.asList(note(INCIDENT,"撞击及振动",2000),note(CONTACT,"受理 001",3000));
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        try (ZipOutputStream zip=new ZipOutputStream(bytes)) {
            Evidence.pack(zip,selected,"用户编辑后的草稿");
        }
        Map<String,String> contents=new HashMap<>();
        try (ZipInputStream zip=new ZipInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
            ZipEntry entry;
            while ((entry=zip.getNextEntry())!=null) contents.put(entry.getName(),new String(zip.readAllBytes(),UTF_8));
        }
        assertEquals(3,contents.size());
        assertTrue(contents.get("打印版.html").contains("用户编辑后的草稿"));
        assertEquals("用户编辑后的草稿",contents.get("沟通草稿.txt"));
        String index=contents.get("材料目录.txt");
        assertTrue(index.contains("撞击及振动"));
        assertTrue(index.contains("受理 001"));
        assertTrue(index.indexOf("〔1〕")<index.indexOf("〔2〕"));
        assertFalse(index.contains("再次发生"));
    }

    @Test public void printableDoesNotTreatUserTextAsMarkup() {
        String html=Evidence.printable("</article><img src=x>","<script>test()</script> & 1");
        assertFalse(html.contains("<img"));
        assertFalse(html.contains("<script"));
        assertTrue(html.contains("&lt;img src=x&gt;"));
        assertTrue(html.contains("&amp; 1"));
    }

    @Test public void clipDraftIncludesNoInventedImpact() {
        Store.Clip clip=new Store.Clip(new File("old.mp4"),3000L,66000L,"设备低频","走廊",1,
            Collections.emptyList(),Arrays.asList(300L),"旧版");
        String draft=Drafts.compose(1,Collections.singletonList(new Entry(clip,null)));
        assertTrue(draft.contains("设备低频"));
        assertTrue(draft.contains("01:06"));
        assertTrue(draft.contains("走廊"));
        assertFalse(draft.contains("失眠"));
        assertFalse(draft.contains("超标"));
    }
}
