import com.github.tvbox.osc.util.SearchGroups;
import java.util.*;
public final class SearchGroupsTest {
    private static void check(boolean ok, String message) { if (!ok) throw new AssertionError(message); }
    private static SearchGroups.Entry<String> e(String item, String site, String id, String title, int year, String type, String actor) {
        return new SearchGroups.Entry<>(item,site,id,title,year,type,actor,"","","");
    }
    public static void main(String[] args) {
        SearchGroups<String> g = new SearchGroups<>();
        String first = "first";
        check(g.add(e(first,"a","1","测试剧",2026,"电视剧","演员甲")), "first");
        check(!g.add(e("alt","b","1","测试剧",2026,"电视剧","演员甲")), "merge different sites with same numeric ID");
        check(g.alternatives(first,32).equals(Arrays.asList("alt")), "retain candidate");
        check(!g.add(e("duplicate","a","1","测试剧",2026,"电视剧","演员甲")), "dedup resource");
        check(g.add(e("old","c","1","测试剧",2020,"电视剧","演员甲")), "different year");
        check(g.add(e("movie","d","1","测试剧",2026,"电影","演员甲")), "different type");
        check(g.add(e("unknown","e","1","测试剧",0,"电视剧","演员甲")), "missing year");
        check(g.add(e("otherCast","f","1","测试剧",2026,"电视剧","演员乙")), "conflicting cast");
        check(g.add(e("sparse","g","1","测试剧",2026,"电视剧","")), "ambiguous sparse result");
        check(g.alternatives(first,32).size()==1, "no ambiguous cross-group candidate");
        check(g.alternatives(first,0).isEmpty(), "bounded alternatives");
        g.clear();
        check(g.alternatives(first,32).isEmpty(), "clear session");
        check(g.add(e(first,"a","1","测试剧",2026,"电视剧","演员甲")), "new search");
        System.out.println("SEARCH_GROUPS_TEST_OK");
    }
}
