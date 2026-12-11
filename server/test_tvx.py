import json
import tempfile
import threading
import unittest
from pathlib import Path
from urllib.request import urlopen
import tvx

def item(local_id="a", identity="film-1", year="2008", url="https://example.org/a.mp4"):
    return {"id":local_id,"identity":identity,"title":"测试电影","kind":"movie","year":year,
            "episodes":[{"name":"正片","url":url}]}

class GatewayTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.old = tvx.DB
        tvx.DB = str(Path(self.temp.name)/"test.sqlite")

    def tearDown(self):
        tvx.DB = self.old
        self.temp.cleanup()

    def test_merge_and_priority(self):
        tvx.refresh("a",[item()],20)
        tvx.refresh("b",[item("b",url="https://example.org/b.mp4")],10)
        total, rows = tvx.catalog(query="测试")
        self.assertEqual(total,1)
        offers = tvx.offers_for(rows[0]["id"])
        self.assertEqual([x["source"] for x in offers],["b","a"])
        self.assertEqual(tvx.vod(rows[0],True)["vod_play_from"],"b$$$a")

    def test_different_year_and_missing_identity(self):
        tvx.refresh("a",[item()],20)
        tvx.refresh("b",[item(year="2018")],10)
        tvx.refresh("c",[item(identity="")],10)
        self.assertEqual(tvx.catalog()[0],3)

    def test_invalid_refresh_retains_snapshot(self):
        tvx.refresh("a",[item()])
        with self.assertRaises(ValueError):
            tvx.refresh("a",[item(url="file:///etc/passwd")])
        self.assertEqual(tvx.catalog()[0],1)
        with self.assertRaises(ValueError):
            tvx.refresh("a",[])
        self.assertEqual(tvx.catalog()[0],1)

    def test_replace_removes_old_offers(self):
        tvx.refresh("a",[item()])
        tvx.refresh("a",[item(url="https://example.org/new.mp4")])
        row=tvx.catalog()[1][0]
        self.assertEqual([o["url"] for o in tvx.offers_for(row["id"])],["https://example.org/new.mp4"])

    def test_http_api(self):
        tvx.refresh("a",[item()])
        server=tvx.ThreadingHTTPServer(("127.0.0.1",0),tvx.Handler)
        thread=threading.Thread(target=server.serve_forever,daemon=True)
        thread.start()
        try:
            base="http://127.0.0.1:"+str(server.server_port)
            def get(path):
                with urlopen(base+path,timeout=3) as response:
                    return json.load(response)
            self.assertEqual(get("/health")["items"],1)
            row=get("/vod?t=movie&pg=1")["list"][0]
            detail=get("/vod?ac=detail&ids="+row["vod_id"])["list"][0]
            self.assertIn("https://example.org/a.mp4",detail["vod_play_url"])
            self.assertEqual(get("/v1/play?id="+row["vod_id"])["offers"][0]["source"],"a")
        finally:
            server.shutdown()
            server.server_close()
            thread.join(timeout=3)

if __name__=="__main__":
    unittest.main()
