package com.sergio.multidownload.ui.video;

import static org.junit.Assert.*;
import android.app.*; import android.content.*; import android.graphics.*; import android.os.*; import android.view.*; import android.widget.*;
import androidx.test.platform.app.InstrumentationRegistry;
import com.sergio.multidownload.R;
import com.sergio.multidownload.ui.MainActivity;
import org.junit.*; import org.junit.runners.MethodSorters;
import java.io.*; import java.lang.reflect.*; import java.util.concurrent.*;

@FixMethodOrder(MethodSorters.NAME_ASCENDING)
public class PlayerDeviceTest {
    Instrumentation in = InstrumentationRegistry.getInstrumentation();
    MainActivity a;
    interface Cond { boolean ok() throws Exception; }
    <T> T ui(Callable<T> c) throws Exception { FutureTask<T> t=new FutureTask<>(c); in.runOnMainSync(t); return t.get(); }
    void run(Runnable r) { in.runOnMainSync(r); }
    void until(String what, Cond c) throws Exception { long end=SystemClock.uptimeMillis()+20000;
        while(SystemClock.uptimeMillis()<end){ if(ui(c::ok)) return; SystemClock.sleep(80);} shot("FALHA-"+what.replace(' ','_')); fail(what+" | "+state()); }
    String state() { try { return ui(() -> { androidx.media3.exoplayer.ExoPlayer p=(androidx.media3.exoplayer.ExoPlayer) get(pb(),"player"); if(p==null) return "sem player"; androidx.media3.exoplayer.DecoderCounters c=p.getVideoDecoderCounters(); if(c!=null) c.ensureUpdated(); return "estado="+p.getPlaybackState()+" toca="+p.isPlaying()+" sup="+p.getPlaybackSuppressionReason()+" pos="+p.getCurrentPosition()+" buf="+p.getBufferedPosition()+" vel="+p.getPlaybackParameters()+" erro="+p.getPlayerError()+" fmt="+p.getVideoFormat()+" tam="+p.getVideoSize().width+"x"+p.getVideoSize().height+" frames="+(c==null?"-":c.renderedOutputBufferCount+"/"+c.droppedBufferCount+" in="+c.queuedInputBufferCount)+" surf="+((View)get(pc(),"surface")).getWidth()+"x"+((View)get(pc(),"surface")).getHeight()+" cortina="+((View)get(pc(),"curtain")).getVisibility(); }); } catch(Exception e) { return e.toString(); } }
    static Object get(Object o,String f) throws Exception { Class<?> k=o.getClass(); while(k!=null){ try{ Field x=k.getDeclaredField(f); x.setAccessible(true); return x.get(o);}catch(NoSuchFieldException e){k=k.getSuperclass();}} throw new NoSuchFieldException(f); }
    void shell(String c) throws Exception { ParcelFileDescriptor p=in.getUiAutomation().executeShellCommand(c); try(InputStream i=new ParcelFileDescriptor.AutoCloseInputStream(p)){ while(i.read()>=0); } }
    void shot(String n) throws Exception { SystemClock.sleep(500); Bitmap b=in.getUiAutomation().takeScreenshot(); File d=new File("/sdcard/shots"); d.mkdirs(); try(FileOutputStream o=new FileOutputStream(new File(d,n+".png"))){ b.compress(Bitmap.CompressFormat.PNG,100,o);} }
    void click(int id) { run(() -> assertTrue(a.findViewById(id).performClick())); }
    VideoPlayerController pc() throws Exception { return (VideoPlayerController) get(a.gallery,"player"); }
    VideoPlayback pb() throws Exception { return (VideoPlayback) get(pc(),"playback"); }
    long pos() throws Exception { return ui(() -> pb().position()); }
    void launch() throws Exception { Intent i=new Intent(in.getTargetContext(),MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_CLEAR_TASK); a=(MainActivity) in.startActivitySync(i); SystemClock.sleep(800); }
    void tab() throws Exception { click(R.id.nav_videos); until("biblioteca", () -> ((GridView)a.findViewById(R.id.videos_grid)).getCount()>0); SystemClock.sleep(1500); }
    void chip(int i) { run(() -> ((ViewGroup)((ViewGroup)a.findViewById(R.id.videos_tabs_scroll)).getChildAt(0)).getChildAt(i).performClick()); }
    void open(String title) throws Exception { run(() -> { GridView g=a.findViewById(R.id.videos_grid); for(int i=0;i<g.getCount();i++){ VideosAdapter.Row r=(VideosAdapter.Row) g.getItemAtPosition(i); if(r.videos.get(0).title.equals(title)){ g.performItemClick(null,i,i); return; } } fail("sem "+title); }); until("primeira imagem "+title, () -> a.findViewById(R.id.video_player_curtain).getVisibility()==View.GONE); }
    void option(String text) throws Exception { until("opcao "+text, () -> { LinearLayout l=a.findViewById(R.id.video_sheet_list); if(!a.findViewById(R.id.video_sheet).isShown()) return false; for(int i=0;i<l.getChildCount();i++) if(((TextView)l.getChildAt(i).findViewById(R.id.option_text)).getText().toString().contains(text)) { l.getChildAt(i).performClick(); return true;} return false; }); }
    void touch(int action,long down,float... xy) { int n=xy.length/2; MotionEvent.PointerProperties[] p=new MotionEvent.PointerProperties[n]; MotionEvent.PointerCoords[] c=new MotionEvent.PointerCoords[n]; for(int i=0;i<n;i++){ p[i]=new MotionEvent.PointerProperties(); p[i].id=i; p[i].toolType=MotionEvent.TOOL_TYPE_FINGER; c[i]=new MotionEvent.PointerCoords(); c[i].x=xy[2*i]; c[i].y=xy[2*i+1]; c[i].pressure=1; c[i].size=1; }
        MotionEvent e=MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,n,p,c,0,0,1,1,0,0,InputDevice.SOURCE_TOUCHSCREEN,0); in.getUiAutomation().injectInputEvent(e,true); }
    void swipe(float x1,float y1,float x2,float y2,boolean lift) { long d=SystemClock.uptimeMillis(); touch(0,d,x1,y1); for(int i=1;i<=12;i++){ SystemClock.sleep(16); touch(2,d,x1+(x2-x1)*i/12,y1+(y2-y1)*i/12);} if(lift) touch(1,d,x2,y2); }
    void tap(float x,float y){ long d=SystemClock.uptimeMillis(); touch(0,d,x,y); SystemClock.sleep(30); touch(1,d,x,y); }

    @Before public void clean() throws Exception { shell("cmd uimode night no"); in.getTargetContext().getSharedPreferences("video",0).edit().clear().commit(); in.getTargetContext().getSharedPreferences("multidownload",0).edit().putBoolean("all_files_asked",true).commit(); }
    @After public void end() throws Exception { if(a!=null) run(() -> a.finish()); SystemClock.sleep(800); }

    @Test public void a_library() throws Exception {
        launch(); shot("00-inicio"); tab(); shot("01-grelha-claro");
        click(R.id.videos_layout); shot("02-lista-claro"); chip(2); shot("03-pastas-claro");
        run(() -> { GridView g=a.findViewById(R.id.videos_grid); g.performItemClick(null,0,0); }); shot("04-pasta-aberta");
        run(() -> a.onBackPressed()); chip(1); shot("05-por-acabar-vazio"); chip(0);
        run(() -> ((EditText)a.findViewById(R.id.videos_filter)).setText("nao ha"));
        until("procura sem acento", () -> ((GridView)a.findViewById(R.id.videos_grid)).getCount()==1);
        run(() -> a.onBackPressed()); assertTrue(ui(() -> a.gallery.isVisible()));
    }

    @Test public void b_player() throws Exception {
        launch(); tab(); open("Viagem");
        until("a tocar", () -> pb().position()>1500); shot("10-leitor");
        until("legenda ao lado, acentos", () -> { TextView t=a.findViewById(R.id.video_player_subtitle); return t.isShown() && t.getText().toString().contains("Não há ligação"); }); shot("11-legenda-ficheiro");
        click(R.id.video_player_options); shot("12-opcoes-claro");
        option("Legendas"); shot("13-legendas-claro"); option("Francês"); until("legenda embutida", () -> ((TextView)a.findViewById(R.id.video_player_subtitle)).getText().toString().contains("Bonjour"));
        click(R.id.video_player_options); option("Faixa de áudio"); shot("14-audio"); option("Inglês");
        until("audio ingles", () -> { for(VideoPlayback.Choice c: pb().audioTracks()) if(c.selected && c.label.startsWith("Inglês")) return true; return false; });
        click(R.id.video_player_options); option("Legendas"); option("Escolher um ficheiro"); option("extra.vtt"); until("legenda escolhida", () -> ((TextView)a.findViewById(R.id.video_player_subtitle)).getText().toString().contains("Outra legenda"));
        until("audio mantem-se", () -> { for(VideoPlayback.Choice c: pb().audioTracks()) if(c.selected && c.label.startsWith("Inglês")) return true; return false; });
        click(R.id.video_player_options); option("Velocidade"); option("2×"); assertEquals("2×", ui(() -> ((TextView)a.findViewById(R.id.video_player_speed)).getText().toString()));
        long p, moved;
        run(() -> { try { pb().setSpeed(1f);} catch(Exception e){ throw new RuntimeException(e);} });
        // trecho
        run(() -> { try { pb().seekTo(5000);} catch(Exception e){ throw new RuntimeException(e);} }); SystemClock.sleep(600);
        click(R.id.video_player_options); option("Repetir um trecho"); SystemClock.sleep(1500); shot("15-trecho"); click(R.id.video_player_loop);
        long b=ui(() -> pb().loopEnd()), s=ui(() -> pb().loopStart()); assertTrue(b>s);
        long max=0; int wraps=0; long last=pos(); for(int i=0;i<130;i++){ SystemClock.sleep(80); long n=pos(); if(n<last-300) wraps++; last=n; max=Math.max(max,n);} assertTrue("voltas "+wraps, wraps>=2); assertTrue("passou "+(max-b), max<b+250); click(R.id.video_player_loop);
        assertTrue(ui(() -> pb().loopStart())<0);
        // imagem a imagem
        click(R.id.video_player_play); SystemClock.sleep(400); p=pos(); for(int i=0;i<3;i++){ click(R.id.video_player_step_forward); SystemClock.sleep(300);} moved=pos()-p; assertTrue("passo "+moved, moved>=90 && moved<=130); shot("16-parado");
        // captura
        File cap=new File("/sdcard/MultiDownloader/capturas"); click(R.id.video_player_options); option("Capturar imagem"); until("captura", () -> cap.list()!=null && cap.list().length>0); SystemClock.sleep(800);
        Bitmap c=BitmapFactory.decodeFile(cap.listFiles()[0].getPath()); assertEquals(1280,c.getWidth()); try(InputStream i=new FileInputStream(cap.listFiles()[0]); OutputStream o=new FileOutputStream("/sdcard/shots/17-captura.jpg")){ byte[] x=new byte[1<<20]; int r; while((r=i.read(x))>0) o.write(x,0,r);}
        click(R.id.video_player_play);
        // gestos
        int w=ui(() -> a.findViewById(R.id.video_player_panel).getWidth()), h=ui(() -> a.findViewById(R.id.video_player_panel).getHeight());
        run(() -> { try { pb().seekTo(0);} catch(Exception e){ throw new RuntimeException(e);} }); SystemClock.sleep(500); p=pos();
        tap(w*.9f,h*.3f); SystemClock.sleep(90); tap(w*.9f,h*.3f); SystemClock.sleep(250); tap(w*.9f,h*.3f); SystemClock.sleep(200); moved=pos()-p; shot("18-avancar"); assertTrue("toques "+moved, moved>=20000 && moved<23000);
        swipe(w*.8f,h*.75f,w*.8f,h*.1f,true); SystemClock.sleep(200); shot("19-volume"); assertTrue("reforco", ui(() -> pb().boost())>0);
        swipe(w*.2f,h*.7f,w*.2f,h*.5f,true); assertTrue(ui(() -> a.getWindow().getAttributes().screenBrightness)>0);
        swipe(w*.7f,h*.3f,w*.3f,h*.3f,false); shot("20-arrastar"); touch(1,SystemClock.uptimeMillis(),w*.3f,h*.3f); SystemClock.sleep(300);
        long d=SystemClock.uptimeMillis(); touch(0,d,w*.45f,h*.3f); touch(5|(1<<8),d,w*.45f,h*.3f,w*.55f,h*.3f); for(int i=1;i<=12;i++){ SystemClock.sleep(16); touch(2,d,w*(.45f-.025f*i),h*.3f,w*(.55f+.025f*i),h*.3f);} touch(6|(1<<8),d,w*.15f,h*.3f,w*.85f,h*.3f); touch(1,d,w*.15f,h*.3f);
        assertTrue("zoom", ui(() -> ((VideoFrame)get(pc(),"frame")).zoom())>1.2f); shot("21-zoom");
        // bloquear
        click(R.id.video_player_lock); SystemClock.sleep(400); shot("22-bloqueado"); run(() -> a.onBackPressed()); assertTrue(ui(() -> a.gallery.isPlayerVisible())); click(R.id.video_player_unlock);
        // deitado
        click(R.id.video_player_options); option("Ajuste da imagem"); option("Ajustar");
        click(R.id.video_player_fullscreen); SystemClock.sleep(2500); click(R.id.video_player_options); SystemClock.sleep(300); shot("23-deitado-opcoes"); run(() -> a.onBackPressed()); run(() -> { try{ ((com.sergio.multidownload.ui.player.PlayerControls)get(pc(),"controls")).setVisible(true);}catch(Exception e){throw new RuntimeException(e);} }); shot("24-deitado");
        click(R.id.video_player_fullscreen); SystemClock.sleep(2500);
        // retomar
        run(() -> { try { pb().seekTo(20000);} catch(Exception e){ throw new RuntimeException(e);} }); SystemClock.sleep(700); run(() -> a.onBackPressed()); assertFalse(ui(() -> a.gallery.isPlayerVisible())); chip(1); shot("25-por-acabar"); open("Viagem"); p=pos(); assertTrue("retomou "+p, p>=19900 && p<25000);
        // so o som
        click(R.id.video_player_options); option("Ouvir só o som"); Object mp=get(a.music,"playback"); until("musica", () -> ((com.sergio.multidownload.ui.music.MusicPlayback)mp).isPlaying() && ((com.sergio.multidownload.ui.music.MusicPlayback)mp).position()>19000); SystemClock.sleep(700); shot("26-so-som");
        assertFalse(ui(() -> a.gallery.isPlayerVisible())); run(() -> ((com.sergio.multidownload.ui.music.MusicPlayback)mp).stop());
    }

    double rate(float v) throws Exception { run(() -> { try { pb().seekTo(0); pb().setSpeed(v);} catch(Exception e){ throw new RuntimeException(e);} }); SystemClock.sleep(1500); long p=pos(), t=SystemClock.uptimeMillis(); SystemClock.sleep(5000); return (pos()-p)/(double)(SystemClock.uptimeMillis()-t); }
    @Test public void f_speed() throws Exception { launch(); tab(); open("Leve"); double one=rate(1f), two=rate(2f), half=rate(.5f); assertTrue("ritmos "+one+" "+two+" "+half+" "+state(), Math.abs(one-1)<.15 && Math.abs(two-2)<.3 && Math.abs(half-.5)<.1); }

    @Test public void c_floating() throws Exception {
        launch(); tab(); open("Retrato"); until("a tocar", () -> pb().position()>800); shot("30-retrato");
        click(R.id.video_player_floating); until("flutuante", () -> a.isInPictureInPictureMode()); SystemClock.sleep(2000); shot("31-flutuante"); long p=pos(); SystemClock.sleep(1000); assertTrue("toca a flutuar", pos()>p+500);
        in.getTargetContext().startActivity(new Intent(in.getTargetContext(),MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); until("voltou", () -> !a.isInPictureInPictureMode()); SystemClock.sleep(1200); shot("32-voltou"); assertTrue(ui(() -> a.gallery.isPlayerVisible()));
        // sair da app com o video a tocar
        run(() -> { try { pb().play();} catch(Exception e){ throw new RuntimeException(e);} }); SystemClock.sleep(500); shell("input keyevent KEYCODE_HOME"); until("flutua ao sair", () -> a.isInPictureInPictureMode()); p=pos(); SystemClock.sleep(1000); assertTrue(pos()>p+500);
    }

    @Test public void d_next_and_end() throws Exception {
        launch(); tab(); open("Curto"); 
        until("passa ao seguinte", () -> ((Integer)get(pc(),"index"))>0 || !pb().isPlaying()); shot("33-seguinte");
        click(R.id.nav_music); 
    }

    @Test public void e_dark() throws Exception {
        shell("cmd uimode night yes"); SystemClock.sleep(1500); launch(); tab(); shot("40-grelha-escuro"); open("Viagem"); SystemClock.sleep(500); click(R.id.video_player_options); shot("41-opcoes-escuro");
        shell("cmd uimode night no");
    }

    PinchGridView g() { return a.findViewById(R.id.videos_grid); }
    int[] at() throws Exception { return ui(() -> { int[] l=new int[2]; g().getLocationOnScreen(l); return new int[]{l[0],l[1],g().getWidth(),g().getHeight()}; }); }
    /** Afasta/junta os dedos de um vao para outro, na horizontal, a meio da grelha. */
    void pinch(float from,float to,float yf) throws Exception { int[] l=at(); float x=l[0]+l[2]/2f,y=l[1]+l[3]*yf; long d=SystemClock.uptimeMillis(); touch(0,d,x-from/2,y); touch(5|(1<<8),d,x-from/2,y,x+from/2,y);
        for(int i=1;i<=20;i++){ SystemClock.sleep(16); float s=from+(to-from)*i/20; touch(2,d,x-s/2,y,x+s/2,y);} touch(6|(1<<8),d,x-to/2,y,x+to/2,y); touch(1,d,x-to/2,y); SystemClock.sleep(700); }
    int cols() throws Exception { return ui(() -> g().getNumColumns()); }
    boolean titles() throws Exception { return ui(() -> g().getChildAt(0).findViewById(R.id.device_video_title)!=null); }
    int index(String t) throws Exception { return ui(() -> { for(int i=0;i<g().getCount();i++) if(((VideosAdapter.Row)g().getItemAtPosition(i)).videos.get(0).title.equals(t)) return i; return -1; }); }
    void highlighted(String t) throws Exception { int i=index(t); assertTrue("na lista "+t,i>=0); until("destaque "+t, () -> { int n=0; boolean ok=false; for(int k=0;k<g().getChildCount();k++) if(g().getChildAt(k).isActivated()){ n++; ok=g().getFirstVisiblePosition()+k==i; } return n==1 && ok && g().shows(i); }); }

    @Test public void g_gallery() throws Exception {
        launch(); tab(); assertEquals(2,cols()); assertTrue(titles()); shot("50-2-colunas");
        // um passo de cada vez ate 7
        for(int c=3;c<=7;c++){ pinch(500,380,.5f); assertEquals(c,cols()); assertFalse(titles()); if(c==3||c==7) shot("51-"+c+"-colunas"); }
        pinch(500,380,.5f); assertEquals(7,cols()); assertFalse("abriu sozinho", ui(() -> a.gallery.isPlayerVisible()));
        // abrir de uma vez ate 1
        pinch(150,900,.5f); assertEquals(1,cols()); assertTrue(titles()); shot("52-1-coluna");
        pinch(500,300,.5f); assertEquals(3,cols());
        // o video entre os dedos fica no sitio
        run(() -> g().setSelection(20)); SystemClock.sleep(700);
        int[] l=at(); int p=ui(() -> g().pointToPosition(l[2]/2,l[3]/2)); pinch(500,380,.5f); assertEquals(4,cols()); assertTrue("perdeu o lugar", ui(() -> g().shows(p) && Math.abs(g().centerOf(p)-l[3]/2)<g().getChildAt(0).getHeight()));
        pinch(300,500,.5f); assertEquals(2,cols()); assertTrue("perdeu o lugar 2", ui(() -> g().holds(p)));
        // rolar com um dedo e tocar continuam
        int f=ui(() -> g().getFirstVisiblePosition()); swipe(l[0]+l[2]/2f,l[1]+l[3]*.3f,l[0]+l[2]/2f,l[1]+l[3]*.9f,true); SystemClock.sleep(1500); assertTrue("nao rolou", ui(() -> g().getFirstVisiblePosition())<f);
        // guardado ao reabrir
        pinch(500,380,.5f); assertEquals(3,cols()); run(() -> a.finish()); SystemClock.sleep(900); launch(); tab(); assertEquals(3,cols());
        // ultimo visto
        open("Clip 30"); run(() -> a.onBackPressed()); highlighted("Clip 30"); shot("53-ultimo-3");
        run(() -> g().setSelection(0)); SystemClock.sleep(400); int first=0; tap(l[0]+l[2]/6f, at()[1]+l[2]/6f); until("leitor", () -> a.gallery.isPlayerVisible()); SystemClock.sleep(1200);
        // avanca ate um fora do ecra
        for(int i=0;i<30;i++) click(R.id.video_player_next); SystemClock.sleep(1500); String t=ui(() -> ((com.sergio.multidownload.video.Video)((java.util.List)get(pc(),"videos")).get((Integer)get(pc(),"index"))).title); run(() -> a.onBackPressed()); highlighted(t); shot("54-ultimo-fora");
        pinch(500,300,.5f); shot("55-ultimo-5"); pinch(300,700,.5f); shot("56-ultimo-2"); 
        run(() -> g().setSelection(30)); SystemClock.sleep(500); chip(0); SystemClock.sleep(600); assertEquals("topo", 0, (int)ui(() -> g().getFirstVisiblePosition()));
        // rodado no leitor
        open("Clip 20"); click(R.id.video_player_fullscreen); SystemClock.sleep(2500); run(() -> a.onBackPressed()); SystemClock.sleep(3000); highlighted("Clip 20"); shot("57-ultimo-rodado");
        // lista, selecao, tema escuro
        click(R.id.videos_layout); SystemClock.sleep(700); assertEquals(1,cols()); run(() -> g().setSelection(Math.max(0,index0("Clip 20")-1))); shot("58-lista"); pinch(500,380,.5f); assertEquals(2,cols());
        pinch(500,220,.5f); run(() -> g().getOnItemLongClickListener().onItemLongClick(g(),g().getChildAt(0),g().getFirstVisiblePosition()+1,0)); shot("59-selecao"); run(() -> a.onBackPressed());
        chip(2); SystemClock.sleep(500); pinch(500,380,.3f); assertEquals(1,cols()); shot("60-pastas"); chip(0);
        run(() -> a.finish()); shell("cmd uimode night yes"); SystemClock.sleep(1500); launch(); tab(); run(() -> g().setSelection(index0("Clip 20"))); shot("61-escuro"); shell("cmd uimode night no");
    }
    int index0(String t){ for(int i=0;i<g().getCount();i++) if(((VideosAdapter.Row)g().getItemAtPosition(i)).videos.get(0).title.equals(t)) return i; return 0; }

    long bar(int id) throws Exception { return ui(() -> (long)((SeekBar)a.findViewById(id)).getProgress()); }
    String text(int id) throws Exception { return ui(() -> ((TextView)a.findViewById(id)).getText().toString()); }
    @Test public void h_fragmented() throws Exception {
        launch(); tab();
        for (String t : new String[]{"Fragmentos A","Fragmentos B"}) {
            // o ExoPlayer sozinho: confirma a causa
            android.net.Uri u=android.net.Uri.fromFile(new File("/sdcard/Download/"+t+".mp4")); androidx.media3.exoplayer.ExoPlayer[] raw={null};
            run(() -> { raw[0]=new androidx.media3.exoplayer.ExoPlayer.Builder(a).build(); raw[0].setMediaItem(androidx.media3.common.MediaItem.fromUri(u)); raw[0].prepare(); });
            until("cru pronto", () -> raw[0].getPlaybackState()==3); System.out.println("CRU "+t);
            android.util.Log.i("MultiDownloader","CRU "+t+" "+ui(() -> raw[0].getDuration()+" "+raw[0].isCurrentMediaItemSeekable())); assertFalse(ui(() -> raw[0].isCurrentMediaItemSeekable())); run(() -> raw[0].release());
            open(t); until("duracao "+t, () -> ((TextView)a.findViewById(R.id.video_player_total)).getText().toString().equals("1:00")); long p;
            SystemClock.sleep(1500); assertTrue("barra", bar(R.id.video_player_seek)>0); assertTrue(ui(() -> a.findViewById(R.id.video_player_seek).isEnabled()));
            for (int s : new int[]{33000,7300,55000,20100}) { run(() -> { try { pb().seekTo(s);} catch(Exception e){ throw new RuntimeException(e);} }); SystemClock.sleep(300); until("salto "+s, () -> pb().isPlaying() && pb().position()>s+400); p=pos(); assertTrue("salto "+s+" -> "+p, p<s+6000); shot("70-"+t.charAt(11)+"-"+s); }
            run(() -> a.onBackPressed()); open(t); p=pos(); assertTrue("retomou "+p, p>=20000 && p<32000);
            // ate ao fim
            click(R.id.video_player_options); option("Ouvir só o som"); Object mp=get(a.music,"playback"); until("musica", () -> ((com.sergio.multidownload.ui.music.MusicPlayback)mp).isPlaying() && ((com.sergio.multidownload.ui.music.MusicPlayback)mp).position()>20000); run(() -> ((com.sergio.multidownload.ui.music.MusicPlayback)mp).stop()); SystemClock.sleep(500); click(R.id.nav_videos); SystemClock.sleep(800);
        }
    }

    android.view.accessibility.AccessibilityNodeInfo find(android.view.accessibility.AccessibilityNodeInfo n,String re){ if(n==null) return null; CharSequence t=n.getText(); if(t!=null&&t.toString().matches(re)&&n.isEnabled()) return n; for(int i=0;i<n.getChildCount();i++){ android.view.accessibility.AccessibilityNodeInfo f=find(n.getChild(i),re); if(f!=null) return f; } return null; }
    void press(String re) throws Exception { long end=SystemClock.uptimeMillis()+15000; while(SystemClock.uptimeMillis()<end){ android.view.accessibility.AccessibilityNodeInfo n=find(in.getUiAutomation().getRootInActiveWindow(),re); if(n!=null){ Rect r=new Rect(); n.getBoundsInScreen(r); tap(r.centerX(),r.centerY()); return; } SystemClock.sleep(200);} shot("FALHA-botao"); fail("sem botao "+re); }
    static final String SHARE="(?i)(start|share screen|iniciar|partilhar ecrã|start now)";
    Object id() throws Exception { return get(a,"identify"); }
    String idText(String f) throws Exception { return ui(() -> { TextView t=(TextView)get(id(),f); return t==null?"":t.getText().toString(); }); }
    boolean service() throws Exception { Class<?> c=Class.forName("com.sergio.multidownload.ui.identify.IdentifyService"); Field f=c.getDeclaredField("listening"); f.setAccessible(true); return f.getBoolean(null); }
    @Test public void i_device() throws Exception {
        in.getUiAutomation().adoptShellPermissionIdentity(); in.getUiAutomation().dropShellPermissionIdentity();
        launch(); File leve=new File("/storage/emulated/0/DCIM/Camera/Leve.mp4");
        run(() -> a.music.playFrom(java.util.Collections.singletonList(new com.sergio.multidownload.music.Track(leve.getPath(),"Leve","","",40000,0)),0,0)); until("musica", () -> a.music.isPlaying()); SystemClock.sleep(800); run(() -> a.onBackPressed()); SystemClock.sleep(600);
        run(() -> a.findViewById(R.id.identify_home).performClick()); SystemClock.sleep(1200); assertFalse("calou", ui(() -> a.music.isPlaying())); shot("80-microfone");
        // recusar volta ao microfone
        run(() -> { try { ((View)get(id(),"device")).performClick(); } catch(Exception e){ throw new RuntimeException(e);} }); SystemClock.sleep(1500); shot("81-pedido"); press("(?i)(cancel|cancelar)"); until("volta ao microfone", () -> get(id(),"listener")!=null);
        // aceitar
        run(() -> { try { ((View)get(id(),"device")).performClick(); } catch(Exception e){ throw new RuntimeException(e);} }); press(SHARE); until("servico", () -> service()); until("musica retoma", () -> a.music.isPlaying()); SystemClock.sleep(1000); shot("82-a-ouvir");
        long end=SystemClock.uptimeMillis()+60000; while(SystemClock.uptimeMillis()<end && (Boolean)ui(() -> get(id(),"onDevice"))) SystemClock.sleep(300); shot("83-resultado"); String t=idText("title"); android.util.Log.i("MultiDownloader","RESULTADO "+t+" / "+idText("artist")); assertFalse("ouviu silencio: "+t, t.equals("Não ouvi nenhum som")||t.startsWith("A ouvir")); until("servico parou", () -> !service());
        // sair da app: notificacao
        run(() -> { try { View v=(View)get(id(),"action"); ((com.sergio.multidownload.ui.identify.IdentifyController)id()).close(); } catch(Exception e){ throw new RuntimeException(e);} }); if(!(Boolean)ui(() -> a.music.isPlaying())) { run(() -> a.music.resume()); SystemClock.sleep(500);} 
        run(() -> a.findViewById(R.id.identify_home).performClick()); SystemClock.sleep(800); run(() -> { try { ((View)get(id(),"device")).performClick(); } catch(Exception e){ throw new RuntimeException(e);} }); press(SHARE); until("servico 2", () -> service()); SystemClock.sleep(500); shell("input keyevent KEYCODE_HOME"); SystemClock.sleep(1500); assertTrue("continua a ouvir", service()); assertTrue(ui(() -> get(id(),"dialog")==null));
        NotificationManager nm=in.getTargetContext().getSystemService(NotificationManager.class); end=SystemClock.uptimeMillis()+60000; boolean ok=false; while(!ok && SystemClock.uptimeMillis()<end){ for(android.service.notification.StatusBarNotification n: nm.getActiveNotifications()) if(n.getId()==7401) ok=true; SystemClock.sleep(200);} shot("84-notificacao"); assertTrue("notificacao", ok); assertTrue(!service());
        // cancelar no dialogo para o servico
        launch(); run(() -> a.findViewById(R.id.identify_home).performClick()); SystemClock.sleep(800); run(() -> { try { ((View)get(id(),"device")).performClick(); } catch(Exception e){ throw new RuntimeException(e);} }); press(SHARE); until("servico 3", () -> service()); SystemClock.sleep(500); run(() -> { try { ((View)get(id(),"close")).performClick(); } catch(Exception e){ throw new RuntimeException(e);} }); until("cancelou", () -> !service());
        shell("cmd uimode night yes"); SystemClock.sleep(1500); launch(); run(() -> a.findViewById(R.id.identify_home).performClick()); SystemClock.sleep(1000); shot("85-escuro"); shell("cmd uimode night no");
    }
}
