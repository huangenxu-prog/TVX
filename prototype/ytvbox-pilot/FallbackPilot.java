import java.text.Normalizer;
import java.util.*;
import java.util.regex.*;

/** Android-independent prototype. No network, player, or provider dependencies. */
public final class FallbackPilot {
    private static final Pattern EP = Pattern.compile("(?:第\\s*0*([1-9][0-9]{0,2})\\s*[集话]|(?:EP?|第)?\\s*0*([1-9][0-9]{0,2}))", Pattern.CASE_INSENSITIVE);
    static String norm(String s) {
        return Normalizer.normalize(s == null ? "" : s, Normalizer.Form.NFKC).trim().toLowerCase(Locale.ROOT);
    }
    static int episode(String label) {
        Matcher m = EP.matcher(norm(label));
        if (!m.matches()) return -1;
        return Integer.parseInt(m.group(1) != null ? m.group(1) : m.group(2));
    }
    public static final class Candidate {
        final List<String> id;
        final String title, type, edition, label;
        final int year;
        final boolean allowed;
        public Candidate(String warehouse, String site, String vod, String line, String item,
                         String title, int year, String type, String edition, String label, boolean allowed) {
            this.id = Collections.unmodifiableList(Arrays.asList(warehouse, site, vod, line, item));
            for (String part : id) if (part == null || part.trim().isEmpty()) throw new IllegalArgumentException("missing identity");
            this.title = norm(title); this.year = year; this.type = norm(type);
            this.edition = norm(edition); this.label = label; this.allowed = allowed;
        }
        boolean sameVod(Candidate c) { return id.subList(0, 3).equals(c.id.subList(0, 3)); }
        boolean sameWork(Candidate c) {
            if (sameVod(c)) return true;
            return !title.isEmpty() && title.equals(c.title) && year > 0 && year == c.year
                && !type.isEmpty() && type.equals(c.type) && !edition.isEmpty() && edition.equals(c.edition);
        }
        boolean matches(Candidate c) {
            return allowed && sameWork(c) && episode(label) > 0 && episode(label) == episode(c.label);
        }
    }
    public static final class Attempt {
        public final long token;
        public final Candidate candidate;
        Attempt(long token, Candidate candidate) { this.token = token; this.candidate = candidate; }
    }
    public static final class Session {
        private final ArrayDeque<Candidate> queue = new ArrayDeque<>();
        private long generation;
        private Attempt active;
        private boolean confirmed;
        // Existing Preview 1 policy: remain in the selected warehouse.
        public synchronized Attempt begin(Candidate selected, List<Candidate> candidates, int budget) {
            return begin(selected, candidates, budget, Collections.singleton(selected.id.get(0)), 1);
        }
        // Experimental Preview 2 policy. The caller must supply explicitly approved warehouse IDs.
        // This plans attempts only; Android must still load the matching config and verify playback.
        public synchronized Attempt begin(Candidate selected, List<Candidate> candidates, int budget,
                                          Set<String> approvedWarehouses, int warehouseBudget) {
            cancel();
            if (budget < 1 || warehouseBudget < 1) throw new IllegalArgumentException("budget");
            Objects.requireNonNull(approvedWarehouses, "approvedWarehouses");
            String home = selected.id.get(0);
            if (!selected.allowed || !approvedWarehouses.contains(home)) return null;
            Set<List<String>> seen = new HashSet<>();
            Set<String> warehouses = new LinkedHashSet<>();
            warehouses.add(home);
            queue.add(selected); seen.add(selected.id);
            // Finish current VOD lines, then current warehouse sites, then approved other warehouses.
            for (int pass = 0; pass < 3; pass++) for (Candidate c : candidates) {
                if (queue.size() >= budget) break;
                if (c == null || !c.matches(selected)) continue;
                String warehouse = c.id.get(0);
                if (!approvedWarehouses.contains(warehouse)) continue;
                int tier = c.sameVod(selected) ? 0 : home.equals(warehouse) ? 1 : 2;
                if (tier != pass || seen.contains(c.id)) continue;
                if (!warehouses.contains(warehouse) && warehouses.size() >= warehouseBudget) continue;
                warehouses.add(warehouse);
                seen.add(c.id); queue.add(c);
            }
            // Keep each foreign warehouse contiguous, limiting configuration reloads.
            // Stable ordering preserves existing priority within each warehouse.
            List<Candidate> ordered = new ArrayList<>(queue);
            final List<String> warehouseOrder = new ArrayList<>(warehouses);
            ordered.sort(Comparator.comparingInt(c -> warehouseOrder.indexOf(c.id.get(0))));
            queue.clear(); queue.addAll(ordered);
            return advance();
        }
        private Attempt advance() {
            confirmed = false;
            Candidate c = queue.poll();
            active = c == null ? null : new Attempt(++generation, c);
            return active;
        }
        public synchronized boolean isCurrent(long token) { return active != null && active.token == token; }
        public synchronized boolean confirm(long token, boolean playing, long progressDeltaMs) {
            if (!isCurrent(token) || !playing || progressDeltaMs < 1000) return false;
            confirmed = true; return true;
        }
        public synchronized boolean isConfirmed() { return confirmed; }
        // Call only after original player retry has exhausted, not on pause or ordinary buffering.
        public synchronized Attempt failed(long token) { return isCurrent(token) ? advance() : null; }
        public synchronized void cancel() { generation++; queue.clear(); active = null; confirmed = false; }
    }
    static Candidate c(String warehouse, String site, String vod, String line, String label, int year, String edition, boolean allowed) {
        return new Candidate(warehouse, site, vod, line, label, "Test drama", year, "series", edition, label, allowed);
    }
    static void check(boolean value, String message) { if (!value) throw new AssertionError(message); }
    public static void main(String[] args) {
        check(episode("第06集") == 6 && episode("EP6") == 6 && episode("０６") == 6, "normalization");
        for (String s : Arrays.asList("第6集预告", "06-07", "S02E06", "第06集下", "特别篇06", "2026-06-01")) check(episode(s) == -1, s);
        Candidate a = c("w", "a", "1", "l1", "第06集", 2026, "full", true);
        Candidate same = c("w", "a", "1", "l2", "EP6", 0, "", true);
        Candidate b = c("w", "b", "1", "l1", "06", 2026, "full", true);
        Candidate wrong = c("w", "c", "1", "l1", "07", 2026, "full", true);
        Candidate old = c("w", "d", "1", "l1", "06", 2020, "full", true);
        Candidate cut = c("w", "e", "1", "l1", "06", 2026, "cut", true);
        Candidate unknown = c("w", "f", "1", "l1", "06", 2026, "", true);
        Candidate locked = c("w", "g", "1", "l1", "06", 2026, "full", false);
        Candidate other = c("x", "b", "1", "l1", "06", 2026, "full", true);
        List<Candidate> all = Arrays.asList(b, wrong, old, cut, unknown, locked, other, same, b);
        Session s = new Session(); Attempt x = s.begin(a, all, 5);
        check(x.candidate == a && !s.confirm(x.token, true, 0), "initial / no false success");
        long stale = x.token; x = s.failed(x.token); check(x.candidate == same, "same site first");
        check(!s.confirm(stale, true, 5000) && s.failed(stale) == null, "ignore stale callback");
        x = s.failed(x.token); check(x.candidate == b, "cross site same episode");
        check(s.confirm(x.token, true, 1200) && s.isConfirmed(), "real progress required");
        check(s.failed(x.token) == null, "all invalid or duplicate candidates excluded");
        x = s.begin(a, all, 1); check(s.failed(x.token) == null, "bounded attempts");
        x = s.begin(a, all, 5); s.cancel(); check(!s.isCurrent(x.token), "cancel");
        // Cross-warehouse policy is opt-in; identical site/VOD IDs in two warehouses stay distinct.
        Candidate y = c("y", "b", "1", "l1", "06", 2026, "full", true);
        Candidate x2 = c("x", "d", "1", "l2", "06", 2026, "full", true);
        Candidate xWrong = c("x", "b", "1", "l2", "07", 2026, "full", true);
        Candidate xLocked = c("x", "b", "1", "l3", "06", 2026, "full", false);
        Candidate xUnknown = c("x", "b", "1", "l4", "06", 2026, "", true);
        List<Candidate> multi = Arrays.asList(other, y, b, same, x2, xWrong, xLocked, xUnknown, other);
        Set<String> approved = new HashSet<>(Arrays.asList("w", "x"));
        x = s.begin(a, multi, 8, approved, 2);
        for (Candidate expected : Arrays.asList(a, same, b, other, x2)) {
            check(x != null && x.candidate == expected, "approved warehouse ordering / isolation");
            long previous = x.token;
            x = s.failed(previous);
            check(!s.confirm(previous, true, 1500), "ignore stale warehouse callback");
        }
        check(x == null, "exclude unauthorized, wrong episode, unknown edition, locked and duplicate");
        x = s.begin(a, multi, 8, approved, 1);
        check(s.failed(s.failed(s.failed(x.token).token).token) == null, "warehouse budget");
        x = s.begin(a, multi, 2, approved, 2);
        check(s.failed(s.failed(x.token).token) == null, "global budget");
        check(s.begin(a, multi, 8, Collections.singleton("x"), 2) == null, "unapproved initial warehouse");
        x = s.begin(a, multi, 8, new HashSet<>(Arrays.asList("w","x","y")), 3);
        for (Candidate expected : Arrays.asList(a, same, b, other, x2, y)) {
            check(x != null && x.candidate == expected, "group contiguous warehouse attempts");
            x = s.failed(x.token);
        }
        check(x == null, "all attempts exhausted");
        System.out.println("CROSS_WAREHOUSE_PILOT_OK");
        System.out.println("FALLBACK_PILOT_OK");
    }
}
