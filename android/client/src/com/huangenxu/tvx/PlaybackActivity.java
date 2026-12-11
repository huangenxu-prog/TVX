package com.huangenxu.tvx;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.TextView;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import tv.danmaku.ijk.media.player.IjkMediaPlayer;

/** Fullscreen direct-media player. No source UI or third-party configuration. */
public final class PlaybackActivity extends Activity implements SurfaceHolder.Callback {
    private final Handler main=new Handler(Looper.getMainLooper());
    private final ExecutorService io=Executors.newSingleThreadExecutor();
    private final Set<String> failed=new HashSet<>();
    private final ArrayDeque<Gateway.Offer> queue=new ArrayDeque<>();
    private IjkMediaPlayer player;
    private Gateway.Offer offer;
    private SurfaceView surface;
    private TextView status;
    private Gateway gateway;
    private SharedPreferences prefs;
    private String id,episode,title;
    private boolean live,active,ready,surfaceReady,rendered,terminal;
    private long position;
    private int generation,attempts,resolves,channelIndex;
    private JSONArray channels;
    private Runnable deadline;

    @Override public void onCreate(Bundle b){
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON|WindowManager.LayoutParams.FLAG_FULLSCREEN);
        getWindow().getDecorView().setSystemUiVisibility(5894);
        prefs=getSharedPreferences("tvx",MODE_PRIVATE);
        try{
            gateway=new Gateway(getIntent().getStringExtra("base"));
            id=getIntent().getStringExtra("id"); episode=getIntent().getStringExtra("episode");
            title=getIntent().getStringExtra("title"); live=getIntent().getBooleanExtra("live",false);
            if(id==null||id.isEmpty())throw new IllegalArgumentException();
            if(episode==null)episode="";
            channels=new JSONArray(getIntent().getStringExtra("channels")==null?"[]":getIntent().getStringExtra("channels"));
            for(int i=0;i<channels.length();i++)if(id.equals(channels.getJSONObject(i).optString("id")))channelIndex=i;
        }catch(Exception e){finish();return;}
        FrameLayout root=new FrameLayout(this);root.setBackgroundColor(Color.BLACK);
        surface=new SurfaceView(this);root.addView(surface,new FrameLayout.LayoutParams(-1,-1));
        status=new TextView(this);status.setTextColor(Color.WHITE);status.setTextSize(20);status.setGravity(Gravity.CENTER);
        status.setBackgroundColor(0xC010091C);status.setPadding(24,12,24,12);
        FrameLayout.LayoutParams lp=new FrameLayout.LayoutParams(-2,-2,Gravity.BOTTOM|Gravity.CENTER_HORIZONTAL);lp.bottomMargin=36;
        root.addView(status,lp);setContentView(root);surface.getHolder().addCallback(this);
        status.setText("正在连接…");
    }
    @Override protected void onResume(){super.onResume();active=true;if(surfaceReady&&gateway!=null)restart(false);}
    @Override protected void onPause(){active=false;save();generation++;release();super.onPause();}
    @Override protected void onDestroy(){generation++;main.removeCallbacksAndMessages(null);io.shutdownNow();release();super.onDestroy();}
    @Override public void surfaceCreated(SurfaceHolder h){surfaceReady=true;if(active&&gateway!=null)restart(false);}
    @Override public void surfaceChanged(SurfaceHolder h,int f,int w,int he){}
    @Override public void surfaceDestroyed(SurfaceHolder h){surfaceReady=false;save();generation++;release();}
    private String key(){return "resume:"+id+":"+episode;}
    private void save(){if(!live&&player!=null&&ready)try{
        position=player.getCurrentPosition();prefs.edit().putLong(key(),Math.max(0,position)).apply();
    }catch(Exception ignored){}}
    private void show(String t){status.setText(t);status.setVisibility(View.VISIBLE);}
    private void restart(boolean channelChange){
        generation++;release();queue.clear();failed.clear();attempts=0;resolves=0;terminal=false;
        position=live?0:prefs.getLong(key(),0);
        show(title+" · 正在连接…");resolve();
    }
    private boolean valid(int g){return g==generation&&active&&surfaceReady&&!isFinishing();}
    private void resolve(){
        if(resolves>=2||attempts>=4){end("暂无可播放线路 · 返回或确认重试");return;}
        resolves++;final int g=generation;final String item=id,ep=episode;final boolean isLive=live;
        final Set<String> exclusions=new HashSet<>(failed);
        io.execute(()->{
            try{List<Gateway.Offer> offers=gateway.playback(item,ep,isLive,exclusions);
                main.post(()->{if(valid(g)){queue.addAll(offers);if(queue.isEmpty())end("暂无可播放内容");else next();}});
            }catch(Exception e){main.post(()->{if(valid(g))end(e.getMessage()==null?"连接失败":e.getMessage());});}
        });
    }
    private void next(){
        release();if(!active||!surfaceReady)return;
        do{offer=queue.poll();}while(offer!=null&&failed.contains(offer.id));
        if(attempts>=4){end("播放失败 · 确认重试");return;}
        if(offer==null){resolve();return;}
        attempts++;ready=false;rendered=false;final int g=++generation;
        show(title+" · 正在缓冲…");
        try{
            final IjkMediaPlayer p=new IjkMediaPlayer();player=p;
            p.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER,"mediacodec",1);
            p.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER,"mediacodec-hevc",0);
            p.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER,"mediacodec-all-videos",0);
            p.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER,"start-on-prepared",0);
            p.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER,"max-buffer-size",15728640);
            p.setOnPreparedListener(mp->{if(valid(g)&&player==p){
                ready=true;if(!live&&position>0&&position<p.getDuration())p.seekTo(position);p.start();
            }});
            p.setOnInfoListener((mp,what,extra)->{
                if(valid(g)&&player==p){
                    if(what==3){rendered=true;cancelDeadline();status.setVisibility(View.GONE);
                        if(live)prefs.edit().putString("last_channel",id).apply();}
                    else if(what==701){show("正在缓冲…");armDeadline(g,p);}
                    else if(what==702&&rendered){cancelDeadline();status.setVisibility(View.GONE);}
                }return true;
            });
            p.setOnErrorListener((mp,what,extra)->{if(valid(g)&&player==p)main.post(()->{if(valid(g)&&player==p)fail();});return true;});
            p.setOnCompletionListener(mp->{if(valid(g)&&player==p){
                if(live){fail();}else{prefs.edit().remove(key()).apply();ready=false;release();end("播放结束 · 确认重新播放");}
            }});
            p.setDisplay(surface.getHolder());
            p.setDataSource(this,Uri.parse(offer.url),new java.util.HashMap<>(offer.headers));
            armDeadline(g,p);p.prepareAsync();
        }catch(Exception|LinkageError e){fail();}
    }
    private void armDeadline(int g,IjkMediaPlayer p){cancelDeadline();deadline=()->{if(valid(g)&&player==p)fail();};main.postDelayed(deadline,20000);}
    private void cancelDeadline(){if(deadline!=null)main.removeCallbacks(deadline);deadline=null;}
    private void fail(){save();if(offer!=null)failed.add(offer.id);next();}
    private void end(String t){terminal=true;release();show(t);}
    private void release(){
        cancelDeadline();IjkMediaPlayer old=player;player=null;ready=false;
        if(old!=null){try{old.setOnPreparedListener(null);old.setOnInfoListener(null);old.setOnErrorListener(null);old.setOnCompletionListener(null);old.release();}catch(Exception ignored){}}
    }
    private void switchChannel(int index){
        if(channels.length()==0)return;channelIndex=(index+channels.length())%channels.length();
        JSONObject c=channels.optJSONObject(channelIndex);if(c==null)return;
        id=c.optString("id");title=c.optString("name");restart(true);
    }
    private void channelMenu(){
        String[] names=new String[channels.length()];
        for(int i=0;i<names.length;i++)names[i]=channels.optJSONObject(i).optString("name");
        new AlertDialog.Builder(this).setTitle("频道").setSingleChoiceItems(names,channelIndex,(d,n)->{d.dismiss();switchChannel(n);}).setNegativeButton("返回",null).show();
    }
    @Override public boolean onKeyDown(int k,KeyEvent e){
        if(k==KeyEvent.KEYCODE_DPAD_CENTER||k==KeyEvent.KEYCODE_ENTER||k==KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE){
            if(terminal){restart(false);return true;}
            if(live){channelMenu();return true;}
            if(ready&&player!=null){if(player.isPlaying()){player.pause();show("已暂停");}else{player.start();status.setVisibility(View.GONE);}return true;}
        }
        if(live&&(k==KeyEvent.KEYCODE_DPAD_UP||k==KeyEvent.KEYCODE_DPAD_DOWN)){switchChannel(channelIndex+(k==KeyEvent.KEYCODE_DPAD_UP?-1:1));return true;}
        if(!live&&ready&&player!=null&&(k==KeyEvent.KEYCODE_DPAD_LEFT||k==KeyEvent.KEYCODE_DPAD_RIGHT)){
            long target=Math.max(0,Math.min(player.getDuration(),player.getCurrentPosition()+(k==KeyEvent.KEYCODE_DPAD_LEFT?-10000:10000)));
            player.seekTo(target);return true;
        }
        return super.onKeyDown(k,e);
    }
}
