import base64
import json
import threading
import unittest
from http.server import BaseHTTPRequestHandler,HTTPServer
from urllib.parse import parse_qs,urlsplit
from t4_adapter import T4Client

class Handler(BaseHTTPRequestHandler):
    def do_GET(self):
        q=parse_qs(urlsplit(self.path).query)
        if q.get("extend")!=["test"]:
            data={"error":"missing extend"}
        elif "play" in q:
            data={"url":"https://example.org/open.mp4","parse":0,"header":{"Referer":"https://example.org/"}}
        elif "ids" in q:
            data=[{"vod_id":"a","vod_name":"Open film","vod_play_from":"direct","vod_play_url":"正片$token"}]
        elif "t" in q:
            if json.loads(base64.b64decode(q["ext"][0]))!={"year":"2008"}:
                data={"error":"bad filter"}
            else:
                data={"list":[{"vod_id":"a"}]}
        elif "wd" in q:
            data={"list":[{"vod_id":"a"}]}
        else:
            data={"class":[{"type_id":"movie","type_name":"电影"}]}
        raw=json.dumps(data).encode()
        self.send_response(200)
        self.send_header("Content-Length",str(len(raw)))
        self.end_headers()
        self.wfile.write(raw)

class T4Test(unittest.TestCase):
    def test_http_flow(self):
        s=HTTPServer(("127.0.0.1",0),Handler)
        t=threading.Thread(target=s.serve_forever,daemon=True)
        t.start()
        try:
            c=T4Client({"authorized":True,"api":"http://127.0.0.1:%s/api/test?key=fixture"%s.server_port,"extend":"test"})
            self.assertEqual(c.home()["class"][0]["type_id"],"movie")
            self.assertEqual(c.category("movie",filters={"year":"2008"})[0]["vod_id"],"a")
            self.assertEqual(c.search("Open")[0]["vod_id"],"a")
            ep=c.episodes(c.detail("a"))[0]
            self.assertEqual(c.play(ep["flag"],ep["play_id"])["format"],"mp4")
        finally:
            s.shutdown()
            s.server_close()
            t.join()
    def test_external_parser_rejected(self):
        c=T4Client({"authorized":True,"api":"https://example.org/api"})
        c.request=lambda **q:{"url":"https://example.org/open.mp4","parse":1}
        with self.assertRaises(ValueError): c.play("direct","id")
    def test_no_cookie_forwarding(self):
        c=T4Client({"authorized":True,"api":"https://example.org/api"})
        c.request=lambda **q:{"url":"https://example.org/open.mp4","header":{"Cookie":"private"}}
        with self.assertRaises(ValueError): c.play("direct","id")
    def test_group_mismatch(self):
        with self.assertRaises(ValueError): T4Client.episodes({"vod_play_from":"a$$$b","vod_play_url":"正片$id"})
    def test_requires_authorization(self):
        with self.assertRaises(ValueError): T4Client({"api":"https://example.org/api"})

if __name__=="__main__":
    unittest.main()
