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
        Canvas cv = new Canvas(b); root.draw(cv);
        if (dlg != null) { cv.drawColor(0x99000000); int w = 1000;
            dlg.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1800, View.MeasureSpec.AT_MOST));
            dlg.layout(0, 0, w, dlg.getMeasuredHeight()); cv.translate(40, (2340 - dlg.getMeasuredHeight()) / 2f); dlg.draw(cv); }
        if (overlay != null) { int[] at = new int[2]; anchor.getLocationInWindow(at); int w = anchor.getWidth();
            overlay.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(600, View.MeasureSpec.AT_MOST));
            overlay.layout(0, 0, w, overlay.getMeasuredHeight()); cv.translate(at[0], at[1] + anchor.getHeight() + 18); overlay.draw(cv); }
        new File("/tmp/shots").mkdirs();
        try (OutputStream out = new FileOutputStream("/tmp/shots/" + name + ".jpg")) {
            Bitmap.createScaledBitmap(b, 540, 1170, true).compress(Bitmap.CompressFormat.JPEG, 80, out);
        }
    }
    static View overlay, anchor;
    static void settle() throws Exception { for (int i = 0; i < 6; i++) { Thread.sleep(40); shadowOf(Looper.getMainLooper()).idle(); } }
    static ListView findList(View v) {
        if (v instanceof ListView) return (ListView) v;
        if (v instanceof android.view.ViewGroup) for (int i = 0; i < ((android.view.ViewGroup) v).getChildCount(); i++) { ListView r = findList(((android.view.ViewGroup) v).getChildAt(i)); if (r != null) return r; }
        return null;
    }
    static View dlg;
    static void dialogShot(View root, android.app.Dialog d, String n) throws Exception { settle(); dlg = d.getWindow().getDecorView(); shot(root, n); dlg = null; }
    static long stamp = 1000;
    static void classify(android.content.ClipData c, float score) throws Exception {
        Object d = c.getDescription();
        java.lang.reflect.Method m = d.getClass().getDeclaredMethod("setConfidenceScores", java.util.Map.class); m.setAccessible(true);
        m.invoke(d, java.util.Map.of("url", score));
        Field f = d.getClass().getDeclaredField("mTimeStamp"); f.setAccessible(true); f.setLong(d, stamp++);
    }
    void run(String mode) throws Exception {
        MainActivity a = Robolectric.buildActivity(MainActivity.class).create().start().resume().visible().windowFocusChanged(true).get();
        View root = a.findViewById(R.id.root_frame);
        shot(root, mode + "-home");
        android.content.ClipboardManager cm = (android.content.ClipboardManager) a.getSystemService("clipboard");
        EditText in = a.findViewById(R.id.video_search_input);
        VideoSearchController vc = (VideoSearchController) field(a, "videos");
        AutoCompleteTextView ac = (AutoCompleteTextView) in;
        android.content.ClipData t = android.content.ClipData.newPlainText("", "ola mundo");
        classify(t, 0f); cm.setPrimaryClip(t); vc.checkClipboard(); settle();
        assertFalse(ac.isPopupShowing());
        // Perfil copiado: nao sugere; colocado a mao: avisa
        String perfil = "https://www.facebook.com/ana.silva";
        android.content.ClipData pf = android.content.ClipData.newPlainText("", perfil);
        classify(pf, 1f); cm.setPrimaryClip(pf); vc.checkClipboard(); settle();
        assertFalse("perfil sugerido", ac.isPopupShowing());
        ac.setText(perfil); settle(); assertFalse(ac.isPopupShowing());
        a.findViewById(R.id.video_search_button).performClick();
        android.app.AlertDialog nv = (android.app.AlertDialog) org.robolectric.shadows.ShadowDialog.getLatestDialog();
        assertTrue(nv.isShowing());
        assertTrue(((TextView) nv.findViewById(android.R.id.message)).getText().toString().contains("Facebook"));
        dialogShot(root, nv, mode + "-notvideo"); nv.dismiss();
        com.sergio.multidownload.ui.download.StorageAccessGate.ask(a, z -> { }, () -> { });
        android.app.Dialog sd = org.robolectric.shadows.ShadowDialog.getLatestDialog();
        dialogShot(root, sd, mode + "-storage"); sd.dismiss();
        ac.setText(""); settle();
        String url = "https://www.facebook.com/watch/?v=123456789";
        android.content.ClipData lk = android.content.ClipData.newPlainText("", "Ve isto " + url);
        classify(lk, 1f); cm.setPrimaryClip(lk); vc.checkClipboard(); settle();
        Object cl = field(vc, "clipboard");
        StringBuilder dbg = new StringBuilder("link=" + field(cl, "readLink") + " stamp=" + field(cl, "readStamp") + " st=" + cm.getPrimaryClipDescription().getClassificationStatus() + " ts=" + cm.getPrimaryClipDescription().getTimestamp() + " count=" + ac.getAdapter().getCount() + " att=" + ac.isAttachedToWindow() + " foc=" + ac.hasFocus() + " wf=" + ac.hasWindowFocus() + " len=" + ac.length() + " tries=" + field(cl, "tries"));
        boolean was = ac.isPopupShowing(); ac.showDropDown(); dbg.append(" direct=" + ac.isPopupShowing()); settle(); dbg.append(" after=" + ac.isPopupShowing());
        for (String x : org.robolectric.shadows.ShadowLog.getLogsForTag("MultiDownloader").stream().map(z -> z.msg).toList()) dbg.append("\n" + x);
        assertTrue(dbg.toString(), was);
        assertEquals(url, ac.getAdapter().getItem(0));
        View pop = shadowOf(a.getApplication()).getLatestPopupWindow().getContentView().getRootView();
        overlay = pop; anchor = a.findViewById(R.id.video_search_box);
        shot(root, mode + "-suggest"); overlay = null;
        ac.dismissDropDown();
        // Tocar no campo volta a sugerir
        ac.performClick(); assertTrue(ac.isPopupShowing());
        // Escrever outra coisa esconde; parte do link mostra
        ac.setText("kizomba"); settle(); assertFalse(ac.isPopupShowing());
        ac.setText("face"); settle(); assertEquals(1, ac.getAdapter().getCount());
        ac.setText(""); settle();
        ac.performClick();
        ac.getOnItemClickListener();
        ListView pl = findList(shadowOf(a.getApplication()).getLatestPopupWindow().getContentView().getRootView());
        pl.performItemClick(pl.getChildAt(0), 0, 0); settle();
        assertEquals(url, in.getText().toString());
        assertFalse(ac.isPopupShowing());
        vc.checkClipboard(); settle();
        assertFalse(ac.isPopupShowing());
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
