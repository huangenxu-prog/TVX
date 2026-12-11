import io
import json
import unittest
from urllib.parse import parse_qs,urlsplit
from spider_adapter import SpiderClient

class SpiderTest(unittest.TestCase):
    def test_actions(self):
        seen=[]
        def open_fixture(req,timeout):
            u=urlsplit(req.full_url)
            self.assertEqual(u.netloc,"127.0.0.1:9978")
            self.assertEqual(u.path,"/api/spider/demo")
            q=parse_qs(u.query)
            action=q["do"][0]
            seen.append(action)
            if action=="home":
                doc={"class":[{"type_id":"movie"}]}
            elif action=="category":
                self.assertEqual(q["tid"],["movie"])
                self.assertEqual(json.loads(q["extend"][0]),{"year":"2008"})
                doc={"list":[{"vod_id":"fixture"}]}
            elif action=="detail":
                doc={"list":[{"vod_id":"fixture","vod_play_from":"direct","vod_play_url":"正片$opaque"}]}
            elif action=="search":
                self.assertEqual(q["key"],["test"])
                doc={"list":[{"vod_id":"fixture"}]}
            else:
                self.assertEqual(q["id"],["opaque"])
                self.assertEqual(q["flag"],["direct"])
                doc={"parse":0,"url":"https://example.org/fixture.mp4"}
            return io.BytesIO(json.dumps(doc).encode())
        c=SpiderClient({"site_key":"demo","authorized":True},open_fixture)
        c.home()
        c.category("movie",filters={"year":"2008"})
        ep=c.episodes(c.detail("fixture"))[0]
        c.search("test")
        self.assertEqual(c.play(ep["flag"],ep["play_id"])["format"],"mp4")
        self.assertEqual(seen,["home","category","detail","search","player"])
    def test_invalid_site(self):
        with self.assertRaises(ValueError):
            SpiderClient({"site_key":"../admin","authorized":True})
    def test_error_envelope(self):
        c=SpiderClient({"site_key":"demo","authorized":True},lambda *a,**k:io.BytesIO(b'{"error":"site_not_ready"}'))
        with self.assertRaises(ValueError): c.home()

if __name__=="__main__":
    unittest.main()
