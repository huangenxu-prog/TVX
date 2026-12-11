import base64
import io
import json
import tempfile
import unittest
from pathlib import Path
import github_config
import openfilm_sync as films

class ConfigTest(unittest.TestCase):
    def test_contents_api(self):
        raw=b'{"version":1}'
        doc=dict(type="file",encoding="base64",size=len(raw),content=base64.b64encode(raw).decode())
        def opener(req,timeout):
            self.assertEqual(req.full_url,"https://api.github.com/repos/a/b/contents/dir/a.json?ref=main")
            return io.BytesIO(json.dumps(doc).encode())
        self.assertEqual(github_config.fetch("a/b","dir/a.json",opener=opener),{"version":1})
    def test_cache_retention(self):
        with tempfile.TemporaryDirectory() as d:
            cache=Path(d)/"registry.json"
            def validate(obj):
                if obj.get("version")!=1: raise ValueError()
            self.assertEqual(github_config.cached("a/b","p","main",cache,validate,lambda *a:{"version":1})[1],"fresh")
            self.assertEqual(github_config.cached("a/b","p","main",cache,validate,lambda *a:{"version":2}),({"version":1},"cached"))

class FilmTest(unittest.TestCase):
    film=dict(id="a",uuid="bf1f3fb5-b119-4f9f-9930-8e20e892b898",title="Example",identity="example:a",year="2008")
    def test_resolution(self):
        def fetch(uuid):
            return dict(uuid=uuid,name="Example",files=[dict(resolution=dict(id=h),fileUrl="https://example.org/%s.mp4"%h) for h in (1080,480,720)])
        self.assertEqual(films.resolve(self.film,fetch)["episodes"][0]["url"],"https://example.org/720.mp4")
    def test_wrong_identity(self):
        with self.assertRaises(ValueError):
            films.resolve(self.film,lambda uuid:dict(uuid="other",name="Example"))

if __name__=="__main__":
    unittest.main()
