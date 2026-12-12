import json
import os
import tempfile
import threading
import time
import unittest
from contextlib import closing
from pathlib import Path
from unittest.mock import patch
from urllib.error import HTTPError
from urllib.parse import urlencode
from urllib.request import urlopen

import lines
import live
import t4_catalog
import tvx
import verify
from test_t4_catalog import Provider
from test_tvx import item


class PhaseTwo(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.path = Path(tmp.name)
        db = patch.object(tvx, "DB", str(self.path / "test.sqlite3"))
        db.start()
        self.addCleanup(db.stop)
        env = patch.dict(os.environ, TVX_VERIFIED_ONLY="1")
        env.start()
        self.addCleanup(env.stop)

    def keys(self):
        with closing(tvx.connect()) as db:
            return [
                r[0] for r in db.execute("SELECT key FROM routes ORDER BY priority,key")
            ]

    def simulate_success(self):
        for key in self.keys():
            verify.record(key, "decoded", "")

    def test_admission_recovery(self):
        tvx.refresh("one", [item()])
        (key,) = self.keys()
        self.assertEqual(tvx.catalog()[0], 0)
        self.simulate_success()
        self.assertEqual(tvx.catalog()[0], 1)
        for state in ("temporary", "temporary", "persistent"):
            self.assertEqual(verify.record(key, "resolved", "timeout"), state)
            self.assertEqual(tvx.catalog()[0], 0)
        self.simulate_success()
        self.assertEqual(tvx.catalog()[0], 1)
        with closing(tvx.connect()) as db, db:
            db.execute("UPDATE checks SET checked=checked-28801")
        self.assertEqual(tvx.catalog()[0], 0)
        self.simulate_success()
        tvx.refresh("one", [item(url="https://example.org/new.mp4")])
        self.assertEqual(tvx.catalog()[0], 0)

    def test_http_contract_and_recovery(self):
        server = tvx.ThreadingHTTPServer(("127.0.0.1", 0), tvx.Handler)
        threading.Thread(target=server.serve_forever, daemon=True).start()
        self.addCleanup(server.server_close)
        self.addCleanup(server.shutdown)

        def get(path, status=200, **q):
            try:
                r = urlopen(
                    "http://127.0.0.1:%d/" % server.server_port
                    + path
                    + "?"
                    + urlencode(q),
                    timeout=4,
                )
            except HTTPError as e:
                r = e
            with r:
                self.assertEqual(r.code, status)
                return json.load(r)

        tvx.refresh("a", [item()], 5)
        tvx.refresh("b", [item(url="https://example.org/b.m3u8")], 10)
        path = self.path / "stations.m3u"
        path.write_text(
            '#EXTM3U\n#EXTINF:-1 tvg-id="a",A\nhttps://example.org/x.m3u8\n'
        )
        src = dict(id="live", authorized=True, location=str(path))
        live.ingest(src)
        self.assertEqual(get("v1/live")["channels"], [])
        self.simulate_success()
        self.assertEqual(get("health")["items"], 1)
        row = get("v1/catalog", q="电影", pg=1)["items"][0]
        k = row["id"]
        self.assertEqual(get("v1/detail", id=k)["item"], row)
        self.assertEqual(get("v1/episodes", id=k)["episodes"], ["正片"])
        offers = get("v1/play", id=k, episode="正片")["offers"]
        self.assertEqual([o["format"] for o in offers], ["mp4", "hls"])
        self.assertEqual(
            get("v1/play", id=k, failed_offer_ids=offers[0]["offer_id"])["offers"],
            offers[1:],
        )
        get(
            "v1/play",
            404,
            id=k,
            failed_offer_ids=",".join(o["offer_id"] for o in offers),
        )
        ch = get("v1/live")["channels"][0]["id"]
        o = get("v1/live/play", id=ch)["offers"][0]
        get("v1/live/play", 404, id=ch, failed_offer_ids=o["offer_id"])
        path.write_text("#EXTM3U\n#EXT-X-ENDLIST")
        with self.assertRaises(ValueError):
            live.ingest(src)
        self.assertEqual(get("v1/live")["channels"][0]["id"], ch)
        with patch.object(tvx, "connect", side_effect=tvx.sqlite3.OperationalError()):
            get("health", 503)
        self.assertEqual(get("health")["status"], "ok")
        get("v1/detail", 404, id="unknown")

    def test_dynamic_refresh_and_exclusion(self):
        src = dict(id="t", authorized=True, kinds={"1": "movie"})
        t4_catalog.ingest(src, Provider())
        self.simulate_success()
        k = tvx.catalog()[1][0]["id"]
        old = dict(url="https://example.org/a.mp4?x=old", expires_at=1)
        new = dict(
            url="https://example.org/a.mp4?x=new",
            headers={"Referer": "https://example.org/"},
        )
        with patch.object(
            t4_catalog, "source_config", return_value={"t": src}
        ), patch.object(t4_catalog, "provider_client") as factory:
            client = factory.return_value
            client.play.side_effect = [old, new, new]
            offers, status = lines.play(k, "正片", False, "")
            self.assertEqual(status, 200)
            self.assertEqual(len(offers), 1)
            self.assertEqual(offers[0]["url"], new["url"])
            self.assertEqual(offers[0]["headers"], new["headers"])
            client.play.side_effect = [new, new]
            self.assertEqual(
                lines.play(k, "正片", False, offers[0]["offer_id"]), ([], 404)
            )
            client.play.side_effect = TimeoutError()
            self.assertEqual(lines.play(k, "正片", False, ""), ([], 503))

    def test_versions_order_and_expiry(self):
        row = dict(item(), aliases=["ceshi", "别名"])
        row["episodes"] = [
            dict(name=f"第{i}集", url=f"https://example.org/{i}.mp4")
            for i in (11, 2, 1)
        ]
        tvx.refresh("a", [row, dict(row, edition="extended"), dict(row, season="2")])
        self.simulate_success()
        self.assertEqual(tvx.catalog()[0], 3)
        self.assertEqual(tvx.catalog(query="CESHI")[0], 3)
        self.assertEqual(tvx.catalog(query="别名")[0], 3)
        self.assertEqual(
            t4_catalog.episodes(tvx.catalog()[1][0]["id"]), ["第1集", "第2集", "第11集"]
        )
        expired = item()
        expired["episodes"][0]["expires_at"] = int(time.time()) - 1
        tvx.refresh("a", [expired])
        self.simulate_success()
        self.assertEqual(tvx.catalog()[0], 0)
        for headers in ({"Cookie": "x"}, {"Accept": "a\rb"}):
            with self.assertRaises(ValueError):
                lines.options(dict(headers=headers))

    def test_mismatch_not_recommended(self):
        tvx.refresh("a", [item()], 1)
        tvx.refresh("b", [item(url="https://example.org/different.mp4")], 2)
        with patch.object(verify, "accessible"), patch.object(
            verify, "decode", return_value=[1, 1]
        ), patch.object(verify, "sample", side_effect=["a", "b"]):
            self.assertEqual(verify.run(), 1)
        self.assertEqual(
            len(lines.play(tvx.catalog()[1][0]["id"], "正片", False, "")[0]), 1
        )

    def test_pagination_and_source_withdrawal(self):
        tvx.refresh("catalog", [item(str(n), identity="") for n in range(26)])
        self.simulate_success()
        count, first = tvx.catalog()
        _, second = tvx.catalog(page=2)
        self.assertEqual((count, len(first), len(second)), (26, 24, 2))
        self.assertEqual(len({r["id"] for r in first + second}), 26)
        verify.run(set())
        self.assertEqual(tvx.catalog()[0], 0)

    def test_headers_and_route_limit(self):
        for n in range(6):
            row = item(url=f"https://example.org/{n}.mp4?x=1")
            row["episodes"][0]["headers"] = {"user-agent": "TVX"}
            tvx.refresh(str(n), [row], n)
        self.simulate_success()
        key = tvx.catalog()[1][0]["id"]
        offers, status = lines.play(key, "正片", False, "")
        self.assertEqual(status, 200)
        self.assertEqual(len(offers), 4)
        self.assertEqual(offers[0]["headers"], {"User-Agent": "TVX"})
        self.assertEqual([o["priority"] for o in offers], [0, 1, 2, 3])

    def test_reject_high_frame_rate(self):
        output = b"#dimensions 0: 640x360\n#tb 0: 1/60\n#tb 1: 1/44100\n"
        output += b"0,0,0,1,1,0\n" * 60 + b"1,0,0,22050,1,0\n" * 2
        with patch.object(verify.subprocess, "run") as run:
            run.return_value.returncode = 0
            run.return_value.stdout = output
            run.return_value.stderr = b"(h264 (native)) (aac (native))"
            with self.assertRaisesRegex(ValueError, "frame rate"):
                verify.decode(dict(headers={}, url="https://example.org/h.mp4"), 1)
