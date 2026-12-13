package tvx.acceptance;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;
import android.view.KeyEvent;
import java.io.Serializable;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import org.json.JSONArray;
import org.json.JSONObject;

public final class Preview2Acceptance extends Instrumentation {
    private static final String APP = "com.github.tvbox.osc.";
    private final Bundle report = new Bundle();
    private ClassLoader loader;
    private String base;
    private String directory;
    private String only;
    private boolean embedded;
    private Activity active;

    @Override public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        base = arguments == null ? null : arguments.getString("base");
        if (base == null) base = "http://10.0.2.2:8877";
        directory = arguments == null ? null : arguments.getString("directory");
        if (directory == null) directory = "/directory";
        only = arguments == null ? null : arguments.getString("only");
        embedded = arguments != null && "true".equals(arguments.getString("embedded"));
        start();
    }

    @Override public void onStart() {
        try {
            loader = getTargetContext().getClassLoader();
            setup();
            if (embedded) runCase("embedded_source", () -> {
                Class<?> control = loader.loadClass(APP + "server.ControlManager");
                Object instance = control.getMethod("get").invoke(null);
                String local = (String) control.getMethod("getAddress", boolean.class).invoke(instance, true);
                for (String name : new String[]{"index.json", "vod.json", "tv8.json", "warehouse.txt", "live.txt"}) {
                    java.net.HttpURLConnection request = (java.net.HttpURLConnection) new java.net.URL(
                            local + "file/__tvx_builtin__/" + name).openConnection();
                    request.setConnectTimeout(5000);
                    request.setReadTimeout(5000);
                    try {
                        check(request.getResponseCode() == 200, "missing packaged asset " + name);
                        try (java.io.InputStream input = request.getInputStream()) {
                            check(input.read() != -1, "empty packaged asset " + name);
                        }
                    } finally { request.disconnect(); }
                }
            });
            if (embedded) runCase("embedded_live", () -> {
                Class<?> hawk = loader.loadClass("com.orhanobut.hawk.Hawk");
                Class<?> keys = loader.loadClass(APP + "util.HawkConfig");
                Method put = hawk.getMethod("put", String.class, Object.class);
                main(() -> {
                    put.invoke(null, keys.getField("LIVE_CONNECT_TIMEOUT").get(null), 1);
                    put.invoke(null, keys.getField("LIVE_PLAYER_TYPE").get(null), 2);
                    return null;
                });
                Activity live = startActivitySync(intent("LivePlayActivity")
                        .putExtra("groupIndex", 0).putExtra("channelIndex", 0));
                active = live;
                waitUntil(() -> main(() -> {
                    Object channel = read(live, "currentLiveChannelItem");
                    if (channel == null) return false;
                    String name = (String) channel.getClass().getMethod("getChannelName").invoke(channel);
                    Object player = video(live);
                    return "Fixture".equals(name) && player != null
                            && (Boolean) player.getClass().getMethod("isPlaying").invoke(player)
                            && position(live) >= 500;
                }), 90000, "packaged live playlist did not play after VOD startup");
                close(live);
            });
            runCase("discovery", () -> {
                Class<?> fragment = loader.loadClass(APP + "ui.fragment.UserFragment");
                waitUntil(() -> main(() -> {
                    Object adapter = fragment.getField("homeHotVodAdapter").get(null);
                    if (adapter == null) return false;
                    List<?> cards = (List<?>) adapter.getClass().getMethod("getData").invoke(adapter);
                    String first = null, second = null;
                    for (Object card : cards) {
                        String title = (String) card.getClass().getField("name").get(card);
                        String key = (String) card.getClass().getField("sourceKey").get(card);
                        if (key == null || !key.startsWith("tvx@")) continue;
                        if ("TVX Fixture discover".equals(title)) first = key;
                        if ("TVX Fixture discover-extra".equals(title)) second = key;
                    }
                    return first != null && second != null && !first.equals(second);
                }), 90000, "expected recommendation cards from two independent secondary repositories");
                String[] target = main(() -> {
                    Object adapter = fragment.getField("homeHotVodAdapter").get(null);
                    List<?> cards = (List<?>) adapter.getClass().getMethod("getData").invoke(adapter);
                    for (Object card : cards) {
                        String title = (String) card.getClass().getField("name").get(card);
                        String key = (String) card.getClass().getField("sourceKey").get(card);
                        if ("TVX Fixture discover".equals(title) && key != null && key.startsWith("tvx@")) {
                            return new String[]{key, (String) card.getClass().getField("id").get(card)};
                        }
                    }
                    return null;
                });
                check(target != null, "recommendation disappeared");
                Activity detail = startActivitySync(intent("DetailActivity")
                        .putExtra("sourceKey", target[0]).putExtra("id", target[1]));
                active = detail;
                waitUntil(() -> main(() -> {
                    Object info = read(detail, "vodInfo");
                    if (info == null) return false;
                    return target[0].equals(info.getClass().getField("sourceKey").get(info))
                            && target[1].equals(info.getClass().getField("id").get(info));
                }), 30000, "secondary recommendation could not open detail");
                close(detail);
            });
            runCase("line", () -> {
                Activity player = startPlayer("line", "missing.mp4", "fixture.mp4");
                awaitPlaying(player, "same", "line2", 500);
                close(player);
            });
            runCase("site", () -> {
                Activity player = startPlayer("site", "missing.mp4");
                awaitPlaying(player, "local", "line1", 500);
                close(player);
            });
            runCase("repository", () -> {
                Activity player = startPlayer("warehouse", "missing.mp4", "missing2.mp4");
                awaitPlaying(player, ":same", "line1", 500);
                close(player);
            });
            runCase("timeout", () -> {
                Activity player = startPlayer("timeout", "timeout.mp4", "fixture.mp4");
                awaitPlaying(player, "same", "line2", 500);
                close(player);
            });
            runCase("resume_and_pause", () -> {
                Activity player = startPlayer("resume", "fixture.mp4");
                awaitPlaying(player, "same", "line1", 3500);
                long previous = main(() -> position(player));
                main(() -> { video(player).getClass().getMethod("pause").invoke(video(player)); return null; });
                SystemClock.sleep(2500);
                check("same".equals(main(() -> source(player))), "pause changed source");
                main(() -> {
                    Object video = video(player);
                    video.getClass().getMethod("resume").invoke(video);
                    return null;
                });
                main(() -> {
                    Object video = video(player);
                    video.getClass().getMethod("onError", int.class, String.class).invoke(video, 1, "fixture failure");
                    return null;
                });
                // Make a second engine error after the normal same-line retry recovers.
                awaitPlaying(player, "same", "line1", previous - 1000);
                main(() -> {
                    Object video = video(player);
                    video.getClass().getMethod("onError", int.class, String.class).invoke(video, 1, "fixture failure");
                    return null;
                });
                awaitPlaying(player, ":same", "line1", previous - 1000);
                close(player);
            });
            runCase("exit", () -> {
                Activity player = startPlayer("cancel", "timeout.mp4");
                close(player);
                SystemClock.sleep(3000);
                check(!main(() -> source(player)).startsWith("tvx@"), "player changed source after exit");
            });
            runCase("search", () -> search("SearchActivity"));
            runCase("fast_search", () -> search("FastSearchActivity"));
            runCase("local_config", () -> {
                Class<?> config = loader.loadClass(APP + "api.ApiConfig");
                Class<?> callback = loader.loadClass(APP + "api.ApiConfig$LoadConfigCallback");
                java.lang.reflect.Constructor<?> constructor = config.getDeclaredConstructor(String.class);
                constructor.setAccessible(true);
                Object localConfig = main(() -> constructor.newInstance("tvx@local-fixture"));
                Method load = config.getDeclaredMethod("loadVodRepository", String.class, callback);
                load.setAccessible(true);
                Method abandon = config.getDeclaredMethod("abandonVodRepository");
                abandon.setAccessible(true);
                java.io.File file = new java.io.File(android.os.Environment.getExternalStorageDirectory(),
                        "tvx-local-fixture-" + SystemClock.elapsedRealtime() + ".txt");
                try {
                    Class<?> manager = loader.loadClass(APP + "server.ControlManager");
                    String address = main(() -> (String) manager.getMethod("getAddress", boolean.class)
                            .invoke(manager.getMethod("get").invoke(null), true));
                    for (String key : new String[]{"first", "updated", "alias_first", "alias_updated"}) {
                        String body = "\uFEFF// local fixture\n" + new JSONObject().put("sites", new JSONArray()
                                .put(new JSONObject().put("key", key).put("name", key).put("type", 1)
                                        .put("api", base + "/cms/secondary/same"))).toString();
                        try (java.io.FileOutputStream out = new java.io.FileOutputStream(file)) {
                            out.write(body.getBytes("UTF-8"));
                        }
                        java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
                        java.util.concurrent.atomic.AtomicBoolean ok = new java.util.concurrent.atomic.AtomicBoolean();
                        Object listener = java.lang.reflect.Proxy.newProxyInstance(loader, new Class<?>[]{callback},
                                (proxy, method, args) -> {
                                    if ("success".equals(method.getName())) ok.set(true);
                                    if ("success".equals(method.getName()) || "error".equals(method.getName())
                                            || "retry".equals(method.getName())) done.countDown();
                                    return null;
                                });
                        main(() -> {
                            String location = key.startsWith("alias_") ? address + "file/" + file.getName()
                                    : "file://" + file.getAbsolutePath();
                            load.invoke(localConfig, location, listener);
                            return null;
                        });
                        check(done.await(30, java.util.concurrent.TimeUnit.SECONDS) && ok.get(),
                                "local configuration load failed: " + key);
                        main(() -> {
                            List<?> sites = (List<?>) config.getMethod("getSourceBeanList").invoke(localConfig);
                            check(sites.size() == 1, "stale or duplicate local sites");
                            String actual = (String) sites.get(0).getClass().getMethod("getKey").invoke(sites.get(0));
                            check(actual.endsWith(":" + key), "local file update was not read");
                            return null;
                        });
                    }
                    main(() -> {
                        String proxy = (String) config.getMethod("livePlaylistProxy", String.class)
                                .invoke(localConfig, "/sdcard/TVX/live.txt");
                        String encoded = android.net.Uri.parse(proxy).getQueryParameter("ext");
                        String target = new String(android.util.Base64.decode(encoded,
                                android.util.Base64.URL_SAFE | android.util.Base64.NO_WRAP), "UTF-8");
                        check(target.endsWith("/file/TVX/live.txt"), "local live path not resolved");
                        return null;
                    });
                } finally {
                    file.delete();
                    main(() -> { abandon.invoke(localConfig); return null; });
                }
            });
            runCase("crawler_budget", () -> {
                Class<?> repositories = loader.loadClass(APP + "api.VodRepositories");
                Class<?> callbackType = loader.loadClass(APP + "api.VodRepositories$Callback");
                Object registry = main(repositories::newInstance);
                Method replace = repositories.getDeclaredMethod("replace", List.class);
                replace.setAccessible(true);
                Method load = repositories.getMethod("load", String.class, callbackType);
                Method owner = repositories.getDeclaredMethod("owner", String.class);
                owner.setAccessible(true);
                List<String> addresses = new java.util.ArrayList<>();
                addresses.add(base + "/mixed-broken-jar");
                addresses.add(base + "/light-declared-jar");
                for (int i = 0; i < 9; i++) addresses.add(base + "/heavy-" + i);
                List<?> ids = main(() -> {
                    replace.invoke(registry, addresses);
                    return (List<?>) repositories.getMethod("ids").invoke(registry);
                });
                try {
                    for (int i = 0; i < ids.size(); i++) {
                        java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
                        java.util.concurrent.atomic.AtomicReference<List<?>> result =
                                new java.util.concurrent.atomic.AtomicReference<>();
                        Object listener = java.lang.reflect.Proxy.newProxyInstance(loader,
                                new Class<?>[]{callbackType}, (proxy, method, args) -> {
                                    if ("complete".equals(method.getName())) {
                                        result.set((List<?>) args[0]);
                                        done.countDown();
                                    }
                                    return null;
                                });
                        String id = (String) ids.get(i);
                        main(() -> { load.invoke(registry, id, listener); return null; });
                        check(done.await(35, java.util.concurrent.TimeUnit.SECONDS), "crawler budget callback timed out");
                        List<?> sites = result.get();
                        check(sites != null && sites.size() == 1, "lost usable site at budget index " + i);
                        String key = (String) sites.get(0).getClass().getMethod("getKey").invoke(sites.get(0));
                        check(key.endsWith(i <= 1 || i == 10 ? ":http" : ":crawler"), "wrong site retained " + key);
                    }
                    main(() -> {
                        List<?> entries = (List<?>) read(registry, "entries");
                        int heavy = 0;
                        for (Object entry : entries) if ((Boolean) read(entry, "heavy")) heavy++;
                        check(heavy == 8, "unexpected heavy owner count " + heavy);
                        Object failedJarOwner = owner.invoke(registry, ids.get(0) + ":http");
                        check(failedJarOwner != null, "HTTP owner lost after terminal JAR failure");
                        check(failedJarOwner.getClass().getMethod("getSource", String.class)
                                .invoke(failedJarOwner, ids.get(0) + ":crawler") == null, "failed crawler exposed");
                        java.util.concurrent.ThreadPoolExecutor executor =
                                (java.util.concurrent.ThreadPoolExecutor) read(failedJarOwner, "jarExecutor");
                        check(executor.allowsCoreThreadTimeOut(), "idle JAR thread cannot retire");
                        check(owner.invoke(registry, ids.get(2) + ":crawler") != null, "active owner evicted");
                        check(owner.invoke(registry, ids.get(10) + ":http") != null, "mixed HTTP owner lost");
                        return null;
                    });
                } finally {
                    main(() -> { replace.invoke(registry, java.util.Collections.emptyList()); return null; });
                }
            });
            runCase("wide_directory", () -> {
                Class<?> repositories = loader.loadClass(APP + "api.VodRepositories");
                Class<?> callbackType = loader.loadClass(APP + "api.VodRepositories$Callback");
                Object registry = main(repositories::newInstance);
                Class<?> gson = loader.loadClass("com.google.gson.Gson");
                Class<?> jsonObject = loader.loadClass("com.google.gson.JsonObject");
                JSONObject directory = new JSONObject();
                JSONArray urls = new JSONArray();
                for (int i = 0; i < 38; i++) urls.put(new JSONObject().put("url", "wide-" + i));
                urls.put(new JSONObject().put("url", "wide-0"));
                directory.put("urls", urls);
                Object parsed = gson.getMethod("fromJson", String.class, Class.class)
                        .invoke(gson.newInstance(), directory.toString(), jsonObject);
                Method readDirectory = repositories.getDeclaredMethod("readDirectory", String.class, jsonObject);
                readDirectory.setAccessible(true);
                List<?> addresses = (List<?>) readDirectory.invoke(null, base + "/directory", parsed);
                check(addresses.size() == 38, "wide directory truncated or duplicated: " + addresses.size());
                Method replace = repositories.getDeclaredMethod("replace", List.class);
                replace.setAccessible(true);
                Method load = repositories.getMethod("load", String.class, callbackType);
                java.util.concurrent.CountDownLatch loaded = new java.util.concurrent.CountDownLatch(4);
                java.util.concurrent.atomic.AtomicInteger successes = new java.util.concurrent.atomic.AtomicInteger();
                List<?> ids = main(() -> {
                    replace.invoke(registry, addresses);
                    List<?> registered = (List<?>) repositories.getMethod("ids").invoke(registry);
                    check(registered.size() == 38, "registry truncated directory");
                    for (int i = 34; i < 38; i++) {
                        Object callback = java.lang.reflect.Proxy.newProxyInstance(loader, new Class<?>[]{callbackType},
                                (proxy, method, args) -> {
                                    if ("complete".equals(method.getName())) {
                                        if (!((List<?>) args[0]).isEmpty()) successes.incrementAndGet();
                                        loaded.countDown();
                                    }
                                    return null;
                                });
                        load.invoke(registry, registered.get(i), callback);
                    }
                    return registered;
                });
                main(() -> {
                    List<?> entries = (List<?>) read(registry, "entries");
                    int activeLoads = 0;
                    for (Object entry : entries) if (read(entry, "loading") != null) activeLoads++;
                    check(activeLoads <= 2, "too many concurrent repository loads: " + activeLoads);
                    return null;
                });
                check(loaded.await(40, java.util.concurrent.TimeUnit.SECONDS), "queued repositories did not complete");
                check(successes.get() == 4, "late repositories did not load");
                main(() -> {
                    Method owner = repositories.getDeclaredMethod("owner", String.class);
                    owner.setAccessible(true);
                    Object lastOwner = owner.invoke(registry, ids.get(37) + ":wide");
                    check(lastOwner != null, "late source owner lost");
                    Object firstOwner = owner.invoke(registry, ids.get(34) + ":wide");
                    check(firstOwner != null, "previous source owner evicted");
                    replace.invoke(registry, java.util.Collections.emptyList());
                    return null;
                });
            });
            runCase("live_line", () -> {
                main(() -> {
                    Class<?> parser = loader.loadClass(APP + "util.live.TxtSubscribe");
                    java.util.LinkedHashMap<String, java.util.LinkedHashMap<String, java.util.ArrayList<String>>> groups
                            = new java.util.LinkedHashMap<>();
                    String playlist = "\uFEFFFixture,#genre#\n"
                            + "Live fixture," + base + "/missing-live.mp4\n"
                            + "Live fixture," + base + "/missing-live.mp4\n"
                            + "Live fixture," + base + "/fixture.mp4\n"
                            + "Other channel," + base + "/fixture.mp4\n";
                    parser.getMethod("parse", java.util.LinkedHashMap.class, String.class)
                            .invoke(null, groups, playlist);
                    check(groups.get("Fixture").get("Live fixture").size() == 2, "duplicate live URL");
                    Object json = parser.getMethod("live2JsonArray", java.util.LinkedHashMap.class)
                            .invoke(null, groups);
                    Class<?> config = loader.loadClass(APP + "api.ApiConfig");
                    Object instance = config.getMethod("get").invoke(null);
                    config.getMethod("loadLives", loader.loadClass("com.google.gson.JsonArray"))
                            .invoke(instance, json);
                    Class<?> hawk = loader.loadClass("com.orhanobut.hawk.Hawk");
                    Method put = hawk.getMethod("put", String.class, Object.class);
                    Class<?> keys = loader.loadClass(APP + "util.HawkConfig");
                    put.invoke(null, keys.getField("LIVE_CONNECT_TIMEOUT").get(null), 1);
                    put.invoke(null, keys.getField("LIVE_PLAYER_TYPE").get(null), 2);
                    return null;
                });
                Activity live = startActivitySync(intent("LivePlayActivity")
                        .putExtra("groupIndex", 0).putExtra("channelIndex", 0));
                active = live;
                waitUntil(() -> main(() -> {
                    Object channel = read(live, "currentLiveChannelItem");
                    if (channel == null) return false;
                    String name = (String) channel.getClass().getMethod("getChannelName").invoke(channel);
                    int index = (Integer) channel.getClass().getMethod("getSourceIndex").invoke(channel);
                    Object player = video(live);
                    return "Live fixture".equals(name) && index == 1 && player != null
                            && (Boolean) player.getClass().getMethod("isPlaying").invoke(player)
                            && position(live) >= 500;
                }), 90000, "live source did not recover on the same channel");
                close(live);
            });
            runCase("history_owner", () -> {
                Class<?> config = loader.loadClass(APP + "api.ApiConfig");
                Object instance = config.getMethod("get").invoke(null);
                Class<?> repositories = loader.loadClass(APP + "api.VodRepositories");
                Object registry = config.getMethod("repositories").invoke(instance);
                Method replace = repositories.getDeclaredMethod("replace", List.class);
                replace.setAccessible(true);
                String sourceKey = main(() -> {
                    replace.invoke(registry, java.util.Collections.singletonList(base + "/secondary"));
                    List<?> ids = (List<?>) repositories.getMethod("ids").invoke(registry);
                    String key = ids.get(0) + ":same";
                    check(config.getMethod("getSource", String.class).invoke(instance, key) == null,
                            "test did not start with an unloaded repository");
                    return key;
                });
                Activity detail = startActivitySync(intent("DetailActivity")
                        .putExtra("sourceKey", sourceKey).putExtra("id", "discover"));
                active = detail;
                waitUntil(() -> main(() -> {
                    Object info = read(detail, "vodInfo");
                    return info != null && sourceKey.equals(info.getClass().getField("sourceKey").get(info))
                            && "discover".equals(info.getClass().getField("id").get(info));
                }), 60000, "history detail did not restore registered source owner");
                close(detail);
            });
            runCase("loader_lifecycle", () -> {
                Class<?> loaderType = loader.loadClass("com.github.catvod.crawler.JarLoader");
                Class<?> spiderType = loader.loadClass("com.github.catvod.crawler.Spider");
                Class<?> epochType = loader.loadClass(APP + "util.LatestRequest");
                Object owner = loaderType.getConstructor(String.class).newInstance("tvx@fixture");
                Object epoch = read(owner, "lifecycle");
                Method current = epochType.getMethod("current");
                Method publishLoaded = loaderType.getDeclaredMethod("publishLoaded", long.class, String.class,
                        dalvik.system.DexClassLoader.class, Method.class);
                Method publishSpider = loaderType.getDeclaredMethod("publishSpider", long.class, String.class, spiderType);
                publishLoaded.setAccessible(true);
                publishSpider.setAccessible(true);
                dalvik.system.DexClassLoader dex = new dalvik.system.DexClassLoader(
                        getTargetContext().getApplicationInfo().sourceDir,
                        getTargetContext().getCodeCacheDir().getAbsolutePath(), null, loader);
                Object spider = loader.loadClass("com.github.catvod.crawler.SpiderNull").newInstance();
                long first = (Long) current.invoke(epoch);
                check((Boolean) publishLoaded.invoke(owner, first, "fixture", dex, null), "initial JAR publication failed");
                check((Boolean) publishSpider.invoke(owner, first, "fixture", spider), "initial spider publication failed");
                loaderType.getMethod("clear").invoke(owner);
                check(!(Boolean) publishLoaded.invoke(owner, first, "stale", dex, null), "retired JAR republished");
                check(!(Boolean) publishSpider.invoke(owner, first, "stale", spider), "retired spider republished");
                check(((java.util.Map<?, ?>) read(owner, "classLoaders")).isEmpty(), "stale JAR map entry");
                check(((java.util.Map<?, ?>) read(owner, "spiders")).isEmpty(), "stale spider map entry");
                long next = (Long) current.invoke(epoch);
                check((Boolean) publishLoaded.invoke(owner, next, "next", dex, null), "clear prevented valid new generation");
                loaderType.getMethod("close").invoke(owner);
                long closed = (Long) current.invoke(epoch);
                check(!(Boolean) publishLoaded.invoke(owner, closed, "closed", dex, null), "closed loader republished JAR");
                check(!(Boolean) publishSpider.invoke(owner, closed, "closed", spider), "closed loader republished spider");
                check(((java.util.Map<?, ?>) read(owner, "classLoaders")).isEmpty(), "closed loader retained JAR");
            });
            runCase("real_crawler", () -> {
                Class<?> registryType = loader.loadClass(APP + "api.VodRepositories");
                Class<?> callbackType = loader.loadClass(APP + "api.VodRepositories$Callback");
                Class<?> sourceType = loader.loadClass(APP + "bean.SourceBean");
                Class<?> spiderType = loader.loadClass("com.github.catvod.crawler.Spider");
                Class<?> configType = loader.loadClass(APP + "api.ApiConfig");
                Object root = configType.getMethod("get").invoke(null);
                Object registry = configType.getMethod("repositories").invoke(root);
                Method replace = registryType.getDeclaredMethod("replace", List.class);
                Method owner = registryType.getDeclaredMethod("owner", String.class);
                replace.setAccessible(true);
                owner.setAccessible(true);
                Method load = registryType.getMethod("load", String.class, callbackType);
                Method getCsp = configType.getMethod("getCSP", sourceType);
                Object previous = null;
                Object previousOwner = null;
                Object previousSite = null;
                try {
                    for (int cycle = 0; cycle < 2; cycle++) {
                        String id = main(() -> {
                            replace.invoke(registry, java.util.Collections.singletonList(base + "/crawler-fixture"));
                            return (String) ((List<?>) registryType.getMethod("ids").invoke(registry)).get(0);
                        });
                        java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
                        java.util.concurrent.atomic.AtomicReference<List<?>> sites =
                                new java.util.concurrent.atomic.AtomicReference<>();
                        Object callback = java.lang.reflect.Proxy.newProxyInstance(loader,
                                new Class<?>[]{callbackType}, (proxy, method, args) -> {
                                    if ("complete".equals(method.getName())) {
                                        sites.set((List<?>) args[0]); done.countDown();
                                    }
                                    return null;
                                });
                        main(() -> { load.invoke(registry, id, callback); return null; });
                        check(done.await(40, java.util.concurrent.TimeUnit.SECONDS), "real JAR load timeout");
                        check(sites.get() != null && sites.get().size() == 1, "real JAR site not loaded");
                        Object site = sites.get().get(0);
                        Object config = main(() -> owner.invoke(registry, id + ":crawler"));
                        check(config != null, "real JAR owner missing");
                        Object crawler = getCsp.invoke(config, site);
                        check("com.github.catvod.spider.Fixture".equals(crawler.getClass().getName()),
                                "real JAR returned a placeholder spider");
                        check(crawler == getCsp.invoke(config, site), "crawler instance not reused");
                        check(crawler != previous, "retired crawler instance reused");
                        if (previousOwner != null) {
                            Object closed = getCsp.invoke(previousOwner, previousSite);
                            check("com.github.catvod.crawler.SpiderNull".equals(closed.getClass().getName()),
                                    "retired owner still creates spiders");
                            final Object retiredCrawler = previous;
                            waitUntil(() -> retiredCrawler.getClass().getField("cancelled").getInt(retiredCrawler) == 1
                                            && retiredCrawler.getClass().getField("destroyed").getInt(retiredCrawler) == 1,
                                    10000, "retired JAR crawler did not receive cancel and destroy");
                            Object stale = getCsp.invoke(root, previousSite);
                            check("com.github.catvod.crawler.SpiderNull".equals(stale.getClass().getName()),
                                    "retired site incorrectly routed to new owner");
                        }
                        String search = (String) spiderType.getMethod("searchContent", String.class, boolean.class)
                                .invoke(crawler, "TVX Fixture crawler", false);
                        check("crawler".equals(new JSONObject(search).getJSONArray("list").getJSONObject(0)
                                .getString("vod_id")), "crawler search failed");
                        String detail = (String) spiderType.getMethod("detailContent", List.class)
                                .invoke(crawler, java.util.Collections.singletonList("crawler"));
                        check(new JSONObject(detail).getJSONArray("list").getJSONObject(0)
                                .getString("vod_play_url").contains("fixture.mp4"), "crawler detail failed");
                        String player = (String) spiderType.getMethod("playerContent", String.class, String.class, List.class)
                                .invoke(crawler, "line1", base + "/fixture.mp4", java.util.Collections.emptyList());
                        check((base + "/fixture.mp4").equals(new JSONObject(player).getString("url")),
                                "crawler player URL failed");
                        java.util.HashMap<String, String> params = new java.util.HashMap<>();
                        params.put("siteKey", id + ":crawler");
                        Object[] proxy = (Object[]) configType.getMethod("proxyLocal", java.util.Map.class)
                                .invoke(config, params);
                        check(proxy != null && Integer.valueOf(200).equals(proxy[0]), "crawler proxy failed");
                        if (cycle == 1) {
                            Activity playerActivity = startPlayerForSource(id + ":crawler", "crawler", "fixture.mp4");
                            awaitPlaying(playerActivity, id + ":crawler", "line1", 1500);
                            close(playerActivity);
                        }
                        previous = crawler;
                        previousOwner = config;
                        previousSite = site;
                    }
                } finally {
                    main(() -> { replace.invoke(registry, java.util.Collections.emptyList()); return null; });
                }
                if (previousSite != null) {
                    final Object retiredCrawler = previous;
                    waitUntil(() -> retiredCrawler.getClass().getField("cancelled").getInt(retiredCrawler) == 1
                                    && retiredCrawler.getClass().getField("destroyed").getInt(retiredCrawler) == 1,
                            10000, "last JAR crawler did not receive cancel and destroy");
                    Object stale = getCsp.invoke(root, previousSite);
                    check("com.github.catvod.crawler.SpiderNull".equals(stale.getClass().getName()),
                            "unregistered site routed to primary");
                    java.util.HashMap<String, String> params = new java.util.HashMap<>();
                    params.put("siteKey", (String) sourceType.getMethod("getKey").invoke(previousSite));
                    params.put("do", "jar");
                    check(configType.getMethod("proxyLocal", java.util.Map.class).invoke(root, params) == null,
                            "unregistered secondary proxy routed to primary");
                }
            });
            boolean passed = !report.containsKey("failed");
            finish(passed ? Activity.RESULT_OK : Activity.RESULT_CANCELED, report);
        } catch (Throwable error) {
            record("setup", error);
            finish(Activity.RESULT_CANCELED, report);
        }
    }

    private void setup() throws Exception {
        Class<?> hawk = loader.loadClass("com.orhanobut.hawk.Hawk");
        Method put = hawk.getMethod("put", String.class, Object.class);
        main(() -> {
            if (embedded) {
                Method get = hawk.getMethod("get", String.class, Object.class);
                check("clan://localhost/__tvx_builtin__/index.json".equals(get.invoke(null, "api_url", "")),
                        "embedded VOD was not initialized before home");
                Class<?> keys = loader.loadClass(APP + "util.HawkConfig");
                check("clan://localhost/__tvx_builtin__/live.txt".equals(
                        get.invoke(null, keys.getField("LIVE_URL").get(null), "")),
                        "embedded live was not initialized before home");
            } else put.invoke(null, "api_url", base + directory);
            put.invoke(null, "video_purify", false);
            put.invoke(null, "fast_search_mode", false);
            put.invoke(null, "home_rec", 1);
            put.invoke(null, "play_type", 2);
            return null;
        });
        startActivitySync(intent("HomeActivity"));
        Class<?> config = loader.loadClass(APP + "api.ApiConfig");
        Object instance = config.getMethod("get").invoke(null);
        waitUntil(() -> main(() -> config.getMethod("getSource", String.class).invoke(instance, "same") != null),
                90000, "directory did not skip empty primary and load a valid source");
        main(() -> {
            List<?> sites = (List<?>) config.getMethod("getSourceBeanList").invoke(instance);
            check(sites.size() == 3, "unexpected primary site count after empty candidate");
            return null;
        });
        report.putString("setup", "PASS api=" + android.os.Build.VERSION.SDK_INT
                + " abi=" + android.os.Build.CPU_ABI);
    }

    private void search(String screen) throws Exception {
        Intent intent = intent(screen).putExtra("title", "TVX Fixture aggregate");
        Activity search = startActivitySync(intent);
        active = search;
        waitUntil(() -> main(() -> {
            Object session = read(search, "searchSession");
            return !(Boolean) session.getClass().getMethod("isSearching").invoke(session);
        }), 75000, "search did not finish");
        main(() -> {
            Object adapter = read(search, "searchAdapter");
            List<?> cards = (List<?>) adapter.getClass().getMethod("getData").invoke(adapter);
            check(cards.size() == 2, "expected two editions distinguished by year, got " + cards.size());
            Object groups = read(search, "searchGroups");
            int alternatives = 0;
            for (Object item : cards) {
                List<?> others = (List<?>) groups.getClass().getMethod("alternatives", Object.class, int.class).invoke(groups, item, 32);
                alternatives += others.size();
            }
            check(alternatives == 2, "expected two retained sources, got " + alternatives);
            return null;
        });
        close(search);
    }

    private Activity startPlayer(String title, String... media) throws Exception {
        return startPlayerForSource("same", title, media);
    }

    private Activity startPlayerForSource(String sourceKey, String title, String... media) throws Exception {
        JSONObject vod = new JSONObject();
        vod.put("id", title);
        vod.put("name", "TVX Fixture " + title);
        vod.put("type", "电视剧");
        vod.put("year", 2026);
        vod.put("actor", "Fixture Cast");
        vod.put("director", "Fixture Director");
        vod.put("area", "测试");
        vod.put("lang", "测试");
        vod.put("sourceKey", sourceKey);
        vod.put("playFlag", "line1");
        vod.put("playGroupCount", 20);
        JSONObject series = new JSONObject();
        JSONArray flags = new JSONArray();
        for (int i = 0; i < media.length; i++) {
            String flag = "line" + (i + 1);
            flags.put(new JSONObject().put("name", flag));
            series.put(flag, new JSONArray().put(new JSONObject().put("name", "第1集").put("url", base + "/" + media[i])));
        }
        vod.put("seriesFlags", flags);
        vod.put("seriesMap", series);
        Class<?> info = loader.loadClass(APP + "bean.VodInfo");
        Class<?> gson = loader.loadClass("com.google.gson.Gson");
        Serializable input = (Serializable) gson.getMethod("fromJson", String.class, Class.class)
                .invoke(gson.newInstance(), vod.toString(), info);
        Intent launch = intent("PlayActivity").putExtra("sourceKey", sourceKey).putExtra("VodInfo", input);
        active = startActivitySync(launch);
        return active;
    }

    private Intent intent(String activity) {
        return new Intent().setClassName(getTargetContext(), APP + "ui.activity." + activity)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    }

    private void awaitPlaying(Activity player, String site, String flag, long minimum) throws Exception {
        waitUntil(() -> main(() -> {
            String source = source(player);
            Object info = read(player, "mVodInfo");
            String line = (String) info.getClass().getField("playFlag").get(info);
            boolean correct = site.startsWith(":") ? source.startsWith("tvx@") && source.endsWith(site) : site.equals(source);
            Object view = video(player);
            return correct && flag.equals(line) && view != null
                    && (Boolean) view.getClass().getMethod("isPlaying").invoke(view) && position(player) >= minimum;
        }), 125000, "playback did not progress on " + site + "/" + flag + " above " + minimum);
        Log.i("TVXPreview2", "Rendering progress: " + site + "/" + flag + " position=" + main(() -> position(player)));
    }

    private String source(Activity player) throws Exception { return (String) read(player, "sourceKey"); }
    private Object video(Activity player) throws Exception { return read(player, "mVideoView"); }
    private long position(Activity player) throws Exception {
        Object video = video(player);
        return video == null ? 0L : ((Number) video.getClass().getMethod("getCurrentPosition").invoke(video)).longValue();
    }

    private void close(Activity activity) throws Exception {
        for (int i = 0; i < 3 && !main(activity::isFinishing); i++) {
            sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);
            SystemClock.sleep(400);
        }
        waitUntil(() -> main(activity::isFinishing), 5000, "Back did not finish " + activity.getLocalClassName());
        active = null;
    }

    private Object read(Object object, String name) throws Exception {
        Field field = object.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(object);
    }

    private <T> T main(Callable<T> action) throws Exception {
        FutureTask<T> task = new FutureTask<>(action);
        runOnMainSync(task);
        return task.get();
    }

    private static void waitUntil(Callable<Boolean> condition, long time, String failure) throws Exception {
        long stop = SystemClock.elapsedRealtime() + time;
        do {
            if (condition.call()) return;
            SystemClock.sleep(350);
        } while (SystemClock.elapsedRealtime() < stop);
        throw new AssertionError(failure);
    }

    private interface Case { void run() throws Exception; }
    private void runCase(String name, Case test) {
        if (only != null && !only.equals(name)) return;
        try {
            test.run();
            report.putString(name, "PASS");
            Log.i("TVXPreview2", name + " PASS");
        } catch (Throwable ex) {
            record(name, ex);
            if (active != null) {
                final Activity unfinished = active;
                runOnMainSync(unfinished::finish);
                active = null;
            }
        }
    }

    private void record(String name, Throwable error) {
        report.putString(name, "FAIL " + error);
        report.putBoolean("failed", true);
        Log.e("TVXPreview2", name, error);
    }

    private static void check(boolean condition, String detail) {
        if (!condition) throw new AssertionError(detail);
    }
}
