import unittest
from urllib.parse import parse_qs, urlsplit
import cms_adapter as cms

def row(i, url="https://media.example.org/video.m3u8"):
    return {"vod_id":i,"type_id":1,"vod_name":"Film "+str(i),"vod_year":"2020",
            "vod_play_url":"正片$"+url}

class CmsAdapterTest(unittest.TestCase):
    def setUp(self):
        self.source={"authorized":True,"location":"https://example.org/api?token=x",
                     "kinds":{"1":"movie"},"identities":{"1":{"id":"canonical-1"}}}
    def test_pages_and_identity(self):
        def fetch(url):
            q=parse_qs(urlsplit(url).query)
            self.assertEqual(q["token"],["x"])
            self.assertEqual(q["ac"],["detail"])
            page=int(q["pg"][0])
            return {"code":1,"page":page,"pagecount":2,"total":2,"list":[row(page)]}
        items=cms.snapshot(self.source,fetch)
        self.assertEqual(len(items),2)
        self.assertEqual(items[0]["identity"],"canonical-1")
        self.assertEqual(items[1]["identity"],"")
    def test_reject_non_direct(self):
        self.assertIsNone(cms.convert(row(1,"https://example.org/watch/1"),{"1":"movie"},{}))
        self.assertIsNone(cms.convert(row(1,"file:///etc/passwd"),{"1":"movie"},{}))
    def test_incomplete_snapshot(self):
        with self.assertRaises(ValueError):
            cms.snapshot(self.source,lambda url:{"code":1,"page":1,"pagecount":999,"list":[row(1)]})
    def test_requires_approval(self):
        with self.assertRaises(ValueError):
            cms.snapshot(dict(self.source,authorized=False),lambda url:self.fail("unexpected network request"))

if __name__=="__main__":
    unittest.main()
