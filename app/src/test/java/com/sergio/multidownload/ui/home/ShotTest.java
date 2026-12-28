package com.sergio.multidownload.ui.home;

import static org.junit.Assert.*;
import android.graphics.*;
import android.os.Looper;
import android.view.View;
import android.widget.*;
import com.sergio.multidownload.R;
import com.sergio.multidownload.ui.MainActivity;
import org.json.*;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import java.io.*;
import java.nio.file.*;
import java.lang.reflect.Field;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, shadows = ShotTest.Env.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class ShotTest {
    @Implements(android.os.Environment.class)
    public static class Env extends org.robolectric.shadows.ShadowEnvironment {
        @Implementation protected static boolean isExternalStorageManager() { return true; }
    }
    static Object field(Object o, String n) throws Exception {
        Field f = o.getClass().getDeclaredField(n); f.setAccessible(true); return f.get(o);
    }
    static void shot(View root, String name) throws Exception {
        for (int i = 0; i < 2; i++) {
            root.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(2340, View.MeasureSpec.EXACTLY));
            root.layout(0, 0, 1080, 2340);
        }
        Bitmap b = Bitmap.createBitmap(1080, 2340, Bitmap.Config.ARGB_8888);
        root.draw(new Canvas(b));
        new File("/tmp/shots").mkdirs();
        try (OutputStream out = new FileOutputStream("/tmp/shots/" + name + ".jpg")) {
            Bitmap.createScaledBitmap(b, 540, 1170, true).compress(Bitmap.CompressFormat.JPEG, 80, out);
        }
    }
    static long stamp = 1000;
    static void classify(android.content.ClipData c, float score) throws Exception {
        Object d = c.getDescription();
        java.lang.reflect.Method m = d.getClass().getDeclaredMethod("setConfidenceScores", java.util.Map.class); m.setAccessible(true);
        m.invoke(d, new android.util.ArrayMap<>(java.util.Map.of("url", score)));
        Field f = d.getClass().getDeclaredField("mTimeStamp"); f.setAccessible(true); f.setLong(d, stamp++);
    }
    void run(String mode) throws Exception {
        MainActivity a = Robolectric.buildActivity(MainActivity.class).create().start().resume().visible().get();
        View root = a.findViewById(R.id.root_frame);
        shot(root, mode + "-home");
        android.content.ClipboardManager cm = (android.content.ClipboardManager) a.getSystemService("clipboard");
        EditText in = a.findViewById(R.id.video_search_input);
        View card = a.findViewById(R.id.clipboard_card);
        VideoSearchController vc = (VideoSearchController) field(a, "videos");
        // Texto normal: sem sugestao
        android.content.ClipData t = android.content.ClipData.newPlainText("", "ola mundo");
        classify(t, 0f); cm.setPrimaryClip(t); vc.onWindowFocus();
        assertEquals(View.GONE, card.getVisibility());
        // Link: sugere, cola no campo, nao volta a sugerir
        android.content.ClipData l = android.content.ClipData.newPlainText("", "Ve isto https://www.facebook.com/watch/?v=123456789");
        classify(l, 1f); cm.setPrimaryClip(l); vc.onWindowFocus();
        assertEquals(View.VISIBLE, card.getVisibility());
        shot(root, mode + "-suggest");
        a.findViewById(R.id.clipboard_paste).performClick();
        assertEquals("https://www.facebook.com/watch/?v=123456789", in.getText().toString());
        assertEquals(View.GONE, card.getVisibility());
        vc.onWindowFocus();
        assertEquals(View.GONE, card.getVisibility());
        shot(root, mode + "-pasted");
        a.findViewById(R.id.video_search_button).performClick();
        assertFalse(vc.isOpen());
        assertNotNull(org.robolectric.shadows.ShadowDialog.getLatestDialog().findViewById(R.id.option_quality_spinner));
        a.findViewById(R.id.video_search_close).performClick();
        assertEquals("", in.getText().toString());
        VideoSearchController c = (VideoSearchController) field(a, "videos");
        ((EditText) a.findViewById(R.id.video_search_input)).setText("kizomba angola");
        a.findViewById(R.id.video_search_button).performClick();
        assertTrue(c.isOpen());
        shot(root, mode + "-loading");
        VideoAdapter ad = (VideoAdapter) field(c, "adapter");
        // A pesquisa real nao corre na JVM: usa a saida verdadeira do yt-dlp.
        ((VideoSearch) field(c, "search")).cancel();
        ad.reset(true);
        String first = null, second = null;
        for (String l : Files.readAllLines(Paths.get("/tmp/search.jsonl"))) {
            JSONObject v = VideoSearch.parse(l);
            if (v == null) continue;
            if (first == null) first = v.getString("id"); else if (second == null) second = v.getString("id");
            ad.add(v);
        }
        ad.finishLoading();
        ListView list = a.findViewById(R.id.video_results);
        shot(root, mode + "-r0");
        for (int i = 0; i < 40; i++) { Thread.sleep(150); shadowOf(Looper.getMainLooper()).idle(); }
        shot(root, mode + "-results");
        ad.updateDownloads(new JSONArray()
            .put(new JSONObject().put("url", "https://www.youtube.com/watch?v=" + first).put("status", "A descarregar").put("progress", 42))
            .put(new JSONObject().put("url", "https://www.youtube.com/watch?v=" + second).put("status", "Guardado")), list);
        shot(root, mode + "-progress");
        // Capa -> navegador -> voltar aos resultados -> voltar ao Inicio
        list.getChildAt(0).findViewById(R.id.video_open).performClick();
        assertEquals(View.VISIBLE, a.findViewById(R.id.browser_panel).getVisibility());
        a.onBackPressed();
        assertEquals(View.GONE, a.findViewById(R.id.browser_panel).getVisibility());
        assertTrue(c.isOpen());
        // Descarregar abre o dialogo (segundo: Guardado)
        list.getChildAt(1).findViewById(R.id.video_download).performClick();
        assertNotNull(org.robolectric.shadows.ShadowDialog.getLatestDialog()
            .findViewById(R.id.option_quality_spinner));
        a.onBackPressed();
        assertFalse(c.isOpen());
        assertEquals(View.VISIBLE, a.findViewById(R.id.home_scroll).getVisibility());
    }
    @Test @Config(qualifiers = "pt-w360dp-h780dp-notnight-xxhdpi") public void day() throws Exception { run("day"); }
    @Test @Config(qualifiers = "pt-w360dp-h780dp-night-xxhdpi") public void night() throws Exception { run("night"); }
}
