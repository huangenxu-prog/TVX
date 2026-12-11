package com.huangenxu.tvx;

import android.net.Uri;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.HashSet;
import java.util.concurrent.TimeUnit;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** The only network API used for catalog, episode and playback discovery. */
final class Gateway {
    private final String base;
    Gateway(String base) {
        if (!isHttpUrl(base)) throw new IllegalArgumentException("请设置有效的 TVX 服务地址");
        Uri uri=Uri.parse(base);
        if (uri.getQuery()!=null || uri.getFragment()!=null)
            throw new IllegalArgumentException("TVX 服务地址不能包含查询参数");
        this.base=base.replaceAll("/+$","");
    }
    static boolean isHttpUrl(String value){
        if(value==null||value.isEmpty())return false;
        try{
            java.net.URI uri=new java.net.URI(value);
            String scheme=uri.getScheme();
            return ("https".equalsIgnoreCase(scheme)||"http".equalsIgnoreCase(scheme))&&
                uri.getHost()!=null&&uri.getUserInfo()==null&&uri.getPort()<=65535;
        }catch(java.net.URISyntaxException e){return false;}
    }
    JSONObject get(String path, String... args) throws Exception {
        Uri.Builder b=Uri.parse(base+path).buildUpon();
        for (int i=0;i<args.length;i+=2) b.appendQueryParameter(args[i],args[i+1]);
        HttpURLConnection conn=(HttpURLConnection)new URL(b.build().toString()).openConnection();
        conn.setConnectTimeout(5000); conn.setReadTimeout(12000);
        conn.setInstanceFollowRedirects(false);
        conn.setRequestProperty("Accept","application/json");
        long began=System.nanoTime();
        try {
            int status=conn.getResponseCode();
            if(status!=200) throw new IOException(status==404?"暂无可播放内容":status==503?"服务暂时不可用":"网关错误 "+status);
            try(InputStream in=conn.getInputStream(); ByteArrayOutputStream out=new ByteArrayOutputStream()){
                byte[] buf=new byte[4096];int n;
                while((n=in.read(buf))!=-1){
                    if(Thread.currentThread().isInterrupted())throw new IOException("请求已取消");
                    if(System.nanoTime()-began>TimeUnit.SECONDS.toNanos(17))throw new IOException("请求超时");
                    if(out.size()+n>2*1024*1024)throw new IOException("响应过大");
                    out.write(buf,0,n);
                }
                return new JSONObject(out.toString("UTF-8"));
            }
        }finally{conn.disconnect();}
    }
    JSONObject catalog(String kind,String query,int page)throws Exception{
        return get("/v1/catalog","kind",kind,"q",query,"pg",String.valueOf(page));
    }
    JSONObject detail(String id)throws Exception{return get("/v1/detail","id",id).getJSONObject("item");}
    JSONArray episodes(String id)throws Exception{return get("/v1/episodes","id",id).getJSONArray("episodes");}
    JSONArray channels()throws Exception{
        JSONArray incoming=get("/v1/live").getJSONArray("channels"),result=new JSONArray();
        Set<String> seen=new HashSet<>();
        for(int i=0;i<incoming.length();i++){
            JSONObject channel=incoming.optJSONObject(i);
            if(channel==null)continue;
            String id=channel.optString("id"),name=channel.optString("name");
            if(!id.isEmpty()&&!name.isEmpty()&&seen.add(id))result.put(channel);
        }
        return result;
    }
    List<Offer> playback(String id,String episode,boolean live,Set<String> failed)throws Exception{
        StringBuilder excluded=new StringBuilder();
        for(String x:failed){if(excluded.length()>0)excluded.append(',');excluded.append(x);}
        JSONObject doc=live?get("/v1/live/play","id",id,"failed_offer_ids",excluded.toString()):
            get("/v1/play","id",id,"episode",episode,"failed_offer_ids",excluded.toString());
        JSONArray a=doc.getJSONArray("offers");
        List<Offer> result=new ArrayList<>();
        for(int i=0;i<a.length();i++){
            JSONObject raw=a.optJSONObject(i);
            if(raw==null)continue;
            try{
                Offer o=new Offer(raw);
                if(!failed.contains(o.id))result.add(o);
            }catch(IllegalArgumentException ignored){}
        }
        Collections.sort(result,(a1,b1)->Integer.compare(a1.priority,b1.priority));
        Set<String> unique=new HashSet<>();
        List<Offer> ordered=new ArrayList<>();
        for(Offer offer:result)if(unique.add(offer.id))ordered.add(offer);
        return ordered;
    }
    static final class Offer {
        final String id,url,format; final int priority;
        final Map<String,String> headers=new HashMap<>();
        Offer(JSONObject j){
            url=j.optString("url");
            if(!isHttpUrl(url))
                throw new IllegalArgumentException("invalid playback URL");
            id=j.optString("offer_id");
            if(id.isEmpty()||id.contains(","))throw new IllegalArgumentException("missing offer id");
            format=j.optString("format");
            if(!"mp4".equals(format)&&!"hls".equals(format))throw new IllegalArgumentException("unsupported format");
            priority=j.optInt("priority",100);
            long expires=j.optLong("expires_at",0);
            if(expires>0 && expires<=System.currentTimeMillis()/1000)throw new IllegalArgumentException("expired offer");
            JSONObject h=j.optJSONObject("headers");
            if(h!=null)for(Iterator<String> it=h.keys();it.hasNext();){
                String k=it.next(),v=h.optString(k);
                String lower=k.toLowerCase(Locale.ROOT);
                if(!lower.equals("user-agent")&&!lower.equals("referer")&&!lower.equals("origin")&&!lower.equals("accept"))continue;
                if(v.contains("\n")||v.contains("\r"))throw new IllegalArgumentException("bad header");
                headers.put(k,v);
            }
        }
    }
}
