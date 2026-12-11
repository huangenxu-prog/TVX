import tempfile
import unittest
from pathlib import Path
import tvx
import t4_catalog as t4

class Provider:
    def __init__(self,source=None):
        self.source=source
    def category(self,category):
        return [{"vod_id":"1"}]
    def detail(self,item_id):
        return {"vod_id":item_id,"vod_name":"Open film","vod_year":"2008"}
    def episodes(self,detail):
        return [{"name":"正片","flag":"primary","play_id":"not-a-url"},
                {"name":"正片","flag":"secondary","play_id":"another-token"}]
    def play(self,flag,token):
        if flag=="primary": raise ValueError("failed line")
        return {"url":"https://example.org/authorized.mp4","format":"mp4","headers":{}}

class CatalogTest(unittest.TestCase):
    def setUp(self):
        self.temp=tempfile.TemporaryDirectory()
        self.old=tvx.DB
        tvx.DB=str(Path(self.temp.name)/"catalog.sqlite3")
        self.source={"id":"approved","format":"t4","authorized":True,"api":"https://example.org/api",
                     "kinds":{"movie":"movie"},"identities":{"1":{"id":"open:1"}}}
    def tearDown(self):
        tvx.DB=self.old
        self.temp.cleanup()
    def test_merge_and_lazy_resolution(self):
        self.assertEqual(t4.ingest(self.source,Provider()),1)
        item=tvx.catalog()[1][0]["id"]
        self.assertEqual(tvx.catalog(direct_only=True)[0],0)
        self.assertEqual(t4.episodes(item),["正片"])
        offers,known=t4.resolve(item,sources={"approved":self.source},client_factory=Provider)
        self.assertTrue(known)
        self.assertEqual(offers[0]["url"],"https://example.org/authorized.mp4")
        row={"id":"a","identity":"open:1","title":"Open film","kind":"movie","year":"2008",
             "episodes":[{"name":"正片","url":"https://example.org/direct.mp4"}]}
        tvx.refresh("direct",[row])
        self.assertEqual(tvx.catalog()[0],1)
        self.assertEqual(tvx.catalog(direct_only=True)[0],1)
        row["identity"]="another"
        tvx.refresh("direct",[row])
        self.assertEqual(tvx.catalog()[0],2)
        self.assertEqual(t4.episodes(item),["正片"])
    def test_failed_snapshot_keeps_items(self):
        t4.ingest(self.source,Provider())
        bad=Provider()
        bad.category=lambda category:[]
        with self.assertRaises(ValueError): t4.ingest(self.source,bad)
        self.assertEqual(tvx.catalog()[0],1)
    def test_disabled_provider_not_resolved(self):
        t4.ingest(self.source,Provider())
        item=tvx.catalog()[1][0]["id"]
        self.assertEqual(t4.resolve(item,sources={},client_factory=Provider),([],True))

if __name__=="__main__":
    unittest.main()
