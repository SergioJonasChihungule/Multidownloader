package com.sergio.multidownload.ui;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;
import android.content.Intent;
import android.graphics.*;
import android.os.Looper;
import android.view.View;
import android.widget.*;
import com.sergio.multidownload.R;
import com.sergio.multidownload.data.DownloadStore;
import com.sergio.multidownload.download.engine.*;
import com.sergio.multidownload.download.fetch.VideoLister;
import com.sergio.multidownload.ui.download.*;
import org.json.*;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import java.io.*;
import java.lang.reflect.Field;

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
    static View dlg;
    static void shot(View root, String name) throws Exception {
        for (int i = 0; i < 2; i++) {
            root.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(2340, View.MeasureSpec.EXACTLY));
            root.layout(0, 0, 1080, 2340);
        }
        Bitmap b = Bitmap.createBitmap(1080, 2340, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(b); root.draw(cv);
        if (dlg != null) { cv.drawColor(0x99000000); int w = 1015;
            dlg.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1989, full ? View.MeasureSpec.EXACTLY : View.MeasureSpec.AT_MOST));
            dlg.layout(0, 0, w, dlg.getMeasuredHeight()); cv.translate(32, (2340 - dlg.getMeasuredHeight()) / 2f); dlg.draw(cv); }
        new File("/tmp/shots").mkdirs();
        try (OutputStream out = new FileOutputStream("/tmp/shots/" + name + ".jpg")) {
            Bitmap.createScaledBitmap(b, 540, 1170, true).compress(Bitmap.CompressFormat.JPEG, 80, out);
        }
    }
    static boolean full;
    static void settle() throws Exception { for (int i = 0; i < 8; i++) { Thread.sleep(50); shadowOf(Looper.getMainLooper()).idle(); } }
    static int count(android.content.Context c, String st) { int n = 0; JSONArray l = DownloadStore.read(c); for (int i = 0; i < l.length(); i++) if (l.optJSONObject(i).optString("status").startsWith(st)) n++; return n; }

    void run(String mode) throws Exception {
        org.robolectric.android.controller.ActivityController<MainActivity> ctl = Robolectric.buildActivity(MainActivity.class);
        shadowOf(RuntimeEnvironment.getApplication().getPackageManager()).setSystemFeature("android.software.picture_in_picture", true);
        MainActivity a = ctl.create().start().resume().visible().get();
        View root = a.findViewById(R.id.root_frame);
        String[][] rows = {{"Coração de Mãe - Anselmo Ralph.mp4", "Guardado", "https://www.youtube.com/watch?v=a", "v"},
            {"Kizomba mix.mp3", "Guardado", "https://www.youtube.com/watch?v=b", "a"},
            {"Video da praia", "Falhou", "https://www.facebook.com/reel/99?s=segredo", "v"},
            {"Outra musica", "Pendente", "https://www.youtube.com/watch?v=d", "a"},
            {"Mais uma", "Pendente", "https://www.youtube.com/watch?v=e", "a"}};
        for (String[] r : rows) { long id = DownloadStore.add(a, r[2], r[3].equals("a"), 720, r[3].equals("a"));
            DownloadStore.update(a, id, r[1], 0, r[0], r[1].equals("Falhou") ? "O servidor recusou o download (403)." : "Vídeo · 12 MB");
            Thread.sleep(3); }
        a.findViewById(R.id.nav_recents).performClick(); settle();
        LinearLayout list = a.findViewById(R.id.recents_list);
        assertEquals(5, list.getChildCount());
        shot(root, mode + "-recents");
        EditText in = a.findViewById(R.id.recents_search);
        View before = list.getChildAt(0);
        in.setText("CORACAO"); settle(); assertEquals(1, list.getChildCount());
        shot(root, mode + "-search");
        in.setText(""); settle(); assertEquals(5, list.getChildCount());
        a.findViewById(R.id.recents_type_audio).performClick(); settle(); assertEquals(3, list.getChildCount());
        a.onBackPressed(); settle(); assertEquals(5, list.getChildCount());
        a.findViewById(R.id.recents_type_video).performClick(); in.setText("zzz"); settle(); shot(root, mode + "-none");
        // selecao: escondido sai; selecionar tudo so apanha o visivel
        a.onBackPressed(); settle(); assertEquals(5, list.getChildCount());
        for (int i = 0; i < 5; i++) if (((TextView) list.getChildAt(i).findViewById(R.id.item_title)).getText().toString().startsWith("Cora")) { assertTrue(list.getChildAt(i).performLongClick()); break; }
        settle();
        a.findViewById(R.id.recents_type_audio).performClick(); settle();
        assertEquals(View.GONE, a.findViewById(R.id.recents_selection_bar).getVisibility());
        a.onBackPressed(); settle();
        // relatorio
        JSONArray l = DownloadStore.read(a);
        for (int i = 0; i < l.length(); i++) if (l.getJSONObject(i).getString("status").startsWith("Falhou")) {
            String rep = ErrorReport.read(a, l.getJSONObject(i)); System.out.println("REP0 " + rep.replace("\n", " | ")); assertFalse(rep.contains("segredo")); }
        // leitor e janela flutuante
        a.cofre.showRecentPlayer(android.net.Uri.parse("file:///tmp/x.mp4"), "Coração de Mãe", 0, 1, false, null); settle();
        assertEquals(View.VISIBLE, a.findViewById(R.id.vault_player_floating).getVisibility());
        a.cofre.showRecentPlayerControls(); settle();
        shot(root, mode + "-player");
        a.onPictureInPictureModeChanged(true, a.getResources().getConfiguration()); settle();
        assertEquals(View.GONE, a.findViewById(R.id.vault_player_top).getVisibility());
        a.cofre.showRecentPlayerControls(); settle();
        assertEquals(View.GONE, a.findViewById(R.id.vault_player_center).getVisibility());
        a.onPictureInPictureModeChanged(false, a.getResources().getConfiguration()); settle();
        assertEquals(View.VISIBLE, a.findViewById(R.id.vault_player_top).getVisibility());
        ctl.pause().stop().start().resume(); settle();
        a.onBackPressed(); settle();
        assertFalse(a.cofre.isRecentPlayerVisible());
        // playlist pelo campo
        a.findViewById(R.id.nav_home).performClick();
        ((EditText) a.findViewById(R.id.video_search_input)).setText("https://youtube.com/playlist?list=PLabc&si=x");
        a.findViewById(R.id.video_search_button).performClick(); settle();
        android.app.Dialog d = org.robolectric.shadows.ShadowDialog.getLatestDialog();
        ListView pl = d.findViewById(R.id.playlist_videos); assertNotNull(pl);
        full = true; dlg = d.getWindow().getDecorView(); shot(root, mode + "-pl-empty");
        PlaylistDialog pd = (PlaylistDialog) field(((AdapterHolder.of(pl.getAdapter()))), "this$0");
        VideoLister lister = (VideoLister) field(pd, "lister"); lister.cancel(); settle();
        VideoLister.Listener li = (VideoLister.Listener) field(lister, "listener");
        for (int i = 0; i < 40; i++) li.onVideo(new JSONObject().put("id", "vid" + i).put("title", "Música número " + i + (i == 1 ? " com um título muito comprido que ocupa duas linhas inteiras" : "")).put("duration", 180 + i).put("playlist_title", "As melhores kizombas de 2026"));
        li.onFinished(false); settle();
        shot(root, mode + "-pl");
        pl.performItemClick(pl.getChildAt(0), 0, 0); pl.performItemClick(pl.getChildAt(2), 2, 2); settle();
        assertEquals("Descarregar 38", ((TextView) d.findViewById(R.id.playlist_download)).getText().toString());
        ((Spinner) d.findViewById(R.id.playlist_format)).setSelection(4); settle();
        shot(root, mode + "-pl2");
        while (shadowOf(a.getApplication()).getNextStartedService() != null) { }
        d.findViewById(R.id.playlist_download).performClick(); settle(); dlg = null;
        Intent it = null, n; while ((n = shadowOf(a.getApplication()).getNextStartedService()) != null) if ("playlist".equals(n.getAction())) it = n;
        assertNotNull(it); assertTrue(it.getBooleanExtra("mp3", false));
        assertFalse(d.isShowing());
        // video dentro da playlist
        a.findViewById(R.id.nav_home).performClick();
        ((EditText) a.findViewById(R.id.video_search_input)).setText("https://youtube.com/watch?v=abc&list=PLabc");
        a.findViewById(R.id.video_search_button).performClick(); settle();
        d = org.robolectric.shadows.ShadowDialog.getLatestDialog();
        full = false; dlg = d.getWindow().getDecorView(); shot(root, mode + "-options"); dlg = null;
        d.findViewById(R.id.option_playlist).performClick(); settle();
        assertNotNull(org.robolectric.shadows.ShadowDialog.getLatestDialog().findViewById(R.id.playlist_videos));
        org.robolectric.shadows.ShadowDialog.getLatestDialog().cancel();
        // servico
        YtDlpService s = Robolectric.buildService(YtDlpService.class).create().get();
        s.onStartCommand(it, 0, 1);
        long t0 = System.currentTimeMillis(); int peak = 0;
        for (int i = 0; i < 100 && DownloadStore.read(a).length() < 43; i++) { Thread.sleep(100); shadowOf(Looper.getMainLooper()).idle(); }
        assertEquals(43, DownloadStore.read(a).length());
        System.out.println("FILA ms=" + (System.currentTimeMillis() - t0) + " pend=" + count(a, "Pendente") + " falhou=" + count(a, "Falhou") + " prep=" + count(a, "A "));
        a.findViewById(R.id.nav_recents).performClick(); settle(); shot(root, mode + "-queue");
        s.onStartCommand(new Intent().setAction("cancel_pending"), 0, 2);
        for (int i = 0; i < 40 && count(a, "Pendente") > 0; i++) { Thread.sleep(100); shadowOf(Looper.getMainLooper()).idle(); }
        assertEquals(0, count(a, "Pendente"));
        for (int i = 0; i < 100 && s.activeJobs.get() > 0; i++) { Thread.sleep(100); shadowOf(Looper.getMainLooper()).idle(); }
        l = DownloadStore.read(a);
        System.out.println("FIM ativos=" + s.activeJobs.get() + " falhou=" + count(a, "Falhou") + " canc=" + count(a, "Cancelado") + " outros=" + count(a, "A "));
        for (int i = 0; i < l.length(); i++) if (l.getJSONObject(i).getString("status").startsWith("Falhou") && l.getJSONObject(i).getString("url").contains("vid")) {
            System.out.println("REP1 " + ErrorReport.read(a, l.getJSONObject(i)).replace("\n", " | ")); break; }
        assertTrue(s.activeJobs.get() >= 0);
    }
    static class AdapterHolder { static Object of(ListAdapter a) { return a instanceof WrapperListAdapter ? ((WrapperListAdapter) a).getWrappedAdapter() : a; } }
    @Test @Config(qualifiers = "pt-w360dp-h780dp-notnight-xxhdpi") public void day() throws Exception { run("day"); }
}
