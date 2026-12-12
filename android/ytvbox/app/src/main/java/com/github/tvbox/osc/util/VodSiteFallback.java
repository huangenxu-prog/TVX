package com.github.tvbox.osc.util;

import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import androidx.lifecycle.Observer;
import com.github.tvbox.osc.api.ApiConfig;
import com.github.tvbox.osc.bean.*;
import com.github.tvbox.osc.viewmodel.SourceViewModel;
import java.util.*;

/** Tries the original repository before opening the configured alternatives. */
public final class VodSiteFallback {
    public interface Callback {
        void selected(VodInfo previous, VodInfo next);
        void exhausted(VodInfo original);
    }
    public static final class Change {
        public final String previousSite, previousId;
        public final VodInfo next;
        public Change(VodInfo previous,VodInfo next) {
            previousSite=previous.sourceKey; previousId=previous.id; this.next=next;
        }
        public boolean appliesTo(VodInfo info) {
            return info!=null && Objects.equals(previousSite,info.sourceKey) && Objects.equals(previousId,info.id);
        }
    }
    private final Handler handler=new Handler(Looper.getMainLooper());
    private final SourceViewModel vm;
    private final List<Movie.Video> candidates=new ArrayList<>();
    private final Set<String> tried=new HashSet<>();
    private final Set<String> searched=new HashSet<>();
    private final LatestRequest repositoryRequest = new LatestRequest();
    private final List<String> repositoryOrder = new ArrayList<>();
    private List<SourceBean> sites;
    private int repositoryIndex;
    private int siteAttempts;
    private int siteSearches;
    private String activeRepository;
    private String searchingSite;
    private VodInfo original;
    private final Observer<AbsXml> observer=this::onDetail;
    private final Runnable timeout;
    private VodInfo from;
    private SiteMatch.Work identity;
    private String episode;
    private Movie.Video waiting;
    private Callback callback;
    private boolean attached;
    public VodSiteFallback(SourceViewModel vm) { this.vm=vm; timeout=()->{ if (pending()) { this.vm.cancelDetail(); this.vm.cancelCandidateSearch(); searchingSite=null; advance(); } }; }
    private static SiteMatch.Work work(VodInfo v) {
        return new SiteMatch.Work(v.name,v.year,v.type,v.actor,v.director,v.area,v.lang);
    }
    private static SiteMatch.Work work(Movie.Video v) {
        return new SiteMatch.Work(v.name,v.year,v.type,v.actor,v.director,v.area,v.lang);
    }
    private static List<String> labels(List<VodInfo.VodSeries> line) {
        List<String> result=new ArrayList<>();
        if(line!=null) for(VodInfo.VodSeries s:line) result.add(s==null?null:s.name);
        return result;
    }
    public boolean pending() { return callback!=null; }
    public void configure(Bundle bundle,VodInfo initial) {
        reset(); candidates.clear(); identity=initial==null?null:work(initial);
        if(initial==null) return;
        Movie.Video first=new Movie.Video();
        first.sourceKey=initial.sourceKey; first.id=initial.id; first.name=initial.name;
        candidates.add(first);
        Object refs=bundle.getSerializable("tvxSearchAlternatives");
        if(refs instanceof List<?>) for(Object item:(List<?>)refs)
            if(item instanceof Movie.Video && candidates.size()<33) candidates.add((Movie.Video)item);
        if(!attached) { vm.detailResult.observeForever(observer); attached=true; }
    }
    public void cancel() {
        handler.removeCallbacks(timeout);
        repositoryRequest.invalidate();
        if(pending()) { vm.cancelDetail(); vm.cancelCandidateSearch(); }
        callback=null; waiting=null; from=null; searchingSite=null;
    }
    public void reset() {
        cancel();
        tried.clear();
        searched.clear();
        repositoryOrder.clear();
        sites = null;
        episode = null;
        original = null;
    }
    public void close() {
        cancel();
        if(attached) { vm.detailResult.removeObserver(observer); attached=false; }
    }
    public boolean start(VodInfo current,Callback cb) {
        if(pending()) return true;
        if(current==null || current.seriesMap==null || identity==null) return false;
        String key=SiteMatch.episodeKey(work(current),labels(current.seriesMap.get(current.playFlag)),current.getplayIndex());
        if(key==null || !SiteMatch.sameWork(identity,work(current))) return false;
        ApiConfig config = ApiConfig.get();
        if (!key.equals(episode)) {
            reset();
            episode = key;
            original = (VodInfo) current.clone();
            activeRepository = config.repositoryOf(current.sourceKey);
            repositoryOrder.add(activeRepository);
            if (!activeRepository.isEmpty()) repositoryOrder.add("");
            for (String id : config.repositories().ids()) {
                if (!repositoryOrder.contains(id)) repositoryOrder.add(id);
            }
            repositoryIndex = 0;
            siteAttempts = 0;
            siteSearches = 0;
            sites = config.forSource(current.sourceKey).getSourceBeanList();
        }
        if (tried.add(current.sourceKey)) siteAttempts++;
        from = current;
        callback = cb;
        if (requestNext()) return true;
        VodInfo restore = original;
        cancel();
        if (restore == null || (Objects.equals(restore.sourceKey, current.sourceKey)
                && Objects.equals(restore.id, current.id))) return false;
        handler.post(() -> cb.exhausted(restore));
        return true;
    }

    private boolean requestNext() {
        if (sites != null && siteAttempts < 4 && requestSite()) return true;
        // Loading a nested directory may have exposed new child repositories.
        for (String id : ApiConfig.get().repositories().ids()) {
            if (!repositoryOrder.contains(id)) repositoryOrder.add(id);
        }
        if (repositoryIndex + 1 >= repositoryOrder.size()) return false;
        activeRepository = repositoryOrder.get(++repositoryIndex);
        siteAttempts = 0;
        siteSearches = 0;
        if (activeRepository.isEmpty()) {
            sites = ApiConfig.get().getSourceBeanList();
            return requestNext();
        }
        sites = null;
        long request = repositoryRequest.begin();
        ApiConfig.get().repositories().load(activeRepository, result -> {
            if (!pending() || !repositoryRequest.isCurrent(request)) return;
            sites = result;
            advance();
        });
        return true;
    }

    private boolean requestSite() {
        ApiConfig config = ApiConfig.get();
        Map<String,String> enabled = activeRepository.isEmpty() ? SearchHelper.getSourcesForSearch() : null;
        for(Movie.Video ref:candidates) {
            if(ref==null || ref.sourceKey==null || ref.id==null || ref.id.isEmpty()
                    || ref.id.startsWith("push://") || tried.contains(ref.sourceKey)
                    || !activeRepository.equals(config.repositoryOf(ref.sourceKey))) continue;
            SourceBean site=ApiConfig.get().getSource(ref.sourceKey);
            if(site==null || !site.isChangeable() || (enabled!=null && !enabled.containsKey(ref.sourceKey))) continue;
            int type=site.getType();
            if(type!=0 && type!=1 && type!=3 && type!=4) continue;
            tried.add(ref.sourceKey); siteAttempts++; waiting=ref;
            try {
                handler.postDelayed(timeout,18000);
                vm.getDetail(ref.sourceKey,ref.id,true);
                return true;
            } catch(RuntimeException ex) {
                handler.removeCallbacks(timeout); vm.cancelDetail(); waiting=null;
                if(siteAttempts>=4) return false;
            }
        }
        return discoverNext(enabled);
    }

    private boolean discoverNext(Map<String,String> enabled) {
        if(siteSearches>=4 || siteAttempts>=4) return false;
        for(SourceBean site:sites) {
            if(site==null || !site.isSearchable() || !site.isQuickSearch() || !site.isChangeable()) continue;
            String key=site.getKey();
            if(key==null || tried.contains(key) || searched.contains(key) || (enabled!=null && !enabled.containsKey(key))) continue;
            searched.add(key); siteSearches++; searchingSite=key;
            try {
                handler.postDelayed(timeout,15000);
                vm.searchCandidate(key,identity.title,data->onSearch(key,data));
                return true;
            } catch(RuntimeException ex) {
                handler.removeCallbacks(timeout); vm.cancelCandidateSearch(); searchingSite=null;
                if(siteSearches>=4) return false;
            }
        }
        return false;
    }

    private void onSearch(String key,AbsXml data) {
        if(!pending() || !Objects.equals(key,searchingSite)) return;
        handler.removeCallbacks(timeout); vm.cancelCandidateSearch(); searchingSite=null;
        Movie.Video unique=null;
        if(data!=null && data.movie!=null && data.movie.videoList!=null) {
            for(Movie.Video v:data.movie.videoList) {
                if(v==null || !Objects.equals(key,v.sourceKey) || v.id==null || v.id.isEmpty()
                        || !SiteMatch.mayBeWork(identity,work(v))) continue;
                if(unique!=null && !Objects.equals(unique.id,v.id)) { unique=null; break; }
                unique=v;
            }
        }
        if(unique!=null && candidates.size()<64) candidates.add(unique);
        advance();
    }
    private void advance() {
        handler.removeCallbacks(timeout);
        waiting=null;
        if(requestNext()) return;
        Callback cb=callback; cancel();
        if(cb!=null) cb.exhausted(original);
    }
    private void onDetail(AbsXml data) {
        if(!pending() || waiting==null) return;
        handler.removeCallbacks(timeout); vm.cancelDetail();
        VodInfo next=null;
        if(data!=null && data.movie!=null && data.movie.videoList!=null && data.movie.videoList.size()==1) {
            Movie.Video v=data.movie.videoList.get(0);
            if(v!=null && Objects.equals(waiting.sourceKey,v.sourceKey) && Objects.equals(waiting.id,v.id)
                    && SiteMatch.sameWork(identity,work(v))) {
                try {
                    VodInfo result=new VodInfo(); result.setVideo(v); result.sourceKey=v.sourceKey;
                    result.reverseSort=from.reverseSort;
                    if(result.seriesMap!=null) {
                        if(result.reverseSort) result.reverse();
                        for(Map.Entry<String,List<VodInfo.VodSeries>> line:result.seriesMap.entrySet()) {
                            int index=SiteMatch.indexFor(work(v),labels(line.getValue()),episode);
                            if(index<0 || line.getValue().get(index)==null) continue;
                            String url=line.getValue().get(index).url;
                            if(url==null || url.trim().isEmpty() || url.startsWith("push://")
                                    || url.startsWith("magnet:") || url.startsWith("tvbox-drive://")) continue;
                            VodLineFallback.Selection selection=new VodLineFallback.Selection(result,new LineFallback.Target(line.getKey(),index));
                            if(selection.apply(result)) { next=result; break; }
                        }
                    }
                } catch(RuntimeException ignored) {}
            }
        }
        if(next==null) { advance(); return; }
        Callback cb=callback; VodInfo previous=from; cancel(); cb.selected(previous,next);
    }
}
