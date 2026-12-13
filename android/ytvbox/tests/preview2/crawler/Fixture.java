package com.github.catvod.spider;
import android.content.Context;
import com.github.catvod.crawler.Spider;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;
public final class Fixture extends Spider {
    private String base;
    public volatile int cancelled;
    public volatile int destroyed;
    @Override public void cancelByTag() { cancelled++; }
    @Override public void destroy() { destroyed++; }
    @Override public void init(Context context, String extend) {
        if (!Init.ready) throw new IllegalStateException("JAR Init not called");
        base = extend;
    }
    private String result() throws Exception {
        JSONObject row = new JSONObject().put("vod_id", "crawler")
                .put("vod_name", "TVX Fixture crawler").put("vod_year", "2026")
                .put("vod_play_from", "line1").put("vod_play_url", "第1集$" + base + "/fixture.mp4");
        return new JSONObject().put("list", new JSONArray().put(row)).toString();
    }
    @Override public String searchContent(String key, boolean quick) throws Exception { return result(); }
    @Override public String detailContent(List<String> ids) throws Exception { return result(); }
    @Override public String playerContent(String flag, String id, List<String> vipFlags) throws Exception {
        return new JSONObject().put("parse", 0).put("url", base + "/fixture.mp4").toString();
    }
}
