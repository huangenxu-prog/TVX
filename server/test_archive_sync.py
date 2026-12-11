import unittest
from pathlib import Path
import archive_adapter as archive
import sync

def document(item="film_a",lic="https://creativecommons.org/licenses/publicdomain/"):
    return {"metadata":{"identifier":item,"mediatype":"movies","collection":["prelinger"],
                         "licenseurl":lic,"title":"Example","year":"1950"},
            "files":[{"name":"video.mp4","format":"h.264","size":"1234","width":"640"}]}

class ArchiveTest(unittest.TestCase):
    def test_license_and_direct_url(self):
        row=archive.convert(document(),"film_a")
        self.assertEqual(row["episodes"][0]["url"],"https://archive.org/download/film_a/video.mp4")
        self.assertIsNone(archive.convert(document(lic="https://example.org/publicdomain"),"film_a"))
    def test_private_file_rejected(self):
        doc=document()
        doc["files"][0]["private"]="true"
        self.assertIsNone(archive.convert(doc,"film_a"))
    def test_complete_sample(self):
        def fetch(url):
            if "/advancedsearch.php?" in url:
                return {"response":{"numFound":1,"docs":[{"identifier":"film_a"}]}}
            return document()
        self.assertEqual(len(archive.snapshot(12,fetch)),1)
    def test_incomplete_sample(self):
        with self.assertRaises(ValueError):
            archive.snapshot(12,lambda url:{"response":{"numFound":2,"docs":[{"identifier":"film_a"}]}})

class SyncTest(unittest.TestCase):
    def test_independent_failures(self):
        seen=[]
        def runner(s,d):
            seen.append(s["id"])
            if s["id"]=="bad": raise ValueError()
            return 2
        self.assertEqual(sync.run([{"id":"bad"},{"id":"good"}],Path("."),runner),1)
        self.assertEqual(seen,["bad","good"])
    def test_unapproved_source(self):
        with self.assertRaises(ValueError):
            sync.refresh_one({"id":"a","manifest":"/not/read"},Path("."))
    def test_duplicate_ids(self):
        with self.assertRaises(ValueError):
            sync.run([{"id":"a"},{"id":"a"}],Path("."))

if __name__=="__main__":
    unittest.main()
