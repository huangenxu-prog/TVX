package com.github.tvbox.osc.util;

import com.github.tvbox.osc.api.ApiConfig;
import com.github.tvbox.osc.bean.AbsXml;
import com.github.tvbox.osc.bean.SourceBean;
import com.github.tvbox.osc.viewmodel.SourceViewModel;
import com.lzy.okgo.OkGo;

import java.util.ArrayDeque;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Shares the same bounded search across both existing TV search screens. */
public final class VodSearchSession {
    public interface Listener {
        void site(SourceBean site);
        void result(AbsXml data);
        void complete();
    }

    private final SourceViewModel sources;
    private volatile Request current;

    private static final class Request {
        final Queue<SourceBean> pending = new ArrayDeque<>();
        final ExecutorService workers = Executors.newFixedThreadPool(5);
        final String title;
        final Listener listener;
        boolean loadingRepositories;
        final java.util.Set<String> visitedRepositories = new java.util.HashSet<>();
        int running;

        Request(String title, Listener listener) {
            this.title = title;
            this.listener = listener;
        }
    }

    public VodSearchSession(SourceViewModel sources) { this.sources = sources; }

    public boolean isSearching() { return current != null; }

    public void cancel() {
        Request request = current;
        current = null;
        if (request == null) return;
        OkGo.getInstance().cancelTag(request);
        request.workers.shutdownNow();
    }

    public void start(String title, List<SourceBean> primary, boolean acrossRepositories, Listener listener) {
        cancel();
        Request request = new Request(title, listener);
        current = request;
        List<String> repositories = acrossRepositories ? ApiConfig.get().repositories().ids()
                : java.util.Collections.emptyList();
        request.loadingRepositories = !repositories.isEmpty();
        enqueue(request, primary);
        if (request.loadingRepositories) loadRepository(request);
    }

    private void loadRepository(Request request) {
        if (request != current) return;
        for (String id : ApiConfig.get().repositories().ids()) {
            if (!request.visitedRepositories.add(id)) continue;
            ApiConfig.get().repositories().load(id, sites -> {
                if (request != current) return;
                enqueue(request, sites);
                loadRepository(request);
            });
            return;
        }
        request.loadingRepositories = false;
        dispatch(request);
    }

    private void enqueue(Request request, List<SourceBean> sites) {
        for (SourceBean site : sites) {
            if (site != null && site.isSearchable()) {
                request.listener.site(site);
                request.pending.add(site);
            }
        }
        dispatch(request);
    }

    private void dispatch(Request request) {
        while (request == current && request.running < 5 && !request.pending.isEmpty()) {
            SourceBean site = request.pending.remove();
            request.running++;
            request.workers.execute(() -> {
                if (request != current) return;
                try {
                    sources.searchVod(site, request.title, false, request, result -> complete(request, result));
                } catch (RuntimeException error) {
                    com.github.tvbox.osc.base.App.post(() -> complete(request, null));
                }
            });
        }
        if (request == current && request.running == 0 && !request.loadingRepositories) {
            cancel();
            request.listener.complete();
        }
    }

    private void complete(Request request, AbsXml result) {
        if (request != current) return;
        request.running--;
        request.listener.result(result);
        dispatch(request);
    }
}
