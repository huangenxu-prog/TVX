from argparse import ArgumentParser
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import parse_qs, urlsplit
import json
import re
import time


class Handler(BaseHTTPRequestHandler):
    def do_GET(self):
        uri = urlsplit(self.path)
        params = parse_qs(uri.query)
        base = self.server.base
        if uri.path == "/directory":
            return self.reply({"storeHouse": [{"sourceUrl": name} for name in ("empty-primary", "primary-group", "offline", "secondary-group", "discovery-extra")]})
        if uri.path == "/empty-primary":
            return self.reply({"sites": []})
        if uri.path == "/primary-group":
            return self.reply({"urls": [{"url": "directory"}, {"url": "primary"}]})
        if uri.path == "/secondary-group":
            return self.reply({"urls": [{"url": "secondary-group"}, {"url": "primary"}, {"url": "secondary"}, {"url": "secondary"}]})
        if uri.path == "/primary":
            config = self.config("primary", ("same", "local", "invalid"))
            config["lives"] = []
            return self.reply(config)
        if uri.path == "/secondary":
            config = self.config("secondary", ("same",))
            config["sites"] = [None, {"key": "broken", "type": 1}, *config["sites"],
                               {"key": "bad-type", "type": "invalid", "api": base + "/cms/secondary/same"}]
            return self.reply(config)
        if uri.path == "/discovery-extra":
            return self.reply(self.config("discovery-extra", ("extra",)))
        if uri.path == "/offline":
            return self.reply({}, 503)
        if uri.path == "/crawler-fixture":
            return self.reply({"spider": base + "/fixture.jar",
                               "sites": [{"key": "crawler", "name": "Controlled real JAR",
                                          "type": 3, "api": "csp_Fixture", "ext": base}]})
        if uri.path == "/fixture.jar" and self.server.crawler is not None:
            return self.write_bytes(self.server.crawler.read_bytes(), "application/java-archive", 200)
        if uri.path == "/mixed-broken-jar":
            config = self.config("mixed", ("http",))
            config["sites"].append({"key": "crawler", "name": "Unavailable test crawler",
                                    "type": 3, "api": "csp_Fixture"})
            config["spider"] = base + "/missing-fixture.jar"
            return self.reply(config)
        if uri.path == "/light-declared-jar":
            config = self.config("light", ("http",))
            config["spider"] = base + "/missing-fixture.jar"
            return self.reply(config)
        if re.fullmatch(r"/heavy-\d+", uri.path):
            config = {"sites": [{"key": "crawler", "name": "Controlled metadata only",
                                 "type": 3, "api": "csp_Fixture"}]}
            if uri.path == "/heavy-8":
                config["sites"].extend(self.config("mixed", ("http",))["sites"])
            return self.reply(config)
        if re.fullmatch(r"/wide-\d+", uri.path):
            time.sleep(0.5)
            return self.reply(self.config(uri.path[1:], ("wide",)))
        if uri.path == "/timeout.mp4":
            time.sleep(42)
            return self.reply({}, 503)
        if uri.path in ("/fixture.mp4", "/wrong-episode.mp4"):
            return self.media()
        if not uri.path.startswith("/cms/"):
            return self.reply({}, 404)
        _, _, repo, site = uri.path.split("/")
        labels = self.sources(repo, site)
        identifier = params.get("ids", [None])[0]
        title = params.get("wd", [None])[0]
        rows = []
        for key, variants in labels.items():
            name = "TVX Fixture " + key
            if (identifier is not None and identifier != key) or (title is not None and name != title):
                continue
            lines = []
            for media in variants:
                episode = "第2集" if media == "wrong-episode.mp4" else "第1集"
                lines.append(f"{episode}${base}/{media}")
            rows.append(dict(vod_id=key, vod_name=name, vod_year=2020 if site == "invalid" else 2026,
                             type_name="电视剧", vod_actor="Fixture Cast", vod_director="Fixture Director",
                             vod_area="测试", vod_lang="测试", vod_pic="", vod_content="Generated fixture",
                             vod_play_from="$$$".join("line" + str(i + 1) for i in range(len(lines))),
                             vod_play_url="$$$".join(lines)))
        return self.reply({"code": 1, "page": 1, "pagecount": 1, "limit": 20, "total": len(rows),
                           "class": [{"type_id": 1, "type_name": "测试"}], "list": rows})

    def config(self, repository, keys):
        return {"sites": [{"key": key, "name": f"{repository}/{key}", "type": 1,
                           "api": f"{self.server.base}/cms/{repository}/{key}"} for key in keys]}

    def sources(self, repository, site):
        if repository == "secondary":
            return {name: ("fixture.mp4",) for name in ("warehouse", "resume", "cancel", "aggregate", "discover")}
        if repository == "discovery-extra":
            return {"discover-extra": ("fixture.mp4",)}
        if site == "local":
            return {"site": ("fixture.mp4",), "aggregate": ("fixture.mp4",),
                    "warehouse": ("missing-site.mp4",)}
        if site == "invalid":
            return {"warehouse": ("wrong-episode.mp4",), "aggregate": ("fixture.mp4",)}
        return {"line": ("missing.mp4", "fixture.mp4"), "site": ("missing.mp4",),
                "warehouse": ("missing.mp4", "missing2.mp4"), "timeout": ("timeout.mp4", "fixture.mp4"),
                "resume": ("fixture.mp4",), "cancel": ("timeout.mp4",), "aggregate": ("fixture.mp4",)}

    def reply(self, body, status=200):
        self.write_bytes(json.dumps(body).encode(), "application/json", status)

    def media(self):
        media = self.server.media.read_bytes()
        header = self.headers.get("Range")
        start, end = 0, len(media) - 1
        if header:
            match = re.fullmatch(r"bytes=(\d+)-(\d*)", header)
            if not match or int(match[1]) >= len(media):
                return self.reply({}, 416)
            start = int(match[1])
            if match[2]:
                end = min(int(match[2]), end)
        self.send_response(206 if header else 200)
        self.send_header("Content-Type", "video/mp4")
        self.send_header("Accept-Ranges", "bytes")
        if header:
            self.send_header("Content-Range", f"bytes {start}-{end}/{len(media)}")
        self.send_header("Content-Length", str(end - start + 1))
        self.end_headers()
        try:
            self.wfile.write(media[start:end + 1])
        except (BrokenPipeError, ConnectionResetError):
            pass

    def write_bytes(self, data, content_type, status):
        self.send_response(status)
        self.send_header("Content-Type", content_type)
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        try:
            self.wfile.write(data)
        except (BrokenPipeError, ConnectionResetError):
            pass


if __name__ == "__main__":
    cli = ArgumentParser()
    cli.add_argument("--media", type=Path, required=True)
    cli.add_argument("--crawler", type=Path)
    cli.add_argument("--port", type=int, default=8877)
    cli.add_argument("--base", default="http://10.0.2.2:8877")
    args = cli.parse_args()
    server = ThreadingHTTPServer(("0.0.0.0", args.port), Handler)
    server.base = args.base
    server.media = args.media
    server.crawler = args.crawler
    server.serve_forever()
