import com.github.tvbox.osc.util.ConfigInput;

public final class ConfigInputTest {
    private static void check(boolean ok) { if (!ok) throw new AssertionError(); }
    private static void check(boolean ok, String message) { if (!ok) throw new AssertionError(message); }
    public static void main(String[] args) {
        String remote = "https://example.invalid/a?x=./a&y=//b";
        check(ConfigInput.location(remote).equals(remote));
        check(ConfigInput.location("./TVX/1.json").equals("clan://localhost/TVX/1.json"));
        check(ConfigInput.location("file:///storage/emulated/0/TVX/live.txt").equals("clan://localhost/TVX/live.txt"));
        check(ConfigInput.location("/sdcard/TVX/tv8.json").equals("clan://localhost/TVX/tv8.json"));
        check(ConfigInput.location("file://TVX/1.json").equals("clan://localhost/TVX/1.json"));
        check(ConfigInput.location("file:///private/a.json").equals("file:///private/a.json"));
        check(ConfigInput.isLocal(ConfigInput.location("/sdcard/TVX/1.json")));
        check(!ConfigInput.isLocal(remote));
        check(ConfigInput.isLocal("http://127.0.0.1:9978/file/TVX/1.json"));
        check(ConfigInput.isLocal("http://localhost:9980/file/TVX/1.json;pk;key"));
        check(!ConfigInput.isLocal("http://127.0.0.1:9978/proxy?file=/file/1.json"));
        check(!ConfigInput.isLocal("http://127.0.0.1.example.invalid/file/1.json"));
        check(!ConfigInput.isLocal("http://127.0.0.1@example.invalid/file/1.json"));
        String json = "{\"url\":\"" + remote + "\"}";
        check(ConfigInput.plainObject("\uFEFF // first\n /* second */ \r\n" + json).equals(json));
        check(ConfigInput.plainObject("encoded**abc") == null);
        check(ConfigInput.plainObject("/* unterminated") == null);
        check("__tvx_builtin__/index.json".equals(ConfigInput.builtinAsset(
                "/file/__tvx_builtin__/index.json", "127.0.0.1")), "loopback asset");
        check(ConfigInput.builtinAsset("/file/__tvx_builtin__/index.json", "192.168.1.2") == null,
                "private asset must not be exposed to LAN");
        check(ConfigInput.builtinAsset("/file/__tvx_builtin__/../index.json", "127.0.0.1") == null,
                "only exact packaged files are allowed");
        System.out.println("CONFIG_INPUT_OK");
    }
}
