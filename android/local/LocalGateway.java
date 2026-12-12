package com.huangenxu.tvx;

import android.net.Uri;
import com.github.catvod.crawler.Spider;
import com.github.tvbox.osc.api.ApiConfig;
import com.github.tvbox.osc.bean.SourceBean;
import com.github.tvbox.osc.bean.LiveChannelGroup;
import com.github.tvbox.osc.bean.LiveChannelItem;
import com.github.tvbox.osc.util.HawkConfig;
import com.orhanobut.hawk.Hawk;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** On-device adapter to the pinned TVBoxOS runtime. No external TVX server. */
final class LocalGateway {
    private static final ApiConfig api = ApiConfig.get();
    private static String loaded = "";
    private static boolean liveLoaded;
    private static final Map<String,JSONObject> details = new LinkedHashMap<>();
    private static final Map<String,LiveChannelItem> live = new LinkedHashMap<>();
    private static final Map<String,JSONArray> categories = new HashMap<>();
    private interface Load { void start(ApiConfig.LoadConfigCallback callback); }

    private static void await(Load task) throws Exception {
        CountDownLatch latch = new CountDownLatch(1);
        String[] error = {null};
        task.start(new ApiConfig.LoadConfigCallback() {
            public void success() { latch.countDown(); }
            public void error(String msg) { error[0] = msg == null ? "片源加载失败" : msg; latch.countDown(); }
            public void notice(String msg) {}
        });
        if (!latch.await(35, TimeUnit.SECONDS)) throw new IOException("片源加载超时");
        if (error[0] != null) throw new IOException(error[0]);
    }

    private static void configure(String base) throws Exception {
        if (base.equals(loaded)) return;
        loaded = ""; liveLoaded = false;
        details.clear(); live.clear(); categories.clear();
        Hawk.put(HawkConfig.API_URL, base);
        Hawk.put(HawkConfig.LIVE_API_URL, base);
        await(cb -> api.loadConfig(true, cb, null));
        String jar = api.getSpider();
        if (jar != null && !jar.isEmpty()) await(cb -> api.loadJar(true, jar, cb));
        loaded = base;
    }

    static synchronized JSONObject get(String base, String path, String... args) throws Exception {
        configure(base);
        Map<String,String> p = new HashMap<>();
        for (int i=0; i<args.length; i+=2) p.put(args[i],args[i+1]);
        String id=p.get("id");
        switch(path) {
            case "/v1/catalog": return catalog(p.get("kind"),p.get("q"),Integer.parseInt(p.get("pg")));
            case "/v1/detail": return new JSONObject().put("item", item(source(id), rawDetail(id)));
            case "/v1/episodes": return new JSONObject().put("episodes",new JSONArray(episodeMap(rawDetail(id)).keySet()));
            case "/v1/play": return playback(id,p.get("episode"),p.get("failed_offer_ids"));
            case "/v1/live": return channels();
            case "/v1/live/play": return livePlayback(id,p.get("failed_offer_ids"));
            default: throw new IOException("不支持的本地请求");
        }
    }

    private static String id(SourceBean s,String vod) { return Uri.encode(s.getKey())+"|"+Uri.encode(vod); }
    private static SourceBean source(String id) throws Exception {
        int i=id==null?-1:id.indexOf('|');
        if(i<0)throw new IOException("无效片源标识");
        SourceBean s=api.getSource(Uri.decode(id.substring(0,i)));
        if(s==null || s.getType()!=3)throw new IOException("该片源尚未支持");
        return s;
    }
    private static JSONObject json(String raw) throws Exception {
        if(raw==null||raw.trim().isEmpty())throw new IOException("片源没有返回数据");
        return new JSONObject(raw);
    }
    private static JSONObject item(SourceBean s,JSONObject v) throws Exception {
        return new JSONObject().put("id",id(s,v.optString("vod_id")))
            .put("title",v.optString("vod_name")).put("picture",v.optString("vod_pic"))
            .put("description",v.optString("vod_content")).put("year",v.optString("vod_year"))
            .put("kind",v.optString("type_name")).put("source",s.getName());
    }
    private static boolean matches(String kind,String name) {
        if(kind==null||kind.isEmpty())return true;
        if("movie".equals(kind))return name.contains("电影")||name.contains("影片");
        if("series".equals(kind))return name.contains("剧")&&!name.contains("戏曲");
        if("show".equals(kind))return name.contains("综艺")||name.contains("戏曲");
        return false;
    }
    private static List<SourceBean> sources() {
        List<SourceBean> result=new ArrayList<>();
        SourceBean home=api.getHomeSourceBean();
        if(home!=null&&home.getType()==3)result.add(home);
        for(SourceBean s:api.getSourceBeanList())
            if(s.getType()==3&&(home==null||!s.getKey().equals(home.getKey())))result.add(s);
        return result;
    }
    private static JSONObject catalog(String kind,String q,int page) throws Exception {
        Exception last=null;
        for(SourceBean s:sources()) {
            try {
                if(q!=null&&!q.isEmpty()&&!s.isSearchable())continue;
                Spider sp=api.getCSP(s);
                JSONObject result;
                if(q!=null&&!q.isEmpty()) {
                    result=json(sp.searchContent(q,false,String.valueOf(page)));
                } else {
                    JSONArray cls=categories.get(s.getKey());
                    if(cls==null || ((kind==null||kind.isEmpty())&&page==1)){
                        JSONObject home=json(sp.homeContent(false));cls=home.optJSONArray("class");
                        if(cls!=null)categories.put(s.getKey(),cls);
                        if((kind==null||kind.isEmpty())&&page==1){
                            JSONArray list=home.optJSONArray("list");
                            if(list!=null&&list.length()>0)return pack(s,home,page);
                            JSONObject rec=json(sp.homeVideoContent());
                            if(rec.optJSONArray("list")!=null&&rec.optJSONArray("list").length()>0)return pack(s,rec,page);
                        }
                    }
                    String tid="";
                    if(cls!=null)for(int i=0;i<cls.length();i++){
                        JSONObject c=cls.optJSONObject(i);
                        if(c!=null&&matches(kind,c.optString("type_name"))){tid=c.optString("type_id");break;}
                    }
                    if(tid.isEmpty())continue;
                    result=json(sp.categoryContent(tid,String.valueOf(page),false,new HashMap<>()));
                }
                JSONArray list=result.optJSONArray("list");
                if(list!=null&&list.length()>0)return pack(s,result,page);
            } catch(Exception e){last=e;}
            if(Thread.currentThread().isInterrupted())throw new InterruptedException();
        }
        if(last!=null)throw last;
        return new JSONObject().put("items",new JSONArray()).put("total",0);
    }
    private static JSONObject pack(SourceBean s,JSONObject result,int page) throws Exception {
        JSONArray list=result.optJSONArray("list"),items=new JSONArray();
        if(list!=null)for(int i=0;i<list.length();i++){
            JSONObject v=list.optJSONObject(i);
            if(v!=null&&!v.optString("vod_id").isEmpty()&&!v.optString("vod_name").isEmpty())items.put(item(s,v));
        }
        int count=result.optInt("total",items.length());
        int pages=result.optInt("pagecount",page);
        // TVX uses 24 items as the paging unit; retain a next page if supplied.
        int total=pages>page?Math.max(count,page*24+1):Math.min(count,(page-1)*24+items.length());
        return new JSONObject().put("items",items).put("total",total);
    }
    private static JSONObject rawDetail(String id) throws Exception {
        JSONObject cached=details.get(id);
        if(cached!=null)return cached;
        SourceBean s=source(id);
        JSONArray list=json(api.getCSP(s).detailContent(Collections.singletonList(Uri.decode(id.substring(id.indexOf('|')+1))))).getJSONArray("list");
        JSONObject v=list.getJSONObject(0);
        if(details.size()>=64)details.remove(details.keySet().iterator().next());
        details.put(id,v);return v;
    }
    private static final class Episode {
        final String flag,url;
        Episode(String flag,String url){this.flag=flag;this.url=url;}
    }
    private static Map<String,List<Episode>> episodeMap(JSONObject v){
        Map<String,List<Episode>> out=new LinkedHashMap<>();
        String[] flags=v.optString("vod_play_from").split("\\$\\$\\$",-1);
        String[] lines=v.optString("vod_play_url").split("\\$\\$\\$",-1);
        for(int i=0;i<Math.min(flags.length,lines.length);i++)for(String e:lines[i].split("#")){
            int n=e.indexOf('$');if(n<1||n==e.length()-1)continue;
            String name=e.substring(0,n),url=e.substring(n+1);
            List<Episode> group=out.get(name);
            if(group==null){group=new ArrayList<>();out.put(name,group);}
            group.add(new Episode(flags[i],url));
        }
        return out;
    }
    private static boolean excluded(String all,String id){return all!=null&&Arrays.asList(all.split(",")).contains(id);}
    private static JSONObject offer(String id,String url,JSONObject headers,int priority) throws Exception{
        if(!Gateway.isHttpUrl(url))throw new IOException("片源未返回直接播放地址");
        String path=Uri.parse(url).getPath();
        String format=path!=null&&path.toLowerCase(Locale.ROOT).endsWith(".m3u8")?"hls":"mp4";
        return new JSONObject().put("offer_id",id).put("url",url).put("format",format).put("priority",priority).put("headers",headers);
    }
    private static JSONObject playback(String id,String episode,String failed) throws Exception {
        SourceBean s=source(id);
        List<Episode> choices=episodeMap(rawDetail(id)).get(episode);
        JSONArray offers=new JSONArray();
        if(choices!=null)for(int i=0;i<choices.size()&&offers.length()<4;i++){
            String oid="local-"+i;if(excluded(failed,oid))continue;
            Episode e=choices.get(i);
            try{
                api.setCurrentPlaySourceKey(s.getKey());
                JSONObject p=json(api.getCSP(s).playerContent(e.flag,e.url,api.getVipParseFlags()));
                if(p.optInt("parse",0)!=0||p.optInt("jx",0)!=0)continue;
                JSONObject headers=p.optJSONObject("header");
                if(headers==null)headers=new JSONObject(p.optString("header","{}"));
                offers.put(offer(oid,p.optString("url"),headers,i));
            }catch(Exception ignored){}
        }
        if(offers.length()==0)throw new IOException("暂无直接可播放线路");
        return new JSONObject().put("offers",offers);
    }
    private static JSONObject channels() throws Exception {
        if(!liveLoaded){
            await(cb->api.loadLiveConfig(true,cb));
            // TVBoxOS returns a deferred loopback playlist descriptor for URL-based lives.
            // Complete the same second stage as its LivePlayActivity, off the UI thread.
            List<LiveChannelGroup> groups=api.getChannelGroupList();
            if(groups.size()==1 && groups.get(0).getGroupName().startsWith("http://127.0.0.1:9978/")){
                String url=groups.get(0).getGroupName();
                try(okhttp3.Response response=com.lzy.okgo.OkGo.<String>get(url).execute()){
                    if(!response.isSuccessful()||response.body()==null)throw new IOException("直播列表读取失败");
                    api.loadLives(com.github.tvbox.osc.util.live.TxtSubscribe.parseToJsonArray(response.body().string()));
                }
            }
            live.clear();
            for(LiveChannelGroup group:api.getChannelGroupList()){
                if(group.getGroupPassword()!=null&&!group.getGroupPassword().isEmpty())continue;
                for(LiveChannelItem c:group.getLiveChannels()){
                    if(c.getChannelName()==null||c.getChannelName().isEmpty())continue;
                    live.put("live-"+group.getGroupIndex()+"-"+c.getChannelIndex(),c);
                }
            }
            liveLoaded=true;
        }
        JSONArray result=new JSONArray();
        for(Map.Entry<String,LiveChannelItem> e:live.entrySet()){
            LiveChannelItem c=e.getValue();
            result.put(new JSONObject().put("id",e.getKey()).put("name",c.getChannelName()).put("logo",c.getChannelLogo()));
        }
        return new JSONObject().put("channels",result);
    }
    private static JSONObject livePlayback(String id,String failed) throws Exception {
        channels();
        LiveChannelItem c=live.get(id);JSONArray offers=new JSONArray();
        if(c!=null&&c.getChannelParse()==0&&c.getChannelUrls()!=null){
            List<String> urls=c.getChannelUrls();
            for(int i=0;i<urls.size()&&offers.length()<4;i++){
                String oid="live-"+i;
                if(!excluded(failed,oid)&&Gateway.isHttpUrl(urls.get(i)))offers.put(offer(oid,urls.get(i),new JSONObject(c.getHeaders()),i));
            }
        }
        if(offers.length()==0)throw new IOException("暂无直接可播放频道线路");
        return new JSONObject().put("offers",offers);
    }
}
