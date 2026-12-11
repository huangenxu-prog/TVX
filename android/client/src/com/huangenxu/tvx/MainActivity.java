package com.huangenxu.tvx;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.bumptech.glide.Glide;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** TV-first navigation. No provider or parser menu. */
public final class MainActivity extends Activity {
    private static final int WHITE=0xfff9f6ff, MUTED=0xffb9a9ca, PANEL=0xff21182f, PURPLE=0xff7425f5;
    private final ExecutorService io=Executors.newFixedThreadPool(2);
    private SharedPreferences prefs;
    private LinearLayout root,body,nav,grid;
    private TextView caption,queryView;
    private String tab="",query="";
    private JSONArray items=new JSONArray();
    private int generation=0,page=1,total=0,screen=0;
    private JSONObject selected;
    private boolean detail=false,search=false;
    private int focusIndex=0;
    private final ArrayList<View> cards=new ArrayList<>();
    private interface Work {Object run()throws Exception;}
    private interface Done {void accept(Object result);}
    private int dp(float n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private GradientDrawable fill(int color,float radius){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(radius));return d;}
    private GradientDrawable stroke(int color,int border,float radius){GradientDrawable d=fill(color,radius);d.setStroke(dp(2),border);return d;}
    private StateListDrawable focusBg(int normal){
        StateListDrawable d=new StateListDrawable();
        d.addState(new int[]{android.R.attr.state_focused},stroke(PURPLE,WHITE,12));
        d.addState(new int[]{},fill(normal,12));return d;
    }
    private TextView label(String text,int size,int color){
        TextView t=new TextView(this);t.setText(text);t.setTextSize(size);t.setTextColor(color);t.setGravity(Gravity.CENTER);return t;
    }
    private TextView button(String text,Runnable action,int color){
        TextView t=label(text,19,WHITE);t.setFocusable(true);t.setClickable(true);t.setBackground(focusBg(color));
        t.setPadding(dp(12),dp(7),dp(12),dp(7));t.setOnClickListener(v->action.run());return t;
    }
    private LinearLayout column(){LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.VERTICAL);return l;}
    private LinearLayout row(){LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.HORIZONTAL);l.setGravity(Gravity.CENTER_VERTICAL);return l;}
    private LinearLayout.LayoutParams weight(float w){return new LinearLayout.LayoutParams(0,-1,w);}
    private void addGap(LinearLayout l,int n){View v=new View(this);l.addView(v,new LinearLayout.LayoutParams(dp(n),dp(n)));}
    @Override public void onCreate(Bundle b){
        super.onCreate(b);getWindow().addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
        getWindow().getDecorView().setSystemUiVisibility(5894);
        prefs=getSharedPreferences("tvx",MODE_PRIVATE);shell();loadCatalog(true);
    }
    private String base(){return prefs.getString("base","");}
    private Gateway gateway(){return new Gateway(base());}
    private void work(Work task,Done done){
        final int g=++generation;
        io.execute(()->{try{Object result=task.run();runOnUiThread(()->{if(g==generation&&!isFinishing())done.accept(result);});}
            catch(Exception e){runOnUiThread(()->{if(g==generation&&!isFinishing())message(e.getMessage()==null?"连接失败":e.getMessage());});}});
    }
    private void shell(){
        root=column();root.setPadding(dp(28),dp(16),dp(28),dp(16));
        root.setBackground(new GradientDrawable(GradientDrawable.Orientation.TL_BR,new int[]{0xff0c0818,0xff160b2b,0xff0a0615}));
        nav=row();root.addView(nav,new LinearLayout.LayoutParams(-1,dp(58)));
        TextView logo=label("▶ TVX",30,WHITE);logo.setTypeface(Typeface.DEFAULT,Typeface.BOLD_ITALIC);logo.setTextColor(0xffe5cfff);
        nav.addView(logo,new LinearLayout.LayoutParams(dp(116),-1));addGap(nav,12);
        String[] names={"首页","电影","剧集","综艺","直播"};String[] types={"","movie","series","show","live"};
        for(int i=0;i<names.length;i++){
            final String k=types[i];TextView t=button(names[i],()->navigate(k),!search&&!detail&&tab.equals(k)?PURPLE:Color.TRANSPARENT);
            nav.addView(t,weight(1));addGap(nav,5);
        }
        nav.addView(button("⌕ 搜索",()->{tab="";query="";search=true;detail=false;page=1;screen=0;shell();loadCatalog(true);},search?PURPLE:Color.TRANSPARENT),weight(1.25f));
        nav.addView(button("历史",()->localList("history"),Color.TRANSPARENT),weight(.85f));
        nav.addView(button("收藏",()->localList("favorites"),Color.TRANSPARENT),weight(.85f));
        nav.addView(button("设置",this::settings,Color.TRANSPARENT),weight(.85f));
        body=column();root.addView(body,new LinearLayout.LayoutParams(-1,0,1));setContentView(root);
    }
    private void navigate(String k){
        generation++;tab=k;query="";search=false;detail=false;page=1;screen=0;focusIndex=0;shell();
        if("live".equals(k)){openLive();return;}loadCatalog(true);
    }
    private void message(String text){
        body.removeAllViews();TextView t=label(text,24,MUTED);body.addView(t,new LinearLayout.LayoutParams(-1,0,1));
        TextView retry=button(base().isEmpty()?"设置服务地址":"重试",()->{
            if(base().isEmpty())settings();else if(detail&&selected!=null)openDetail(selected);else if("live".equals(tab))openLive();else loadCatalog(true);
        },PANEL);body.addView(retry,new LinearLayout.LayoutParams(-1,dp(50)));retry.requestFocus();
    }
    private void settings(){
        EditText field=new EditText(this);field.setSingleLine(true);field.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_VARIATION_URI);
        field.setText(base());field.setHint("https://...");
        new AlertDialog.Builder(this).setTitle("TVX 服务地址").setView(field)
            .setPositiveButton("保存",(d,w)->{try{
                String b=field.getText().toString().trim();new Gateway(b);prefs.edit().putString("base",b).apply();navigate("");
            }catch(Exception e){message("服务地址无效");}}).setNegativeButton("取消",null).show();
    }
    private void loadCatalog(boolean resetFocus){
        if(base().isEmpty()){message("请设置 TVX 服务地址");return;}
        final String kind=tab,q=query;final int p=page;
        body.removeAllViews();body.addView(label("正在加载…",22,MUTED),new LinearLayout.LayoutParams(-1,0,1));
        work(()->gateway().catalog(kind,q,p),o->{JSONObject j=(JSONObject)o;
            items=j.optJSONArray("items");if(items==null)items=new JSONArray();total=j.optInt("total",items.length());screen=0;
            if(resetFocus)focusIndex=0;renderCatalog();});
    }
    private void renderCatalog(){
        body.removeAllViews();cards.clear();
        LinearLayout content=row();body.addView(content,new LinearLayout.LayoutParams(-1,0,1));
        if(search){LinearLayout keyboard=keyboard();content.addView(keyboard,new LinearLayout.LayoutParams(0,-1,1.95f));addGap(content,18);}
        LinearLayout results=column();content.addView(results,new LinearLayout.LayoutParams(0,-1,4f));
        caption=label(search?"搜索结果："+query+"（"+total+"）":"",18,MUTED);caption.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
        results.addView(caption,new LinearLayout.LayoutParams(-1,dp(search?36:14)));
        grid=column();results.addView(grid,new LinearLayout.LayoutParams(-1,0,1));
        int start=screen*8;
        for(int y=0;y<2;y++){
            LinearLayout line=row();grid.addView(line,new LinearLayout.LayoutParams(-1,0,1));
            for(int x=0;x<4;x++){
                int index=start+y*4+x;
                JSONObject item=items.optJSONObject(index);
                if(item==null){View spacer=new View(this);line.addView(spacer,weight(1));}
                else{View card=card(item,index-start);line.addView(card,weight(1));cards.add(card);}
                if(x<3)addGap(line,12);
            }
            if(y==0)addGap(grid,12);
        }
        LinearLayout controls=row();results.addView(controls,new LinearLayout.LayoutParams(-1,dp(42)));
        if(screen>0||page>1)controls.addView(button("上一页",()->movePage(-1),PANEL),weight(1));
        else controls.addView(new View(this),weight(1));
        TextView number=label(total==0?"暂无结果":(page-1)*24+start+1+"–"+Math.min(total,(page-1)*24+Math.min(start+8,items.length()))+" / "+total,15,MUTED);
        controls.addView(number,weight(2));
        if(start+8<items.length()||page*24<total)controls.addView(button("下一页 ﹀",()->movePage(1),PANEL),weight(1));else controls.addView(new View(this),weight(1));
        if(!cards.isEmpty()&&!search)cards.get(Math.min(focusIndex,cards.size()-1)).requestFocus();
        else if(search&&queryView!=null)queryView.requestFocus();
    }
    private void movePage(int delta){
        if(delta>0&&screen*8+8<items.length()){screen++;focusIndex=0;renderCatalog();}
        else if(delta<0&&screen>0){screen--;focusIndex=0;renderCatalog();}
        else if(delta>0&&page*24<total){page++;loadCatalog(true);}
        else if(delta<0&&page>1){page--;loadCatalog(true);}
    }
    private View card(JSONObject item,int index){
        FrameLayout f=new FrameLayout(this);f.setBackground(fill(PANEL,12));f.setClipToOutline(true);f.setFocusable(true);f.setClickable(true);
        ImageView image=new ImageView(this);image.setScaleType(ImageView.ScaleType.CENTER_CROP);f.addView(image,new FrameLayout.LayoutParams(-1,-1));
        String url=item.optString("picture");if(url.startsWith("https://")||url.startsWith("http://"))Glide.with(this).load(url).centerCrop().into(image);
        TextView title=label(item.optString("title"),21,WHITE);title.setTypeface(Typeface.DEFAULT,Typeface.BOLD);
        title.setMaxLines(2);title.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,new int[]{0x00100820,0xee100820}));
        title.setPadding(dp(8),dp(22),dp(8),dp(10));f.addView(title,new FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM));
        f.setOnFocusChangeListener((v,has)->{
            if(has){focusIndex=index;f.setForeground(stroke(0x00000000,0xffe9c5ff,12));f.setElevation(dp(8));}
            else{f.setForeground(null);f.setElevation(0);}
        });
        f.setOnClickListener(v->openDetail(item));return f;
    }
    private LinearLayout keyboard(){
        LinearLayout k=column();queryView=button(query.isEmpty()?"⌕  搜索片名":query,this::editQuery,PANEL);
        k.addView(queryView,new LinearLayout.LayoutParams(-1,dp(48)));addGap(k,12);
        String letters="ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";
        for(int y=0;y<6;y++){
            LinearLayout line=row();k.addView(line,new LinearLayout.LayoutParams(-1,0,1));
            for(int x=0;x<6;x++){final String ch=String.valueOf(letters.charAt(y*6+x));
                line.addView(button(ch,()->{query+=ch;queryView.setText(query);},PANEL),weight(1));if(x<5)addGap(line,6);}
            addGap(k,6);
        }
        LinearLayout cmd=row();k.addView(cmd,new LinearLayout.LayoutParams(-1,dp(50)));
        cmd.addView(button("清空",()->{query="";queryView.setText("⌕ 搜索片名");},PANEL),weight(1));addGap(cmd,6);
        cmd.addView(button("删除",()->{if(!query.isEmpty())query=query.substring(0,query.length()-1);queryView.setText(query);},PANEL),weight(1));addGap(cmd,6);
        cmd.addView(button("搜索",()->{page=1;loadCatalog(false);},PURPLE),weight(1));return k;
    }
    private void editQuery(){
        EditText e=new EditText(this);e.setSingleLine(true);e.setText(query);
        new AlertDialog.Builder(this).setTitle("搜索片名").setView(e).setPositiveButton("搜索",(d,w)->{query=e.getText().toString().trim();page=1;loadCatalog(false);}).setNegativeButton("取消",null).show();
    }
    private void openDetail(JSONObject item){
        selected=item;detail=true;body.removeAllViews();body.addView(label("正在加载详情…",22,MUTED),new LinearLayout.LayoutParams(-1,0,1));
        final String id=item.optString("id");
        work(()->new Object[]{gateway().detail(id),gateway().episodes(id)},o->{
            Object[] pair=(Object[])o;selected=(JSONObject)pair[0];JSONArray episodes=(JSONArray)pair[1];renderDetail(selected,episodes);
        });
    }
    private void renderDetail(JSONObject item,JSONArray episodes){
        body.removeAllViews();LinearLayout content=row();body.addView(content,new LinearLayout.LayoutParams(-1,0,1));
        ImageView cover=new ImageView(this);cover.setScaleType(ImageView.ScaleType.FIT_CENTER);
        content.addView(cover,new LinearLayout.LayoutParams(0,-1,1));String pic=item.optString("picture");
        if(pic.startsWith("http://")||pic.startsWith("https://"))Glide.with(this).load(pic).into(cover);
        addGap(content,22);LinearLayout right=column();content.addView(right,new LinearLayout.LayoutParams(0,-1,2));
        TextView title=label(item.optString("title"),34,WHITE);title.setGravity(Gravity.START);right.addView(title);
        TextView year=label(item.optString("year")+"  "+item.optString("kind"),18,MUTED);year.setGravity(Gravity.START);right.addView(year);
        TextView desc=label(item.optString("description"),19,WHITE);desc.setGravity(Gravity.START);desc.setMaxLines(5);right.addView(desc,new LinearLayout.LayoutParams(-1,0,1));
        LinearLayout actions=row();right.addView(actions,new LinearLayout.LayoutParams(-1,dp(52)));
        TextView play=button("▶ 播放",()->{if(episodes.length()>0)play(item,episodes.optString(0),false,null);else message("暂无可播放剧集");},PURPLE);
        actions.addView(play,weight(1));addGap(actions,10);
        actions.addView(button("选集",()->{
            String[] names=new String[episodes.length()];for(int i=0;i<names.length;i++)names[i]=episodes.optString(i);
            if(names.length==0){message("暂无可播放剧集");return;}
            new AlertDialog.Builder(this).setTitle("选择剧集").setItems(names,(d,n)->play(item,names[n],false,null)).show();
        },PANEL),weight(1));addGap(actions,10);
        actions.addView(button("收藏",()->{store("favorites",item);android.widget.Toast.makeText(this,"已收藏",0).show();},PANEL),weight(1));play.requestFocus();
    }
    private void store(String key,JSONObject item){
        JSONArray a=readLocal(key),out=new JSONArray();out.put(item);
        for(int i=0;i<a.length()&&out.length()<100;i++){JSONObject j=a.optJSONObject(i);if(j!=null&&!j.optString("id").equals(item.optString("id")))out.put(j);}
        prefs.edit().putString(key,out.toString()).apply();
    }
    private JSONArray readLocal(String key){try{return new JSONArray(prefs.getString(key,"[]"));}catch(Exception e){return new JSONArray();}}
    private void localList(String key){
        generation++;detail=false;search=false;tab="";shell();items=readLocal(key);total=items.length();page=1;screen=0;renderCatalog();
    }
    private void play(JSONObject item,String episode,boolean live,JSONArray channels){
        Intent i=new Intent(this,PlaybackActivity.class);i.putExtra("base",base());i.putExtra("id",item.optString("id"));
        i.putExtra("title",item.optString(live?"name":"title"));i.putExtra("episode",episode);i.putExtra("live",live);
        if(channels!=null)i.putExtra("channels",channels.toString());if(!live)store("history",item);
        startActivity(i);
    }
    private void openLive(){
        if(base().isEmpty()){message("请设置 TVX 服务地址");return;}
        work(()->gateway().channels(),o->{JSONArray a=(JSONArray)o;if(a.length()==0){message("暂无直播频道");return;}
            String last=prefs.getString("last_channel","");int pos=0;
            for(int i=0;i<a.length();i++){JSONObject j=a.optJSONObject(i);if(j==null)continue;
                if(j.optString("id").equals(last)){pos=i;break;}if(last.isEmpty()&&j.optString("name").equals("CCTV-1"))pos=i;}
            JSONObject channel=a.optJSONObject(pos);if(channel!=null){body.removeAllViews();body.addView(button("进入直播",this::openLive,PANEL));play(channel,"",true,a);}
        });
    }
    @Override public void onBackPressed(){
        generation++;
        if(detail){detail=false;shell();renderCatalog();return;}
        if(search||!tab.isEmpty()){navigate("");return;}
        super.onBackPressed();
    }
    @Override protected void onDestroy(){generation++;io.shutdownNow();super.onDestroy();}
}
