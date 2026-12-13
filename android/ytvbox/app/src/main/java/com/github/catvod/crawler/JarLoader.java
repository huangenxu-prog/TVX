
package com.github.catvod.crawler;

import android.content.Context;
import android.util.Log;


import com.github.catvod.net.Net;
import com.github.catvod.utils.Local;
import com.github.tvbox.osc.base.App;
import com.github.tvbox.osc.util.FileUtils;
import com.github.tvbox.osc.util.MD5;
import com.github.tvbox.osc.util.LatestRequest;
import com.lzy.okgo.OkGo;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import dalvik.system.DexClassLoader;
import okhttp3.Response;

public class JarLoader {
    private final ConcurrentHashMap<String, DexClassLoader> classLoaders = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Method> proxyMethods = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Spider> spiders = new ConcurrentHashMap<>();
    private final String namespace;
    private final ConcurrentHashMap<String, String> siteJarKeys = new ConcurrentHashMap<>();
    private volatile String recentJarKey = "";
    private final LatestRequest lifecycle = new LatestRequest();
    private volatile boolean closed;
    // Plugin cleanup can perform I/O. Never run it on the TV UI thread, and
    // bound the number of workers and queued tasks even for defective plugins.
    private static final java.util.concurrent.ThreadPoolExecutor cleanupExecutor =
            new java.util.concurrent.ThreadPoolExecutor(2, 2, 30L,
                    java.util.concurrent.TimeUnit.SECONDS,
                    new java.util.concurrent.ArrayBlockingQueue<Runnable>(64));
    static { cleanupExecutor.allowCoreThreadTimeOut(true); }

    public JarLoader() { this(""); }

    public JarLoader(String namespace) { this.namespace = namespace; }

    /**
     * 不要在主线程调用我
     *
     * @param cache
     */
    public boolean load(String cache) {
        long generation = lifecycle.current();
        if (closed || !lifecycle.commit(generation, () -> recentJarKey = "main")) return false;
        return loadClassLoader(cache, "main", generation);
    }

    public void clear() {
        synchronized (lifecycle) {
            lifecycle.invalidate();
            spiders.clear();
            proxyMethods.clear();
            siteJarKeys.clear();
            classLoaders.clear();
            recentJarKey = "";
        }
    }

    /** Permanently retire a discarded secondary repository's JAR loader. */
    public void close() {
        final java.util.List<Spider> released;
        synchronized (lifecycle) {
            if (closed) return;
            closed = true;
            released = new java.util.ArrayList<>(spiders.values());
            clear();
        }
        if (released.isEmpty()) return;
        try {
            cleanupExecutor.execute(() -> {
                for (Spider spider : released) {
                    try { spider.cancelByTag(); }
                    catch (Throwable error) { Log.w("JarLoader", "Crawler cancellation failed", error); }
                    try { spider.destroy(); }
                    catch (Throwable error) { Log.w("JarLoader", "Crawler cleanup failed", error); }
                }
            });
        } catch (java.util.concurrent.RejectedExecutionException exhausted) {
            Log.w("JarLoader", "Crawler cleanup queue full; owner references already cleared");
        }
    }

    private boolean current(long generation) {
        return !closed && lifecycle.isCurrent(generation);
    }

    private boolean publishLoaded(long generation, String key, DexClassLoader loader, Method proxy) {
        if (closed) return false;
        return lifecycle.commit(generation, () -> {
            classLoaders.put(key, loader);
            if (proxy != null) proxyMethods.put(key, proxy);
            else proxyMethods.remove(key);
        });
    }

    private boolean publishSpider(long generation, String key, Spider spider) {
        return !closed && lifecycle.commit(generation, () -> spiders.put(key, spider));
    }

    private boolean loadClassLoader(String jar, String key, long generation) {
        if (!current(generation) || Thread.currentThread().isInterrupted()) return false;
        if (classLoaders.containsKey(key)){
            Log.i("JarLoader", "echo-loadClassLoader jar缓存: " + key);
            return true;
        }
        boolean success = false;
        try {
            File cacheDir = new File(App.getInstance().getCacheDir().getAbsolutePath() + "/catvod_csp");
            if (!cacheDir.exists())
                cacheDir.mkdirs();
            final DexClassLoader classLoader = new DexClassLoader(jar, cacheDir.getAbsolutePath(), null, App.getInstance().getClassLoader());
            int count = 0;
            Method proxyMethod = null;
            do {
                if (!current(generation) || Thread.currentThread().isInterrupted()) return false;
                try {
                    final Class<?> classInit = classLoader.loadClass("com.github.catvod.spider.Init");
                    if (classInit != null) {
                        final Method initMethod = classInit.getMethod("init", Context.class);
                        // 在子线程中调用 init 方法，避免网络请求在主线程中执行
                        Thread initThread = new Thread(new Runnable() {
                            @Override
                            public void run() {
                                try {
                                    initMethod.invoke(null, App.getInstance());
                                } catch (Exception e) {
                                    e.printStackTrace();
                                }
                            }
                        });
                        initThread.start();
                        // Init 可能做网络初始化 (下载域名配置等), 最多等 90s;
                        // 超时则让启动流程继续, Init 在后台自行完成或失败
                        try {
                            initThread.join(90_000);
                        } catch (InterruptedException interrupted) {
                            initThread.interrupt();
                            Thread.currentThread().interrupt();
                            return false;
                        }
                        if (!current(generation)) {
                            initThread.interrupt();
                            return false;
                        }
                        if (initThread.isAlive()) {
                            System.err.println("YJar Init.invoke timeout 90s, proceed without it");
                        }
                        Log.i("JarLoader", "echo-自定义爬虫代码加载成功!");
                        success = true;
                        try {
                            Class<?> proxy = classLoader.loadClass("com.github.catvod.spider.Proxy");
                            proxyMethod = proxy.getMethod("proxy", Map.class);
                        } catch (Throwable th) {
                            // 可以记录错误日志
                            th.printStackTrace();
                        }
                        break;
                    }
                    Thread.sleep(200);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return false;
                } catch (Throwable th) {
                    th.printStackTrace();
                }
                count++;
            } while (count < 2);

            if (success) return publishLoaded(generation, key, classLoader, proxyMethod);
        } catch (Throwable th) {
            th.printStackTrace();
        }
        return false;
    }

    private DexClassLoader loadJarInternal(String jar, String md5, String key, long generation) {
        if (!current(generation) || Thread.currentThread().isInterrupted()) return null;
        if (classLoaders.containsKey(key)){
            Log.i("JarLoader", "echo-loadJarInternal jar缓存: " + key);
            return classLoaders.get(key);
        }
        File cache = new File(App.getInstance().getFilesDir().getAbsolutePath() + "/csp/" + key + ".jar");
        if (!md5.isEmpty()) {
            if (cache.exists() && MD5.getFileMd5(cache).equalsIgnoreCase(md5)) {
                if(loadClassLoader(cache.getAbsolutePath(), key, generation)){
                    return classLoaders.get(key);
                }else {
                    return null;
                }
            }
        }else {
            if (cache.exists() && !FileUtils.isWeekAgo(cache)) {
                if(loadClassLoader(cache.getAbsolutePath(), key, generation)){
                    return classLoaders.get(key);
                }
            }
        }
        try {
            File dir = cache.getParentFile();
            if (dir == null || (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory())) return null;
            File download = File.createTempFile(key, ".tmp", dir);
            try (Response response = OkGo.<File>get(jar).execute()) {
                if (!response.isSuccessful() || response.body() == null) return null;
                try (InputStream is = response.body().byteStream();
                     OutputStream os = new FileOutputStream(download)) {
                    byte[] buffer = new byte[2048];
                    int length;
                    while ((length = is.read(buffer)) > 0) os.write(buffer, 0, length);
                }
                if (!current(generation) || Thread.currentThread().isInterrupted()
                        || (!md5.isEmpty() && !MD5.getFileMd5(download).equalsIgnoreCase(md5))
                        || !download.renameTo(cache)) return null;
            } finally {
                download.delete();
            }
            loadClassLoader(cache.getAbsolutePath(), key, generation);
            return classLoaders.get(key);
        } catch (Throwable e) {
            e.printStackTrace();
        }
        return null;
    }

    public Spider getSpider(String key, String cls, String ext, String jar) {
        long generation = lifecycle.current();
        if (!current(generation)) return new SpiderNull();
        Spider cached = spiders.get(key);
        if (cached != null && current(generation)) {
            Log.i("JarLoader", "echo-getSpider spider缓存: " + key);
            return cached;
        }
        String clsKey = cls.replace("csp_", "");
        String jarUrl = "";
        String jarMd5 = "";
        String jarKey;
        if (jar.isEmpty()) {
            jarKey = "main";
        } else {
            String[] urls = jar.split(";md5;");
            jarUrl = urls[0];
            jarKey = MD5.string2MD5(jarUrl + namespace);
            jarMd5 = urls.length > 1 ? urls[1].trim() : "";
        }
        if (!current(generation) || !lifecycle.commit(generation, () -> {
            recentJarKey = jarKey;
            siteJarKeys.put(key, jarKey);
        })) return new SpiderNull();
        DexClassLoader classLoader = jarKey.equals("main") ? classLoaders.get("main")
                : loadJarInternal(jarUrl, jarMd5, jarKey, generation);
        if (classLoader == null || !current(generation)) return new SpiderNull();
        try {
            Log.i("JarLoader", "echo-getSpider 加载spider: " + key);
            Spider sp = (Spider) classLoader.loadClass("com.github.catvod.spider." + clsKey).newInstance();
            // Modern csp_* spiders expect these host objects to be populated
            // before init/createProxyUrl is called.
            sp.siteKey = key;
            sp.net = new Net();
            sp.local = new Local(key);
            sp.init(App.getInstance(), ext);
            if (publishSpider(generation, key, sp)) return sp;
            // Init finished after its owner was discarded. Never publish this stale instance.
            try { sp.cancelByTag(); sp.destroy(); } catch (Throwable ignored) { }
            return new SpiderNull();
        } catch (Throwable th) {
            th.printStackTrace();
        }
        return new SpiderNull();
    }

    public JSONObject jsonExt(String key, LinkedHashMap<String, String> jxs, String url) {
        try {
            DexClassLoader classLoader = classLoaders.get("main");
            String clsKey = "Json" + key;
            String hotClass = "com.github.catvod.parser." + clsKey;
            assert classLoader != null;
            Class<?> jsonParserCls = classLoader.loadClass(hotClass);
            Method mth = jsonParserCls.getMethod("parse", LinkedHashMap.class, String.class);
            return (JSONObject) mth.invoke(null, jxs, url);
        } catch (Throwable th) {
            th.printStackTrace();
        }
        return null;
    }

    public JSONObject jsonExtMix(String flag, String key, String name, LinkedHashMap<String, HashMap<String, String>> jxs, String url) {
        try {
            DexClassLoader classLoader = classLoaders.get("main");
            String clsKey = "Mix" + key;
            String hotClass = "com.github.catvod.parser." + clsKey;
            assert classLoader != null;
            Class<?> jsonParserCls = classLoader.loadClass(hotClass);
            Method mth = jsonParserCls.getMethod("parse", LinkedHashMap.class, String.class, String.class, String.class);
            return (JSONObject) mth.invoke(null, jxs, name, flag, url);
        } catch (Throwable th) {
            th.printStackTrace();
        }
        return null;
    }

    public Object[] proxyInvoke(Map<String,String> params) {
        try {
            String key = params.get("siteKey");
            String jar = key == null || key.isEmpty() ? recentJarKey : siteJarKeys.get(key);
            Method proxyFun = jar == null ? null : proxyMethods.get(jar);
            if (proxyFun != null) {
                return (Object[]) proxyFun.invoke(null, params);
            }
        } catch (Throwable th) {
            th.printStackTrace();
        }
        return null;
    }
}
