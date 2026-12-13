package com.github.catvod.crawler;
import android.content.Context;
import java.util.List;
/** Compile-only ABI stub. Never included in the test JAR. */
public class Spider {
    public void init(Context context, String extend) throws Exception {}
    public void cancelByTag() {}
    public void destroy() {}
    public String searchContent(String key, boolean quick) throws Exception { return ""; }
    public String detailContent(List<String> ids) throws Exception { return ""; }
    public String playerContent(String flag, String id, List<String> vipFlags) throws Exception { return ""; }
}
