package com.huangenxu.tvx;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import tv.danmaku.ijk.media.player.IjkMediaPlayer;
import tv.danmaku.ijk.media.player.IMediaPlayer;

public final class PlaybackActivity extends Activity implements SurfaceHolder.Callback {
    private static final String TAG="TVXPlayback";
    private static final int MAX_ATTEMPTS=4, MAX_RESOLVES=2;
    private static final long TIMEOUT_MS=20_000, SAVE_INTERVAL_MS=5_000;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final ExecutorService io=Executors.newFixedThreadPool(2);
    private final Set<String> failed=new LinkedHashSet<>();
    private final ArrayDeque<Gateway.Offer> queue=new ArrayDeque<>();
    private IjkMediaPlayer player;
    private Gateway.Offer offer;
    private SurfaceView surface;
    private FrameLayout root;
    private TextView status;
    private Gateway gateway;
    private SharedPreferences prefs;
    private String id,episode,title;
    private boolean live,active,ready,surfaceReady,rendered,terminal,paused,awaitingSeek;
    private long position;
    private int generation,attempts,resolves,channelIndex;
    private JSONArray channels;
    private JSONObject item;
    private Runnable deadline,hideStatus,saveTick;
    private Future<?> resolution;

    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON|WindowManager.LayoutParams.FLAG_FULLSCREEN);
        getWindow().getDecorView().setSystemUiVisibility(5894);
        prefs=getSharedPreferences("tvx",MODE_PRIVATE);
        try{
            gateway=new Gateway(getIntent().getStringExtra("base"));
            id=getIntent().getStringExtra("id");
            episode=getIntent().getStringExtra("episode");
            title=getIntent().getStringExtra("title");
            live=getIntent().getBooleanExtra("live",false);
            if(id==null||id.isEmpty())throw new IllegalArgumentException();
            if(episode==null)episode="";
            String rawChannels=getIntent().getStringExtra("channels");
            channels=new JSONArray(rawChannels==null?"[]":rawChannels);
            String rawItem=getIntent().getStringExtra("item");
            if(rawItem!=null)item=new JSONObject(rawItem);
            if(live && state!=null){
                id=state.getString("channel",id);
                title=state.getString("title",title);
            }
            for(int i=0;i<channels.length();i++){
                if(id.equals(channels.getJSONObject(i).optString("id")))channelIndex=i;
            }
        }catch(Exception e){finish();return;}
        root=new FrameLayout(this);root.setBackgroundColor(Color.BLACK);
        surface=new SurfaceView(this);
        root.addView(surface,new FrameLayout.LayoutParams(-1,-1,Gravity.CENTER));
        status=new TextView(this);status.setTextColor(Color.WHITE);status.setTextSize(19);status.setGravity(Gravity.CENTER);
        status.setBackgroundColor(0xe010091c);status.setPadding(dp(20),dp(9),dp(20),dp(9));
        FrameLayout.LayoutParams lp=new FrameLayout.LayoutParams(-2,-2,Gravity.BOTTOM|Gravity.CENTER_HORIZONTAL);
        lp.bottomMargin=dp(26);
        root.addView(status,lp);setContentView(root);surface.getHolder().addCallback(this);
        show("正在连接…");
    }

    private int dp(int size){return Math.round(size*getResources().getDisplayMetrics().density);}
    @Override protected void onSaveInstanceState(Bundle state){
        super.onSaveInstanceState(state);
        if(live){state.putString("channel",id);state.putString("title",title);}
    }
    @Override protected void onResume(){
        super.onResume();active=true;
        if(surfaceReady&&gateway!=null)restart();
    }
    @Override protected void onPause(){active=false;stopSession();super.onPause();}
    @Override protected void onDestroy(){
        stopSession();main.removeCallbacksAndMessages(null);io.shutdownNow();
        if(surface!=null)surface.getHolder().removeCallback(this);
        super.onDestroy();
    }
    @Override public void surfaceCreated(SurfaceHolder holder){
        surfaceReady=true;
        if(active&&gateway!=null)restart();
    }
    @Override public void surfaceChanged(SurfaceHolder holder,int format,int width,int height){}
    @Override public void surfaceDestroyed(SurfaceHolder holder){
        surfaceReady=false;stopSession();
    }

    private String key(){return "resume2:"+id.length()+":"+id+episode;}
    private long savedPosition(){return prefs.getLong(key(),prefs.getLong("resume:"+id+":"+episode,0));}
    private void save(){
        if(live||player==null||!ready||!rendered)return;
        if(!awaitingSeek)position=Math.max(0,player.getCurrentPosition());
        prefs.edit().putLong(key(),position).apply();
    }
    private void stopSession(){
        save();generation++;
        if(resolution!=null){resolution.cancel(true);resolution=null;}
        release();
    }
    private void restart(){
        stopSession();queue.clear();failed.clear();attempts=0;resolves=0;terminal=false;paused=false;
        position=live?0:savedPosition();
        show(title+" · 正在连接…");resolve();
    }
    private boolean valid(int g){return g==generation&&active&&surfaceReady&&!isFinishing();}
    private void resolve(){
        if(resolves>=MAX_RESOLVES||attempts>=MAX_ATTEMPTS){end("播放失败 · 确认重试");return;}
        resolves++;
        final int g=generation;
        final String requestId=id,requestEpisode=episode;
        final Set<String> exclusions=new LinkedHashSet<>(failed);
        resolution=io.submit(()->{
            try{
                List<Gateway.Offer> offers=gateway.playback(requestId,requestEpisode,live,exclusions);
                main.post(()->{
                    if(!valid(g))return;
                    queue.addAll(offers);
                    if(queue.isEmpty())end("暂无可播放内容 · 确认重试");else next();
                });
            }catch(Exception e){
                main.post(()->{if(valid(g))end("线路不可用 · 确认重试");});
            }
        });
    }
    private void next(){
        release();
        if(!active||!surfaceReady)return;
        if(attempts>=MAX_ATTEMPTS){end("播放失败 · 确认重试");return;}
        do{offer=queue.poll();}while(offer!=null&&failed.contains(offer.id));
        if(offer==null){resolve();return;}
        attempts++;
        int g=++generation;
        show(title+" · 正在缓冲…");
        Log.i(TAG,"attempt "+attempts+" "+offer.format);
        try{
            IjkMediaPlayer p=new IjkMediaPlayer();player=p;
            p.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER,"mediacodec",1);
            p.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER,"mediacodec-hevc",0);
            p.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER,"mediacodec-all-videos",0);
            p.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER,"start-on-prepared",0);
            p.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER,"max-buffer-size",8*1024*1024);
            p.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER,"infbuf",0);
            p.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER,"max-fps",30);
            p.setOption(IjkMediaPlayer.OPT_CATEGORY_CODEC,"threads",2);
            p.setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT,"rw_timeout",12_000_000);
            p.setOnPreparedListener(mp->{
                if(!isCurrent(g,p))return;
                ready=true;
                if(!live&&position>0&&position<p.getDuration())seek(position);
                p.start();
            });
            p.setOnVideoSizeChangedListener((mp,w,h,sarNum,sarDen)->{
                if(isCurrent(g,p))fitVideo(w,h,sarNum,sarDen);
            });
            p.setOnSeekCompleteListener(mp->{
                if(!isCurrent(g,p))return;
                awaitingSeek=false;
                Log.i(TAG,"seek-complete "+p.getCurrentPosition());
            });
            p.setOnInfoListener((mp,what,extra)->{
                if(!isCurrent(g,p))return true;
                if(what==IMediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START){
                    if(!rendered){
                        rendered=true;
                        Log.i(TAG,"first-frame "+offer.format);
                        rememberPlayback();
                        scheduleSave(g,p);
                    }
                    cancelDeadline();
                    if(!paused)status.setVisibility(View.GONE);
                }else if(what==IMediaPlayer.MEDIA_INFO_BUFFERING_START&&!paused){
                    show("正在缓冲…");armDeadline(g,p);
                }else if(what==IMediaPlayer.MEDIA_INFO_BUFFERING_END&&rendered&&!paused){
                    cancelDeadline();status.setVisibility(View.GONE);
                }
                return true;
            });
            p.setOnErrorListener((mp,what,extra)->{
                main.post(()->{if(isCurrent(g,p))fail("player "+what+"/"+extra);});return true;
            });
            p.setOnCompletionListener(mp->{
                if(!isCurrent(g,p))return;
                if(live){
                    main.post(()->{if(isCurrent(g,p))fail("live ended");});
                }else{
                    prefs.edit().putLong(key(),0).remove("resume:"+id+":"+episode).apply();
                    ready=false;end("播放结束 · 确认重新播放");
                }
            });
            p.setDisplay(surface.getHolder());
            p.setDataSource(offer.url,offer.headers);
            armDeadline(g,p);
            p.prepareAsync();
        }catch(Exception|LinkageError e){fail(e.getClass().getSimpleName());}
    }

    private boolean isCurrent(int g,IjkMediaPlayer p){return valid(g)&&player==p;}
    private void fitVideo(int w,int h,int sarNum,int sarDen){
        int width=root.getWidth(),height=root.getHeight();
        if(w<=0||h<=0||width<=0||height<=0)return;
        double ratio=(double)w/h;
        if(sarNum>0&&sarDen>0)ratio*=((double)sarNum/sarDen);
        int fittedWidth=Math.min(width,(int)Math.round(height*ratio));
        int fittedHeight=Math.min(height,(int)Math.round(width/ratio));
        FrameLayout.LayoutParams lp=(FrameLayout.LayoutParams)surface.getLayoutParams();
        if(lp.width==fittedWidth&&lp.height==fittedHeight)return;
        lp.width=Math.max(1,fittedWidth);lp.height=Math.max(1,fittedHeight);
        surface.setLayoutParams(lp);
    }
    private void rememberPlayback(){
        if(live){prefs.edit().putString("last_channel",id).apply();return;}
        SharedPreferences.Editor edit=prefs.edit().putString("episode:"+id,episode);
        if(item!=null){
            JSONArray existing;
            try{existing=new JSONArray(prefs.getString("history","[]"));}catch(Exception ignored){existing=new JSONArray();}
            JSONArray history=new JSONArray().put(item);
            for(int i=0;i<existing.length()&&history.length()<100;i++){
                JSONObject prior=existing.optJSONObject(i);
                if(prior!=null&&!id.equals(prior.optString("id")))history.put(prior);
            }
            edit.putString("history",history.toString());
        }
        edit.apply();
    }
    private void scheduleSave(int g,IjkMediaPlayer p){
        if(live)return;
        saveTick=()->{
            if(!isCurrent(g,p))return;
            save();
            main.postDelayed(saveTick,SAVE_INTERVAL_MS);
        };
        main.postDelayed(saveTick,SAVE_INTERVAL_MS);
    }
    private void show(String text){
        if(hideStatus!=null)main.removeCallbacks(hideStatus);
        status.setText(text);status.setVisibility(View.VISIBLE);
    }
    private void showBriefly(String text){
        show(text);hideStatus=()->status.setVisibility(View.GONE);
        main.postDelayed(hideStatus,2500);
    }
    private void armDeadline(int g,IjkMediaPlayer p){
        if(deadline!=null)return;
        deadline=()->{if(isCurrent(g,p))fail("timeout");};
        main.postDelayed(deadline,TIMEOUT_MS);
    }
    private void cancelDeadline(){
        if(deadline!=null){main.removeCallbacks(deadline);deadline=null;}
    }
    private void seek(long target){
        position=target;awaitingSeek=true;
        player.seekTo(target);
        Log.i(TAG,"seek "+target);
    }
    private void fail(String reason){
        Log.i(TAG,"failed "+reason);
        save();
        if(offer!=null)failed.add(offer.id);
        next();
    }
    private void end(String text){
        terminal=true;release();show(text);
        Log.i(TAG,"terminal");
    }
    private void release(){
        cancelDeadline();
        if(saveTick!=null){main.removeCallbacks(saveTick);saveTick=null;}
        if(hideStatus!=null){main.removeCallbacks(hideStatus);hideStatus=null;}
        IjkMediaPlayer old=player;
        player=null;ready=false;rendered=false;awaitingSeek=false;
        if(old!=null){
            old.setOnPreparedListener(null);old.setOnInfoListener(null);
            old.setOnErrorListener(null);old.setOnCompletionListener(null);
            old.setOnVideoSizeChangedListener(null);old.setOnSeekCompleteListener(null);
            old.release();
            Log.i(TAG,"released");
        }
    }
    private void switchChannel(int index){
        if(channels.length()==0)return;
        int next=(index+channels.length())%channels.length();
        if(next==channelIndex&&!terminal)return;
        JSONObject channel=channels.optJSONObject(next);
        if(channel==null)return;
        channelIndex=next;id=channel.optString("id");title=channel.optString("name");restart();
    }
    private void channelMenu(){
        String[] names=new String[channels.length()];
        for(int i=0;i<names.length;i++)names[i]=channels.optJSONObject(i).optString("name");
        new AlertDialog.Builder(this).setTitle("直播频道")
            .setSingleChoiceItems(names,channelIndex,(dialog,n)->{dialog.dismiss();switchChannel(n);})
            .setNegativeButton("返回",null).show();
    }

    @Override public boolean onKeyDown(int code,KeyEvent event){
        if(code==KeyEvent.KEYCODE_DPAD_CENTER||code==KeyEvent.KEYCODE_ENTER||code==KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE){
            if(event.getRepeatCount()>0)return true;
            if(terminal){restart();return true;}
            if(live){channelMenu();return true;}
            if(ready&&rendered&&player!=null){
                paused=!paused;
                if(paused){player.pause();save();cancelDeadline();show("已暂停");}
                else{player.start();status.setVisibility(View.GONE);}
            }
            return true;
        }
        if(live&&(code==KeyEvent.KEYCODE_DPAD_UP||code==KeyEvent.KEYCODE_DPAD_DOWN)){
            if(event.getRepeatCount()==0)switchChannel(channelIndex+(code==KeyEvent.KEYCODE_DPAD_UP?-1:1));
            return true;
        }
        if(!live&&(code==KeyEvent.KEYCODE_DPAD_LEFT||code==KeyEvent.KEYCODE_DPAD_RIGHT||
                   code==KeyEvent.KEYCODE_MEDIA_REWIND||code==KeyEvent.KEYCODE_MEDIA_FAST_FORWARD)){
            if(ready&&rendered&&player!=null&&player.getDuration()>0){
                boolean back=code==KeyEvent.KEYCODE_DPAD_LEFT||code==KeyEvent.KEYCODE_MEDIA_REWIND;
                long current=awaitingSeek?position:player.getCurrentPosition();
                long target=Math.max(0,Math.min(player.getDuration()-1,current+(back?-10_000:10_000)));
                seek(target);
                String time=String.format(java.util.Locale.ROOT,"%02d:%02d",target/60_000,target/1000%60);
                if(paused)show("已暂停   "+time);else showBriefly(title+"   "+time);
            }
            return true;
        }
        return super.onKeyDown(code,event);
    }
}
