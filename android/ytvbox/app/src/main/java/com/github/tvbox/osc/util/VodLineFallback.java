package com.github.tvbox.osc.util;

import com.github.tvbox.osc.bean.VodInfo;
import java.util.*;

/** Connect the pure line selector to the existing VOD model. */
public final class VodLineFallback {
    private final LineFallback selector = new LineFallback();
    public void reset() { selector.reset(); }
    public static final class Selection {
        public final String source, vod, flag;
        public final int index;
        Selection(VodInfo info, LineFallback.Target target) {
            source = info.sourceKey; vod = info.id; flag = target.flag; index = target.index;
        }
        public boolean appliesTo(VodInfo info) {
            return info != null && Objects.equals(source, info.sourceKey) && Objects.equals(vod, info.id);
        }
        public boolean apply(VodInfo info) {
            if (!appliesTo(info) || info.seriesMap == null) return false;
            List<VodInfo.VodSeries> line = info.seriesMap.get(flag);
            if (line == null || index < 0 || index >= line.size()) return false;
            int size = line.size();
            int group = size > 2500 ? 300 : size > 1500 ? 200 : size > 1000 ? 150 : size > 500 ? 100 : size > 300 ? 50 : size > 100 ? 30 : 20;
            if (line.get(index) == null || line.get(index).url == null || line.get(index).url.trim().isEmpty()) return false;
            for (List<VodInfo.VodSeries> episodes : info.seriesMap.values())
                if (episodes != null) for (VodInfo.VodSeries ep : episodes) if (ep != null) ep.selected = false;
            if (info.seriesFlags != null)
                for (VodInfo.VodSeriesFlag f : info.seriesFlags) f.selected = flag.equals(f.name);
            info.playFlag = flag;
            info.playGroupCount = group;
            info.playGroup = index / group;
            info.playIndex = index % group;
            line.get(index).selected = true;
            return true;
        }
    }
    public Selection next(VodInfo info) {
        if (info == null || info.seriesMap == null || info.seriesMap.size() < 2) return null;
        Map<String,List<String>> lines = new LinkedHashMap<>();
        for (Map.Entry<String,List<VodInfo.VodSeries>> entry : info.seriesMap.entrySet()) {
            List<String> labels = new ArrayList<>();
            if (entry.getValue() != null)
                for (VodInfo.VodSeries ep : entry.getValue()) labels.add(ep == null ? null : ep.name);
            lines.put(entry.getKey(), labels);
        }
        SiteMatch.Work work = new SiteMatch.Work(info.name,info.year,info.type,info.actor,info.director,info.area,info.lang);
        LineFallback.Target target = selector.next(info.sourceKey, info.id, info.playFlag, info.getplayIndex(), lines, work);
        return target == null ? null : new Selection(info, target);
    }
}
