package com.github.tvbox.osc.api;

import static com.github.tvbox.osc.util.RegexUtils.getPattern;
import android.app.Activity;
import android.net.Uri;
import android.text.TextUtils;
import android.util.Base64;

import com.github.catvod.crawler.JarLoader;
import com.github.catvod.crawler.JsLoader;
import com.github.catvod.crawler.pyLoader;
import com.github.catvod.crawler.Spider;
import com.github.catvod.crawler.SpiderNull;
import com.github.catvod.crawler.python.IPyLoader;
import com.github.tvbox.osc.R;
import com.github.tvbox.osc.base.App;
import com.github.tvbox.osc.bean.IJKCode;
import com.github.tvbox.osc.bean.LiveChannelGroup;
import com.github.tvbox.osc.bean.LiveChannelItem;
import com.github.tvbox.osc.bean.ParseBean;
import com.github.tvbox.osc.bean.SourceBean;
import com.github.tvbox.osc.bean.Doh;
import com.github.tvbox.osc.server.ControlManager;
import com.github.tvbox.osc.ui.activity.HomeActivity;
import com.github.tvbox.osc.util.AES;
import com.github.tvbox.osc.util.ConfigInput;
import com.github.tvbox.osc.util.AdBlocker;
import com.github.tvbox.osc.util.DefaultConfig;
import com.github.tvbox.osc.util.HawkConfig;
import com.github.tvbox.osc.util.LatestRequest;
import com.github.tvbox.osc.util.M3U8;
import com.github.tvbox.osc.util.MD5;
import com.github.tvbox.osc.util.FileUtils;
import com.github.tvbox.osc.util.OkGoHelper;
import com.github.tvbox.osc.util.VideoParseRuler;
import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.lzy.okgo.OkGo;
import com.lzy.okgo.callback.AbsCallback;
import com.lzy.okgo.model.Response;
import com.orhanobut.hawk.Hawk;

import org.apache.commons.lang3.StringUtils;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.github.tvbox.osc.util.LOG;
/**
 * @author pj567
 * @date :2020/12/18
 * @description:
 */
public class ApiConfig {
    private static volatile ApiConfig instance;
    private final String namespace;
    private volatile boolean retired;
    private final VodRepositories repositories;

    public VodRepositories repositories() { return repositories; }

    public ApiConfig forSource(String key) {
        if (repositories == null || key == null || sourceBeanList.containsKey(key)) return this;
        ApiConfig owner = repositories.owner(key);
        return owner == null ? this : owner;
    }

    public String repositoryOf(String key) { return forSource(key).namespace; }
    private final LatestRequest configRequests = new LatestRequest();
    private final LatestRequest jarRequests = new LatestRequest();
    private final Object configRequestTag = new Object();
    private final Object jarRequestTag = new Object();
    private Activity loadOwner;
    private JsonObject loadedConfig;
    private String loadedApiUrl;

    private final LinkedHashMap<String, SourceBean> sourceBeanList;
    private SourceBean mHomeSource;
    private ParseBean mDefaultParse;
    private final List<LiveChannelGroup> liveChannelGroupList;
    private final List<ParseBean> parseBeanList;
    private List<String> vipParseFlags;
    private List<IJKCode> ijkCodes;
    private String spider = null;
    public String wallpaper = "";
    public JsonArray livePlayHeaders;
    private final SourceBean emptyHome = new SourceBean();

    private final JarLoader jarLoader;
    private final JsLoader jsLoader;
    private final IPyLoader pyLoader =  new pyLoader();
    private final String userAgent = "okhttp/3.15";

    private final String requestAccept = "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,image/apng,*/*;q=0.8,application/signed-exchange;v=b3;q=0.9";

    private ApiConfig() { this(""); }

    ApiConfig(String namespace) {
        this.namespace = namespace;
        jarLoader = new JarLoader(namespace);
        jsLoader = new JsLoader(namespace);
        repositories = namespace.isEmpty() ? new VodRepositories() : null;
        sourceBeanList = new LinkedHashMap<>();
        liveChannelGroupList = new ArrayList<>();
        parseBeanList = new ArrayList<>();
    }

    public static ApiConfig get() {
        if (instance == null) {
            synchronized (ApiConfig.class) {
                if (instance == null) {
                    instance = new ApiConfig();
                }
            }
        }
        return instance;
    }

    public static String FindResult(String json, String configKey) {
        String content = json;
        try {
            String plain = ConfigInput.plainObject(content);
            if (plain != null) return plain;
            if (AES.isJson(content)) return content;
            Pattern pattern = getPattern("[A-Za-z0]{8}\\*\\*");
            Matcher matcher = pattern.matcher(content);
            if (matcher.find()) {
                content = content.substring(content.indexOf(matcher.group()) + 10);
                content = new String(Base64.decode(content, Base64.DEFAULT));
            }
            if (content.startsWith("2423")) {
                String data = content.substring(content.indexOf("2324") + 4, content.length() - 26);
                content = new String(AES.toBytes(content)).toLowerCase();
                String key = AES.rightPadding(content.substring(content.indexOf("$#") + 2, content.indexOf("#$")), "0", 16);
                String iv = AES.rightPadding(content.substring(content.length() - 13), "0", 16);
                json = AES.CBC(data, key, iv);
            } else if (configKey != null && !AES.isJson(content)) {
                json = AES.ECB(content, configKey);
            } else {
                json = content;
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
        return json;
    }

    private static byte[] getImgJar(String body) {
        Pattern pattern = getPattern("[A-Za-z0]{8}\\*\\*");
        Matcher matcher = pattern.matcher(body);
        if (matcher.find()) {
            body = body.substring(body.indexOf(matcher.group()) + 10);
            return Base64.decode(body, Base64.DEFAULT);
        }
        return "".getBytes();
    }

    public void cancelLoads(Activity owner) {
        synchronized (configRequests) {
            if (loadOwner != owner) return;
            configRequests.invalidate();
            jarRequests.invalidate();
            loadOwner = null;
            OkGo.getInstance().cancelTag(configRequestTag);
            OkGo.getInstance().cancelTag(jarRequestTag);
        }
    }

    /** Discard state tied to the previous API while retaining the user's persisted preference. */
    public void clearConfiguration() {
        synchronized (configRequests) {
            if (repositories != null) repositories.replace(java.util.Collections.emptyList());
            configRequests.invalidate();
            jarRequests.invalidate();
            OkGo.getInstance().cancelTag(configRequestTag);
            OkGo.getInstance().cancelTag(jarRequestTag);
            sourceBeanList.clear();
            mHomeSource = null;
            mDefaultParse = null;
            parseBeanList.clear();
            liveChannelGroupList.clear();
            vipParseFlags = new ArrayList<>();
            ijkCodes = null; // parseJson initializes the configured/default codecs on the next load.
            loadedConfig = null;
            loadedApiUrl = null;
            spider = "";
            wallpaper = "";
            livePlayHeaders = null;
            AdBlocker.clear();
            VideoParseRuler.clearRule();
            clearLoader();
        }
    }

    public void loadConfig(boolean useCache, LoadConfigCallback callback, Activity activity) {
        final long request;
        synchronized (configRequests) {
            request = configRequests.begin();
            jarRequests.invalidate();
            loadOwner = activity;
            OkGo.getInstance().cancelTag(configRequestTag);
            OkGo.getInstance().cancelTag(jarRequestTag);
        }
        String configuredApi = Hawk.get(HawkConfig.API_URL, HomeActivity.getRes().getString(R.string.app_source));
        final String apiUrl = ConfigInput.location(configuredApi);
        if (apiUrl.isEmpty()) {
            configRequests.commit(request, () -> callback.error("源地址为空"));
            return;
        }
        loadConfigUrl(request, apiUrl, useCache, callback, 0, true);
    }

    private void loadConfigUrl(long request, String rawApiUrl, boolean useCache,
                               LoadConfigCallback callback, int directoryDepth, boolean resetRepositories) {
        final String apiUrl = ConfigInput.location(rawApiUrl);
        final boolean local = ConfigInput.isLocal(apiUrl);
        if (apiUrl.startsWith("file://")) {
            configRequests.commit(request, () -> callback.error("请使用共享存储中的配置文件"));
            return;
        }
        File cache = new File(App.getInstance().getFilesDir(), MD5.encode(apiUrl));
        if (!local && useCache && cache.exists()) {
            try {
                String json = readConfigFile(cache);
                configRequests.commit(request, () -> {
                    acceptConfig(request, apiUrl, json, useCache, callback, directoryDepth, resetRepositories);
                });
                return;
            } catch (Throwable th) {
                th.printStackTrace();
            }
        }
        if (!configRequests.isCurrent(request)) return;
        String tempKey = null;
        String configUrl;
        if (apiUrl.contains(";pk;")) {
            String[] parts = apiUrl.split(";pk;", 2);
            tempKey = parts[1];
            configUrl = parts[0].startsWith("clan") ? clanToAddress(parts[0])
                    : parts[0].startsWith("http") ? parts[0] : "http://" + parts[0];
        } else {
            configUrl = apiUrl.startsWith("clan") ? clanToAddress(apiUrl)
                    : apiUrl.startsWith("http") ? apiUrl : "http://" + apiUrl;
        }
        String configKey = tempKey;
        OkGo.<String>get(configUrl).tag(configRequestTag)
                .headers("User-Agent", userAgent)
                .headers("Accept", requestAccept)
                .execute(new AbsCallback<String>() {
                    @Override
                    public void onSuccess(Response<String> response) {
                        try {
                            configRequests.commit(request, () -> {
                                String json = response.body();
                                acceptConfig(request, apiUrl, json, useCache, callback, directoryDepth, resetRepositories);
                                try (FileOutputStream output = new FileOutputStream(cache)) {
                                    output.write(json.getBytes("UTF-8"));
                                } catch (IOException e) {
                                    e.printStackTrace();
                                }
                            });
                        } catch (Throwable th) {
                            th.printStackTrace();
                            configRequests.commit(request, () -> callback.error("解析配置失败"));
                        }
                    }

                    @Override
                    public void onError(Response<String> response) {
                        if (!configRequests.isCurrent(request)) return;
                        if (!local && cache.exists()) {
                            try {
                                String json = readConfigFile(cache);
                                configRequests.commit(request, () -> {
                                    acceptConfig(request, apiUrl, json, true, callback, directoryDepth, resetRepositories);
                                });
                                return;
                            } catch (Throwable th) {
                                th.printStackTrace();
                            }
                        }
                        configRequests.commit(request, () -> callback.error("拉取配置失败\n"
                                + (response.getException() != null ? response.getException().getMessage() : "")));
                    }

                    @Override
                    public String convertResponse(okhttp3.Response response) throws Throwable {
                        String result = response.body() == null ? "" : FindResult(response.body().string(), configKey);
                        if (apiUrl.startsWith("clan")) result = clanContentFix(clanToAddress(apiUrl), result);
                        return fixContentPath(apiUrl, result);
                    }
                });
    }

    private void acceptConfig(long request, String apiUrl, String json, boolean useCache,
                              LoadConfigCallback callback, int directoryDepth, boolean resetRepositories) {
        String plain = ConfigInput.plainObject(json);
        JsonObject config = new Gson().fromJson(plain == null ? json : plain, JsonObject.class);
        if (config == null) throw new IllegalArgumentException("Empty source configuration");
        if (!config.has("sites") && !config.has("video")
                && (config.has("urls") || config.has("storeHouse"))) {
            String directoryUrl = apiUrl.startsWith("clan://") ? clanToAddress(apiUrl) : apiUrl;
            List<String> urls = VodRepositories.readDirectory(directoryUrl, config);
            if (directoryDepth != 0 || repositories == null) {
                callback.directory(urls);
                return;
            }
            java.util.Set<String> visited = new java.util.LinkedHashSet<>();
            visited.add(directoryUrl);
            loadPrimary(request, urls, visited, useCache, callback);
            return;
        }
        // A multi-warehouse leaf must provide at least one valid VOD site.
        // Empty/status-only configurations cannot become the primary repository.
        if (directoryDepth != 0) {
            JsonElement video = config.has("video") ? config.get("video") : config;
            JsonElement sites = video != null && video.isJsonObject()
                    ? video.getAsJsonObject().get("sites") : null;
            boolean usable = false;
            if (sites != null && sites.isJsonArray()) {
                for (JsonElement site : sites.getAsJsonArray()) {
                    if (validVodSite(site)) { usable = true; break; }
                }
            }
            if (!usable) throw new IllegalArgumentException("仓库没有有效的点播站点");
        }
        parseJson(apiUrl, config);
        if (resetRepositories && repositories != null) repositories.replace(java.util.Collections.emptyList());
        callback.success();
    }

    private void loadPrimary(long request, List<String> urls, java.util.Set<String> visited,
                             boolean useCache, LoadConfigCallback callback) {
        if (!configRequests.isCurrent(request)) return;
        while (!urls.isEmpty() && visited.contains(urls.get(0))) urls.remove(0);
        if (urls.isEmpty() || visited.size() >= VodRepositories.MAX_DIRECTORY_NODES) {
            callback.error("多仓配置没有可用的主仓库");
            return;
        }
        String next = urls.remove(0);
        visited.add(next);
        loadConfigUrl(request, next, useCache, new LoadConfigCallback() {
            @Override public void success() {
                List<String> alternatives = new ArrayList<>();
                for (String url : urls) {
                    if (!visited.contains(url) && !alternatives.contains(url)) alternatives.add(url);
                }
                repositories.replace(alternatives, visited);
                callback.success();
            }

            @Override public void directory(List<String> children) {
                List<String> pending = new ArrayList<>();
                for (String url : children) {
                    if (!visited.contains(url) && !pending.contains(url)) pending.add(url);
                }
                for (String url : urls) {
                    if (!visited.contains(url) && !pending.contains(url)) pending.add(url);
                }
                if (pending.size() > VodRepositories.MAX_DIRECTORY_NODES)
                    pending.subList(VodRepositories.MAX_DIRECTORY_NODES, pending.size()).clear();
                loadPrimary(request, pending, visited, useCache, callback);
            }

            @Override public void retry() { error(""); }

            @Override public void error(String message) {
                loadPrimary(request, urls, visited, useCache, callback);
            }
        }, 1, false);
    }

    void loadVodRepository(String url, LoadConfigCallback callback) {
        long request = configRequests.begin();
        loadConfigUrl(request, url, true, callback, 1, false);
    }

    void abandonVodRepository() {
        retired = true;
        configRequests.invalidate();
        jarRequests.invalidate();
        OkGo.getInstance().cancelTag(configRequestTag);
        OkGo.getInstance().cancelTag(jarRequestTag);
        jarLoader.close();
        jarExecutor.shutdownNow();
        clearLoader();
    }

    private String readConfigFile(File file) throws IOException {
        StringBuilder content = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(new FileInputStream(file), "UTF-8"))) {
            String line;
            while ((line = reader.readLine()) != null) content.append(line).append('\n');
        }
        return content.toString();
    }

    private boolean commitJar(long config, long jar, Runnable mutation) {
        return configRequests.commit(config, () -> jarRequests.commit(jar, mutation));
    }

    /** jar 下载/加载/初始化专用单线程池: Init 可能阻塞数十秒, 不能占用调用线程 (尤其主线程)。 */
    private final ExecutorService jarExecutor = newJarExecutor();

    private static ExecutorService newJarExecutor() {
        java.util.concurrent.ThreadPoolExecutor executor = new java.util.concurrent.ThreadPoolExecutor(
                1, 1, 30L, java.util.concurrent.TimeUnit.SECONDS,
                new java.util.concurrent.LinkedBlockingQueue<Runnable>());
        // Loaded repository metadata can remain referenced without one permanent thread per owner.
        executor.allowCoreThreadTimeOut(true);
        return executor;
    }

    public void loadJar(boolean useCache, String spider, LoadConfigCallback callback) {
        // 缓存命中时原逻辑会在调用线程 (通常是主线程) 同步执行 jarLoader.load,
        // 里面的 Init.init 可能阻塞几十秒, 造成首页加载卡死。挪到后台线程执行,
        // 回调线程与下载路径一致, 上层回调已按主线程处理。
        jarExecutor.execute(() -> loadJarInner(useCache, spider, callback));
    }

    private void loadJarInner(boolean useCache, String spider, LoadConfigCallback callback) {
        final long config = configRequests.current();
        final long jar = jarRequests.begin();
        OkGo.getInstance().cancelTag(jarRequestTag);
        String[] urls = spider.split(";md5;");
        String jarUrl = urls[0];
        String md5 = urls.length > 1 ? urls[1].trim() : "";
        File cache = new File(App.getInstance().getFilesDir(), "csp/" + MD5.string2MD5(jarUrl + namespace) + ".jar");
        if (cache.exists() && (useCache || (!md5.isEmpty() && MD5.getFileMd5(cache).equalsIgnoreCase(md5))
                || (md5.isEmpty() && Boolean.parseBoolean(jarCache) && !FileUtils.isWeekAgo(cache)))) {
            final boolean[] loaded = {false};
            if (namespace.isEmpty()) commitJar(config, jar, () -> loaded[0] = jarLoader.load(cache.getAbsolutePath()));
            else if (configRequests.isCurrent(config) && jarRequests.isCurrent(jar))
                loaded[0] = jarLoader.load(cache.getAbsolutePath());
            if (loaded[0]) {
                commitJar(config, jar, callback::success);
                return;
            }
            if (useCache || !md5.isEmpty()) {
                commitJar(config, jar, () -> callback.error("从缓存加载jar失败"));
                return;
            }
        }
        boolean isJarInImg = jarUrl.startsWith("img+");
        File download = new File(cache.getParentFile(), cache.getName() + "." + config + "." + jar + ".tmp");
        OkGo.<File>get(jarUrl.replace("img+", "")).tag(jarRequestTag)
                .headers("User-Agent", userAgent)
                .headers("Accept", requestAccept)
                .execute(new AbsCallback<File>() {
                    @Override
                    public File convertResponse(okhttp3.Response response) throws Throwable {
                        if (!configRequests.isCurrent(config) || !jarRequests.isCurrent(jar)) return null;
                        File parent = download.getParentFile();
                        if (parent != null && !parent.isDirectory() && !parent.mkdirs() && !parent.isDirectory()) throw new IOException("无法创建JAR缓存目录");
                        if (response.body() == null) throw new IOException("JAR data is empty");
                        try (FileOutputStream output = new FileOutputStream(download)) {
                            if (isJarInImg) {
                                byte[] data = getImgJar(response.body().string());
                                if (data == null || data.length == 0) throw new IOException("JAR data is empty");
                                output.write(data);
                            } else {
                                try (InputStream input = response.body().byteStream()) {
                                    byte[] buffer = new byte[4096];
                                    int count;
                                    while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
                                }
                            }
                        } catch (Throwable error) {
                            download.delete();
                            throw error;
                        }
                        if (!configRequests.isCurrent(config) || !jarRequests.isCurrent(jar)) {
                            download.delete();
                            return null;
                        }
                        return download;
                    }

                    @Override
                    public void onSuccess(Response<File> response) {
                        if (namespace.isEmpty()) publishJar(response.body(), true);
                        else if (!jarExecutor.isShutdown()) {
                            try {
                                jarExecutor.execute(() -> publishJar(response.body(), false));
                            } catch (java.util.concurrent.RejectedExecutionException ignored) {
                                download.delete();
                            }
                        } else download.delete();
                    }

                    private void publishJar(File file, boolean primary) {
                        try {
                            boolean[] installed = {false};
                            commitJar(config, jar, () -> {
                                if (file == null || !download.exists()) {
                                    callback.error("从网络上加载jar地址字节数据为空");
                                } else if (!download.renameTo(cache)) {
                                    callback.error("无法写入JAR缓存");
                                } else if (primary) {
                                    if (jarLoader.load(cache.getAbsolutePath())) callback.success();
                                    else callback.error("从网络上加载jar写入缓存后加载失败");
                                } else installed[0] = true;
                            });
                            if (installed[0]) {
                                boolean loaded = jarLoader.load(cache.getAbsolutePath());
                                commitJar(config, jar, () -> {
                                    if (loaded) callback.success();
                                    else callback.error("从网络上加载jar写入缓存后加载失败");
                                });
                            }
                        } catch (Exception e) {
                            commitJar(config, jar, () -> callback.error("JAR加载异常: " + e.getMessage()));
                        } finally {
                            download.delete();
                        }
                    }

                    @Override
                    public void onError(Response<File> response) {
                        download.delete();
                        commitJar(config, jar, () -> {
                            if (namespace.isEmpty() && cache.exists()) jarLoader.load(cache.getAbsolutePath());
                            Throwable error = response.getException();
                            callback.error(error != null ? "从网络上加载jar失败：" + error.getMessage() : "未知网络错误");
                        });
                    }
                });
    }

    private String jarCache = "true";
    private void parseJson(String apiUrl, JsonObject infoJson) {
        JsonObject video = infoJson.has("video") ? infoJson.getAsJsonObject("video") : infoJson;
        JsonArray sites = video.getAsJsonArray("sites");
        if (sites == null && !infoJson.has("lives")) throw new IllegalArgumentException("No sites or live channels in source configuration");
        if (sites == null) sites = new JsonArray();
        jarCache = DefaultConfig.safeJsonString(infoJson, "jarCache", "true");
        spider = DefaultConfig.safeJsonString(infoJson, "spider", "");
        parseVodSites(sites);
        if (sourceBeanList.isEmpty() && (!namespace.isEmpty() || !infoJson.has("lives")))
            throw new IllegalArgumentException("No usable VOD sites in source configuration");
        parseVodParsers(infoJson);
        if (repositories == null) return;
        // doh: 源配置的安全DNS列表, 用其 ips 作为 DoH 引导解析, 系统DNS失联时安全DNS仍可用
        OkGoHelper.applyDohIps(infoJson.has("doh") && infoJson.get("doh").isJsonArray()
                ? Doh.arrayFrom(infoJson.get("doh").toString()) : null);
        // wallpaper
        wallpaper = DefaultConfig.safeJsonString(infoJson, "wallpaper", "");
        // 直播播放请求头
        livePlayHeaders = infoJson.getAsJsonArray("livePlayHeaders");
        applyLiveConfig(apiUrl, infoJson);
        loadedConfig = infoJson;
        loadedApiUrl = apiUrl;

        // Video parse rule for host
        if (infoJson.has("rules")) {
            VideoParseRuler.clearRule();
            for(JsonElement oneHostRule : infoJson.getAsJsonArray("rules")) {
                JsonObject obj = (JsonObject) oneHostRule;
                //嗅探过滤规则
                if (obj.has("host")) {
                    String host = obj.get("host").getAsString();
                    if (obj.has("rule")) {
                        JsonArray ruleJsonArr = obj.getAsJsonArray("rule");
                        ArrayList<String> rule = new ArrayList<>();
                        for (JsonElement one : ruleJsonArr) {
                            String oneRule = one.getAsString();
                            rule.add(oneRule);
                        }
                        if (rule.size() > 0) {
                            VideoParseRuler.addHostRule(host, rule);
                        }
                    }
                    if (obj.has("filter")) {
                        JsonArray filterJsonArr = obj.getAsJsonArray("filter");
                        ArrayList<String> filter = new ArrayList<>();
                        for (JsonElement one : filterJsonArr) {
                            String oneFilter = one.getAsString();
                            filter.add(oneFilter);
                        }
                        if (filter.size() > 0) {
                            VideoParseRuler.addHostFilter(host, filter);
                        }
                    }
                }
                //广告过滤规则
                if (obj.has("hosts") && obj.has("regex")) {
                    ArrayList<String> rule = new ArrayList<>();
                    ArrayList<String> ads = new ArrayList<>();
                    JsonArray regexArray = obj.getAsJsonArray("regex");
                    for (JsonElement one : regexArray) {
                        String regex = one.getAsString();
                        if (M3U8.isAd(regex)) ads.add(regex);
                        else rule.add(regex);
                    }
                    JsonArray array = obj.getAsJsonArray("hosts");
                    for (JsonElement one : array) {
                        String host = one.getAsString();
                        VideoParseRuler.addHostRule(host, rule);
                        VideoParseRuler.addHostRegex(host, ads);
                    }
                }
                //嗅探脚本规则 如 click
                if (obj.has("hosts") && obj.has("script")) {
                    ArrayList<String> scripts = new ArrayList<>();
                    JsonArray scriptArray = obj.getAsJsonArray("script");
                    for (JsonElement one : scriptArray) {
                        String script = one.getAsString();
                        scripts.add(script);
                    }
                    JsonArray array = obj.getAsJsonArray("hosts");
                    for (JsonElement one : array) {
                        String host = one.getAsString();
                        VideoParseRuler.addHostScript(host, scripts);
                    }
                }
            }
        }

        String defaultIJKADS = "{\"ijk\":[{\"options\":[{\"name\":\"opensles\",\"category\":4,\"value\":\"0\"},{\"name\":\"overlay-format\",\"category\":4,\"value\":\"842225234\"},{\"name\":\"framedrop\",\"category\":4,\"value\":\"0\"},{\"name\":\"soundtouch\",\"category\":4,\"value\":\"1\"},{\"name\":\"start-on-prepared\",\"category\":4,\"value\":\"1\"},{\"name\":\"http-detect-rangeupport\",\"category\":1,\"value\":\"0\"},{\"name\":\"fflags\",\"category\":1,\"value\":\"fastseek\"},{\"name\":\"skip_loop_filter\",\"category\":2,\"value\":\"48\"},{\"name\":\"reconnect\",\"category\":4,\"value\":\"1\"},{\"name\":\"enable-accurate-seek\",\"category\":4,\"value\":\"0\"},{\"name\":\"mediacodec\",\"category\":4,\"value\":\"0\"},{\"name\":\"mediacodec-auto-rotate\",\"category\":4,\"value\":\"0\"},{\"name\":\"mediacodec-handle-resolution-change\",\"category\":4,\"value\":\"0\"},{\"name\":\"mediacodec-hevc\",\"category\":4,\"value\":\"0\"},{\"name\":\"dns_cache_timeout\",\"category\":1,\"value\":\"600000000\"}],\"group\":\"软解码\"},{\"options\":[{\"name\":\"opensles\",\"category\":4,\"value\":\"0\"},{\"name\":\"overlay-format\",\"category\":4,\"value\":\"842225234\"},{\"name\":\"framedrop\",\"category\":4,\"value\":\"0\"},{\"name\":\"soundtouch\",\"category\":4,\"value\":\"1\"},{\"name\":\"start-on-prepared\",\"category\":4,\"value\":\"1\"},{\"name\":\"http-detect-rangeupport\",\"category\":1,\"value\":\"0\"},{\"name\":\"fflags\",\"category\":1,\"value\":\"fastseek\"},{\"name\":\"skip_loop_filter\",\"category\":2,\"value\":\"48\"},{\"name\":\"reconnect\",\"category\":4,\"value\":\"1\"},{\"name\":\"enable-accurate-seek\",\"category\":4,\"value\":\"0\"},{\"name\":\"mediacodec\",\"category\":4,\"value\":\"1\"},{\"name\":\"mediacodec-auto-rotate\",\"category\":4,\"value\":\"1\"},{\"name\":\"mediacodec-handle-resolution-change\",\"category\":4,\"value\":\"1\"},{\"name\":\"mediacodec-hevc\",\"category\":4,\"value\":\"1\"},{\"name\":\"dns_cache_timeout\",\"category\":1,\"value\":\"600000000\"}],\"group\":\"硬解码\"}],\"ads\":[\"mimg.0c1q0l.cn\",\"www.googletagmanager.com\",\"www.google-analytics.com\",\"mc.usihnbcq.cn\",\"mg.g1mm3d.cn\",\"mscs.svaeuzh.cn\",\"cnzz.hhttm.top\",\"tp.vinuxhome.com\",\"cnzz.mmstat.com\",\"www.baihuillq.com\",\"s23.cnzz.com\",\"z3.cnzz.com\",\"c.cnzz.com\",\"stj.v1vo.top\",\"z12.cnzz.com\",\"img.mosflower.cn\",\"tips.gamevvip.com\",\"ehwe.yhdtns.com\",\"xdn.cqqc3.com\",\"www.jixunkyy.cn\",\"sp.chemacid.cn\",\"hm.baidu.com\",\"s9.cnzz.com\",\"z6.cnzz.com\",\"um.cavuc.com\",\"mav.mavuz.com\",\"wofwk.aoidf3.com\",\"z5.cnzz.com\",\"xc.hubeijieshikj.cn\",\"tj.tianwenhu.com\",\"xg.gars57.cn\",\"k.jinxiuzhilv.com\",\"cdn.bootcss.com\",\"ppl.xunzhuo123.com\",\"xomk.jiangjunmh.top\",\"img.xunzhuo123.com\",\"z1.cnzz.com\",\"s13.cnzz.com\",\"xg.huataisangao.cn\",\"z7.cnzz.com\",\"xg.huataisangao.cn\",\"z2.cnzz.com\",\"s96.cnzz.com\",\"q11.cnzz.com\",\"thy.dacedsfa.cn\",\"xg.whsbpw.cn\",\"s19.cnzz.com\",\"z8.cnzz.com\",\"s4.cnzz.com\",\"f5w.as12df.top\",\"ae01.alicdn.com\",\"www.92424.cn\",\"k.wudejia.com\",\"vivovip.mmszxc.top\",\"qiu.xixiqiu.com\",\"cdnjs.hnfenxun.com\",\"cms.qdwght.com\"]}";
        JsonObject defaultJson = new Gson().fromJson(defaultIJKADS, JsonObject.class);
        // 广告地址
        if(AdBlocker.isEmpty()){
            //默认广告拦截
            for (JsonElement host : defaultJson.getAsJsonArray("ads")) {
                AdBlocker.addAdHost(host.getAsString());
            }
            //追加的广告拦截
            if(infoJson.has("ads")){
                for (JsonElement host : infoJson.getAsJsonArray("ads")) {
                    if(!AdBlocker.hasHost(host.getAsString())){
                        AdBlocker.addAdHost(host.getAsString());
                    }
                }
            }
        }
        // IJK解码配置
        if (ijkCodes == null) {
            ijkCodes = new ArrayList<>();
            boolean foundOldSelect = false;
            String ijkCodec = Hawk.get(HawkConfig.IJK_CODEC, "");
            JsonArray ijkJsonArray = infoJson.has("ijk") ? infoJson.get("ijk").getAsJsonArray() : defaultJson.get("ijk").getAsJsonArray();
            for (JsonElement opt : ijkJsonArray) {
                JsonObject obj = (JsonObject) opt;
                String name = obj.get("group").getAsString();
                LinkedHashMap<String, String> baseOpt = new LinkedHashMap<>();
                for (JsonElement cfg : obj.get("options").getAsJsonArray()) {
                    JsonObject cObj = (JsonObject) cfg;
                    String key = cObj.get("category").getAsString() + "|" + cObj.get("name").getAsString();
                    String val = cObj.get("value").getAsString();
                    baseOpt.put(key, val);
                }
                IJKCode codec = new IJKCode();
                codec.setName(name);
                codec.setOption(baseOpt);
                if (name.equals(ijkCodec) || TextUtils.isEmpty(ijkCodec)) {
                    codec.selected(true);
                    ijkCodec = name;
                    foundOldSelect = true;
                } else {
                    codec.selected(false);
                }
                ijkCodes.add(codec);
            }
            if (!foundOldSelect && ijkCodes.size() > 0) {
                ijkCodes.get(0).selected(true);
            }
        }
    }

    private void putLiveHistory(String url) {
        if (!url.isEmpty()) {
            ArrayList<String> liveHistory = Hawk.get(HawkConfig.LIVE_HISTORY, new ArrayList<String>());
            if (!liveHistory.contains(url))
                liveHistory.add(0, url);
            if (liveHistory.size() > 20)
                liveHistory.remove(20);
            Hawk.put(HawkConfig.LIVE_HISTORY, liveHistory);
        }
    }

    private static boolean validVodSite(JsonElement value) {
        if (value == null || !value.isJsonObject()) return false;
        JsonObject obj = value.getAsJsonObject();
        try {
            if (!obj.has("key") || !obj.get("key").isJsonPrimitive()
                    || !obj.getAsJsonPrimitive("key").isString()
                    || obj.get("key").getAsString().trim().isEmpty()) return false;
            if (!obj.has("api") || !obj.get("api").isJsonPrimitive()
                    || !obj.getAsJsonPrimitive("api").isString()
                    || obj.get("api").getAsString().trim().isEmpty()) return false;
            if (!obj.has("type") || !obj.get("type").isJsonPrimitive()) return false;
            obj.get("type").getAsInt();
            return true;
        } catch (RuntimeException malformed) {
            return false;
        }
    }

    private void parseVodSites(JsonArray sites) {
        sourceBeanList.clear();
        mHomeSource = null;
        mDefaultParse = null;
        SourceBean firstSite = null;
        for (JsonElement opt : sites) {
            if (!validVodSite(opt)) continue;
            try {
            JsonObject obj = opt.getAsJsonObject();
            SourceBean sb = new SourceBean();
            String siteKey = obj.get("key").getAsString().trim();
            sb.setKey(namespace.isEmpty() ? siteKey : namespace + ":" + siteKey);
            sb.setName(obj.has("name")?obj.get("name").getAsString().trim():siteKey);
            sb.setType(obj.get("type").getAsInt());
            sb.setApi(obj.get("api").getAsString().trim());
            sb.setSearchable(DefaultConfig.safeJsonInt(obj, "searchable", 1));
            sb.setQuickSearch(DefaultConfig.safeJsonInt(obj, "quickSearch", 1));
            sb.setChangeable(DefaultConfig.safeJsonInt(obj, "changeable", 1));
            if(siteKey.startsWith("py_")){
                sb.setFilterable(1);
            }else {
                sb.setFilterable(DefaultConfig.safeJsonInt(obj, "filterable", 1));
            }
            sb.setHide(DefaultConfig.safeJsonInt(obj, "hide", 0));
            sb.setPlayerUrl(DefaultConfig.safeJsonString(obj, "playUrl", ""));
            sb.setExt(DefaultConfig.safeJsonString(obj, "ext", ""));
            sb.setJar(DefaultConfig.safeJsonString(obj, "jar", ""));
            sb.setPlayerType(DefaultConfig.safeJsonInt(obj, "playerType", -1));
            sb.setCategories(DefaultConfig.safeJsonStringList(obj, "categories"));
            sb.setClickSelector(DefaultConfig.safeJsonString(obj, "click", ""));
            sb.setStyle(DefaultConfig.safeJsonString(obj, "style", ""));
            if (firstSite == null && sb.getHide() == 0)
                firstSite = sb;
            sourceBeanList.put(sb.getKey(), sb);
            } catch (RuntimeException malformed) {
                android.util.Log.w("TVXConfig", "Ignoring invalid VOD site entry");
            }
        }
        if (repositories == null) {
            mHomeSource = firstSite;
        } else if (firstSite != null) {
            String home = Hawk.get(HawkConfig.HOME_API, "");
            SourceBean sh = getSource(home);
            if (sh == null || sh.getHide() == 1)
                setSourceBean(firstSite);
            else
                setSourceBean(sh);
        }
    }

    private void parseVodParsers(JsonObject infoJson) {
        // 需要使用vip解析的flag
        vipParseFlags = DefaultConfig.safeJsonStringList(infoJson, "flags");
        // 解析地址
        parseBeanList.clear();
        if (infoJson.has("parses")) {
            JsonArray parses = infoJson.get("parses").getAsJsonArray();
            for (JsonElement opt : parses) {
                JsonObject obj = (JsonObject) opt;
                ParseBean pb = new ParseBean();
                pb.setName(obj.get("name").getAsString().trim());
                pb.setUrl(obj.get("url").getAsString().trim());
                String ext = obj.has("ext") ? obj.get("ext").getAsJsonObject().toString() : "";
                pb.setExt(ext);
                pb.setType(DefaultConfig.safeJsonInt(obj, "type", 0));
                parseBeanList.add(pb);
            }
            if(!parseBeanList.isEmpty()){
                addSuperParse();
            }
        }
        // 获取默认解析
        if (repositories == null) {
            if (!parseBeanList.isEmpty()) {
                mDefaultParse = parseBeanList.get(0);
                mDefaultParse.setDefault(true);
            }
        } else if (!parseBeanList.isEmpty()) {
            String defaultParse = Hawk.get(HawkConfig.DEFAULT_PARSE, "");
            if (!TextUtils.isEmpty(defaultParse))
                for (ParseBean pb : parseBeanList) {
                    if (pb.getName().equals(defaultParse))
                        setDefaultParse(pb);
                }
            if (mDefaultParse == null)
                setDefaultParse(parseBeanList.get(0));
        }

    }

    public static void putEPGHistory(String url) {
        if (!url.isEmpty()) {
            ArrayList<String> epgHistory = Hawk.get(HawkConfig.EPG_HISTORY, new ArrayList<String>());
            if (!epgHistory.contains(url))
                epgHistory.add(0, url);
            if (epgHistory.size() > 20)
                epgHistory.remove(20);
            Hawk.put(HawkConfig.EPG_HISTORY, epgHistory);
        }
    }

    public void loadLives(JsonArray livesArray) {
        liveChannelGroupList.clear();
        int groupIndex = 0;
        int channelIndex = 0;
        int channelNum = 0;
        for (JsonElement groupElement : livesArray) {
            LiveChannelGroup liveChannelGroup = new LiveChannelGroup();
            liveChannelGroup.setLiveChannels(new ArrayList<LiveChannelItem>());
            liveChannelGroup.setGroupIndex(groupIndex++);
            String groupName = ((JsonObject) groupElement).get("group").getAsString().trim();
            String[] splitGroupName = groupName.split("_", 2);
            liveChannelGroup.setGroupName(splitGroupName[0]);
            if (splitGroupName.length > 1)
                liveChannelGroup.setGroupPassword(splitGroupName[1]);
            else
                liveChannelGroup.setGroupPassword("");
            channelIndex = 0;
            for (JsonElement channelElement : ((JsonObject) groupElement).get("channels").getAsJsonArray()) {
                JsonObject obj = (JsonObject) channelElement;
                LiveChannelItem liveChannelItem = new LiveChannelItem();
                liveChannelItem.setChannelName(obj.get("name").getAsString().trim());
                liveChannelItem.setChannelIndex(channelIndex++);
                liveChannelItem.setChannelNum(++channelNum);
                ArrayList<String> urls = DefaultConfig.safeJsonStringList(obj, "urls");
                ArrayList<String> catchups = DefaultConfig.safeJsonStringList(obj, "catchups");
                ArrayList<String> sourceNames = new ArrayList<>();
                ArrayList<String> sourceUrls = new ArrayList<>();
                int sourceIndex = 1;
                for (String url : urls) {
                    String[] splitText = url.split("\\$", 2);
                    sourceUrls.add(splitText[0]);
                    if (splitText.length > 1)
                        sourceNames.add(splitText[1]);
                    else
                        sourceNames.add("源" + sourceIndex);
                    sourceIndex++;
                }
                liveChannelItem.setChannelSourceNames(sourceNames);
                liveChannelItem.setChannelUrls(sourceUrls);
                liveChannelItem.setChannelCatchups(catchups);
                liveChannelGroup.getLiveChannels().add(liveChannelItem);
            }
            liveChannelGroupList.add(liveChannelGroup);
        }
    }

    /** Rebuild only live groups when the user changes or clears the live URL. */
    public void refreshLiveConfig() {
        String live = Hawk.get(HawkConfig.LIVE_URL, "");
        if (live != null && !live.trim().isEmpty()) {
            setLivePlaylist(live);
        } else if (loadedConfig != null) {
            applyLiveConfig(loadedApiUrl, loadedConfig);
        } else {
            liveChannelGroupList.clear();
        }
    }

    /** Shared address conversion for both settings and live-source reload. */
    public String livePlaylistProxy(String input) {
        String address = ConfigInput.location(input);
        if (address.startsWith("clan://")) address = clanToAddress(address);
        if (address.isEmpty() || address.startsWith("file://"))
            throw new IllegalArgumentException("Invalid live playlist location");
        String encoded = Base64.encodeToString(address.getBytes(java.nio.charset.Charset.forName("UTF-8")),
                Base64.DEFAULT | Base64.URL_SAFE | Base64.NO_WRAP);
        return ControlManager.get().getAddress(true) + "proxy?do=live&type=txt&ext=" + encoded;
    }

    private void setLivePlaylist(String input) {
        String address = livePlaylistProxy(input);
        liveChannelGroupList.clear();
        LiveChannelGroup group = new LiveChannelGroup();
        group.setGroupName(address);
        liveChannelGroupList.add(group);
    }

    private void applyLiveConfig(String apiUrl, JsonObject infoJson) {
        // takagen99: Check if Live URL is setup in Settings, if no, get from File Config
        liveChannelGroupList.clear();           //修复从后台切换重复加载频道列表
        String liveURL = Hawk.get(HawkConfig.LIVE_URL, "");
        String epgURL  = Hawk.get(HawkConfig.EPG_URL, "");

        String liveURL_final = null;
        try {
            if (infoJson.has("lives") && infoJson.get("lives").isJsonArray()
                    && infoJson.getAsJsonArray("lives").size() > 0) {
                JsonObject livesOBJ = infoJson.get("lives").getAsJsonArray().get(0).getAsJsonObject();
                String lives = livesOBJ.toString();
                int index = lives.indexOf("proxy://");
                if (index != -1) {
                    int endIndex = lives.lastIndexOf("\"");
                    String url = lives.substring(index, endIndex);
                    url = DefaultConfig.checkReplaceProxy(url);

                    //clan
                    String extUrl = Uri.parse(url).getQueryParameter("ext");
                    if (extUrl != null && !extUrl.isEmpty()) {
                        String extUrlFix;
                        if (extUrl.startsWith("http") || extUrl.startsWith("clan://")) {
                            extUrlFix = extUrl;
                        } else {
                            extUrlFix = new String(Base64.decode(extUrl, Base64.DEFAULT | Base64.URL_SAFE | Base64.NO_WRAP), "UTF-8");
                        }
                        if (extUrlFix.startsWith("clan://")) {
                            extUrlFix = clanContentFix(clanToAddress(apiUrl), extUrlFix);
                        }

                        // takagen99: Capture Live URL into Config
                        System.out.println("Live URL :" + extUrlFix);
                        putLiveHistory(extUrlFix);
                        // Overwrite with Live URL from Settings
                        if (StringUtils.isBlank(liveURL)) {
                            Hawk.put(HawkConfig.LIVE_URL, extUrlFix);
                        } else {
                            extUrlFix = liveURL;
                        }

                        // Final Live URL
                        liveURL_final = extUrlFix;

//                    // Encoding the Live URL
//                    extUrlFix = Base64.encodeToString(extUrlFix.getBytes("UTF-8"), Base64.DEFAULT | Base64.URL_SAFE | Base64.NO_WRAP);
//                    url = url.replace(extUrl, extUrlFix);
                    }

                    // takagen99 : Getting EPG URL from File Config & put into Settings
                    if (livesOBJ.has("epg")) {
                        String epg = livesOBJ.get("epg").getAsString();
                        System.out.println("EPG URL :" + epg);
                        putEPGHistory(epg);
                        // Overwrite with EPG URL from Settings
                        if (StringUtils.isBlank(epgURL)) {
                            Hawk.put(HawkConfig.EPG_URL, epg);
                        } else {
                            Hawk.put(HawkConfig.EPG_URL, epgURL);
                        }
                    }

//                // Populate Live Channel Listing
//                LiveChannelGroup liveChannelGroup = new LiveChannelGroup();
//                liveChannelGroup.setGroupName(url);
//                liveChannelGroupList.add(liveChannelGroup);

                } else {

                    // if FongMi Live URL Formatting exists
                    if (!lives.contains("type")) {
                        loadLives(infoJson.get("lives").getAsJsonArray());
                    } else {
                        JsonObject fengMiLives = infoJson.get("lives").getAsJsonArray().get(0).getAsJsonObject();
                        Hawk.put(HawkConfig.LIVE_PLAYER_TYPE, DefaultConfig.safeJsonInt(fengMiLives, "playerType", -1));
                        String type = fengMiLives.get("type").getAsString();
                        if (type.equals("0")) {
                            String url = fengMiLives.get("url").getAsString();

                            // takagen99 : Getting EPG URL from File Config & put into Settings
                            if (fengMiLives.has("epg")) {
                                String epg = fengMiLives.get("epg").getAsString();
                                System.out.println("EPG URL :" + epg);
                                putEPGHistory(epg);
                                // Overwrite with EPG URL from Settings
                                if (StringUtils.isBlank(epgURL)) {
                                    Hawk.put(HawkConfig.EPG_URL, epg);
                                } else {
                                    Hawk.put(HawkConfig.EPG_URL, epgURL);
                                }
                            }

                            if (url.startsWith("http")) {
                                // takagen99: Capture Live URL into Settings
                                System.out.println("Live URL :" + url);
                                putLiveHistory(url);
                                // Overwrite with Live URL from Settings
                                if (StringUtils.isBlank(liveURL)) {
                                    Hawk.put(HawkConfig.LIVE_URL, url);
                                } else {
                                    url = liveURL;
                                }

                                // Final Live URL
                                liveURL_final = url;

//                            url = Base64.encodeToString(url.getBytes("UTF-8"), Base64.DEFAULT | Base64.URL_SAFE | Base64.NO_WRAP);
                            }
                        }
                    }
                }

            }
        } catch (Throwable th) {
            th.printStackTrace();
        }
        // The independent playlist must still work if a VOD live section is malformed.
        if (StringUtils.isBlank(liveURL_final)) liveURL_final = liveURL;
        if (!StringUtils.isBlank(liveURL_final)) {
            try { setLivePlaylist(liveURL_final); }
            catch (RuntimeException invalid) { LOG.i("Invalid live playlist configuration"); }
        }

    }

    public String getSpider() {
        return spider;
    }

    /** A declared JAR is not necessarily used by any site or parser. */
    boolean hasCrawlerSites() {
        for (SourceBean site : sourceBeanList.values()) {
            if (site.getType() == 3) return true;
        }
        return false;
    }

    boolean hasJarParsers() {
        for (ParseBean parser : parseBeanList) {
            if (parser.getType() == 2 || parser.getType() == 3) return true;
        }
        return false;
    }

    /** Only called before a secondary owner is published. Never evict an existing source. */
    boolean retainHttpSitesWithoutCrawler() {
        if (repositories != null || hasJarParsers()) return false;
        boolean hasHttp = false;
        for (SourceBean site : sourceBeanList.values()) {
            int type = site.getType();
            if (type == 0 || type == 1 || type == 4) { hasHttp = true; break; }
        }
        if (!hasHttp) return false;
        java.util.Iterator<SourceBean> iterator = sourceBeanList.values().iterator();
        while (iterator.hasNext()) {
            int type = iterator.next().getType();
            if (type != 0 && type != 1 && type != 4) iterator.remove();
        }
        mHomeSource = null;
        for (SourceBean site : sourceBeanList.values()) {
            if (site.getHide() == 0) { mHomeSource = site; break; }
        }
        spider = "";
        return true;
    }

    public Spider getCSP(SourceBean sourceBean) {
        if (retired || sourceBean == null) return new SpiderNull();
        String key = sourceBean.getKey();
        ApiConfig owner = forSource(key);
        if (key != null && key.startsWith("tvx@")
                && (owner.retired || owner.sourceBeanList.get(key) != sourceBean)) return new SpiderNull();
        if (owner != this) return owner.getCSP(sourceBean);
        if (sourceBean.getApi().endsWith(".js") || sourceBean.getApi().contains(".js?")){
            return jsLoader.getSpider(sourceBean.getKey(), sourceBean.getApi(), sourceBean.getExt(), sourceBean.getJar());
        }else if (sourceBean.getApi().contains(".py")) {
            return pyLoader.getSpider(sourceBean.getKey(), sourceBean.getApi(), sourceBean.getExt());
        } else {
            return jarLoader.getSpider(sourceBean.getKey(), sourceBean.getApi(), sourceBean.getExt(), sourceBean.getJar());
        }
    }

    public Spider getPyCSP(String url) {
        return pyLoader.getSpider(MD5.string2MD5(url), url, "");
    }
	
    public Object[] proxyLocal(Map<String,String> param) {
        if (retired || param == null) return null;
        String siteKey = param.get("siteKey");
        ApiConfig owner = forSource(siteKey);
        if (siteKey != null && siteKey.startsWith("tvx@")
                && (owner.retired || !owner.sourceBeanList.containsKey(siteKey))) return null;
        if (owner != this) return owner.proxyLocal(param);
        if ("js".equals(param.get("do"))) {
            return jsLoader.proxyInvoke(param);
        }
        SourceBean sourceBean = getSource(siteKey);
        if (sourceBean == null) sourceBean = getHomeSourceBean();
        String apiString = sourceBean.getApi();
        if (apiString.contains(".py")) return pyLoader.proxyInvoke(param);
        if (apiString.endsWith(".js") || apiString.contains(".js?")) return jsLoader.proxyInvoke(param);
        return jarLoader.proxyInvoke(param);
    }

    public JSONObject jsonExt(String key, LinkedHashMap<String, String> jxs, String url) {
        return jarLoader.jsonExt(key, jxs, url);
    }

    public JSONObject jsonExtMix(String flag, String key, String name, LinkedHashMap<String, HashMap<String, String>> jxs, String url) {
        return jarLoader.jsonExtMix(flag, key, name, jxs, url);
    }

    public interface LoadConfigCallback {
        void success();

        void retry();

        void error(String msg);

        default void directory(List<String> urls) {
            error("备用仓库必须是单仓配置");
        }
    }

    public interface FastParseCallback {
        void success(boolean parse, String url, Map<String, String> header);

        void fail(int code, String msg);
    }

    public SourceBean getSource(String key) {
        return forSource(key).sourceBeanList.get(key);
    }

    public void setSourceBean(SourceBean sourceBean) {
        this.mHomeSource = sourceBean;
        Hawk.put(HawkConfig.HOME_API, sourceBean.getKey());
    }

    public void setDefaultParse(ParseBean parseBean) {
        if (this.mDefaultParse != null)
            this.mDefaultParse.setDefault(false);
        this.mDefaultParse = parseBean;
        if (repositories != null) Hawk.put(HawkConfig.DEFAULT_PARSE, parseBean.getName());
        parseBean.setDefault(true);
    }

    public ParseBean getDefaultParse() {
        return mDefaultParse;
    }

    public List<SourceBean> getSourceBeanList() {
        return new ArrayList<>(sourceBeanList.values());
    }

    public List<ParseBean> getParseBeanList() {
        return parseBeanList;
    }

    public List<String> getVipParseFlags() {
        return vipParseFlags;
    }

    public SourceBean getHomeSourceBean() {
        return mHomeSource == null ? emptyHome : mHomeSource;
    }

    public List<LiveChannelGroup> getChannelGroupList() {
        return liveChannelGroupList;
    }

    public List<IJKCode> getIjkCodes() {
        return ijkCodes;
    }

    public IJKCode getCurrentIJKCode() {
        String codeName = Hawk.get(HawkConfig.IJK_CODEC, "");
        return getIJKCodec(codeName);
    }

    public IJKCode getIJKCodec(String name) {
        for (IJKCode code : ijkCodes) {
            if (code.getName().equals(name))
                return code;
        }
        return ijkCodes.get(0);
    }

    public JsonArray getLivePlayHeaders() {
        return livePlayHeaders;
    }

    String clanToAddress(String lanLink) {
        if (lanLink.startsWith("clan://localhost/")) {
            return lanLink.replace("clan://localhost/", ControlManager.get().getAddress(true) + "file/");
        } else {
            String link = lanLink.substring(7);
            int end = link.indexOf('/');
            return "http://" + link.substring(0, end) + "/file/" + link.substring(end + 1);
        }
    }

    String clanContentFix(String lanLink, String content) {
        String fix = lanLink.substring(0, lanLink.indexOf("/file/") + 6);
        return content.replace("clan://", fix);
    }

    String fixContentPath(String url, String content) {
        if (content.contains("\"./")) {
            url=url.replace("file://","clan://localhost/");
            if (!url.startsWith("http") && !url.startsWith("clan://")) {
                url = "http://" + url;
            }
            if (url.startsWith("clan://")) url = clanToAddress(url);
            content = content.replace("\"./", "\"" + url.substring(0, url.lastIndexOf("/") + 1));
        }
        return content;
    }

    public void clearJarLoader()
    {
        jarLoader.clear();
    }
    private void addSuperParse(){
        ParseBean superPb = new ParseBean();
        superPb.setName("超级解析");
        superPb.setUrl("SuperParse");
        superPb.setExt("");
        superPb.setType(4);
        parseBeanList.add(0, superPb);
    }
    public void clearLoader(){
        jarLoader.clear();
        pyLoader.clear();
        jsLoader.clear();
    }
    String miTV(String url) {
        if (url.startsWith("p") || url.startsWith("mitv")) {

        }
        return url;
    }

}
