"""Reproducible, isolated media acceptance. No production state or default live stations."""

import argparse
import json
import os
import sys
import tempfile
import threading
from contextlib import ExitStack
from pathlib import Path
from urllib.parse import urlencode
from urllib.request import urlopen
import tvx
import verify
import sync
import live


def fixture_error(request, address):
    # Range readers close the connection once their requested sample is complete.
    if not isinstance(sys.exc_info()[1], (BrokenPipeError, ConnectionResetError)):
        raise


def start(stack, server):
    if hasattr(server, "media_dir"):
        server.handle_error = fixture_error
    threading.Thread(target=server.serve_forever, daemon=True).start()
    stack.callback(server.server_close)
    stack.callback(server.shutdown)
    return "http://127.0.0.1:%d" % server.server_port


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--fixtures", type=Path)
    parser.add_argument("--open-films", action="store_true")
    parser.add_argument(
        "--live-list", type=Path, help="operator-approved local M3U for testing"
    )
    parser.add_argument("--seconds", type=int, default=10)
    args = parser.parse_args()
    if (
        not (args.fixtures or args.open_films or args.live_list)
        or not 3 <= args.seconds <= 300
    ):
        parser.error("select a test and a duration of 3-300 seconds")
    with ExitStack() as stack:
        d = Path(stack.enter_context(tempfile.TemporaryDirectory()))
        tvx.DB = str(d / "lab.sqlite3")
        os.environ["TVX_VERIFIED_ONLY"] = "1"
        base = start(stack, tvx.ThreadingHTTPServer(("127.0.0.1", 0), tvx.Handler))

        def get(path, **params):
            with urlopen(base + path + "?" + urlencode(params), timeout=12) as r:
                return json.load(r)

        if args.fixtures:
            sys.path.insert(
                0, str(Path(__file__).resolve().parents[1] / "android/client")
            )
            import mock_gateway

            primary = mock_gateway.make_server("127.0.0.1", 0, "", args.fixtures)
            media = start(stack, primary)
            backup = start(
                stack, mock_gateway.make_server("127.0.0.1", 0, "", args.fixtures)
            )
            for ext in ("mp4", "m3u8"):
                tvx.refresh(
                    "fixture_" + ext,
                    [
                        dict(
                            id=ext,
                            title="fixture-" + ext,
                            kind="movie",
                            episodes=[dict(name="正片", url=media + "/fixture." + ext)],
                        )
                    ],
                )
            tvx.refresh(
                "fault",
                [
                    dict(
                        id="dual",
                        title="fault",
                        kind="movie",
                        episodes=[
                            dict(name="正片", url=media + "/fixture.mp4"),
                            dict(name="正片", url=backup + "/fixture.mp4", priority=1),
                        ],
                    )
                ],
            )
        if args.open_films:
            sync.refresh_one(
                dict(id="blender_official", format="blender", authorized=True), d
            )
        if args.live_list:
            live.ingest(dict(id="lab", authorized=True, location=str(args.live_list)))
        failed = verify.run()
        rows = get("/v1/catalog")["items"]
        assert get("/health")["items"] == len(rows)
        for row in rows:
            k = row["id"]
            assert row in get("/v1/catalog", q=row["title"])["items"]
            assert row == get("/v1/detail", id=k)["item"]
            episodes = get("/v1/episodes", id=k)["episodes"]
            assert episodes
            for episode in episodes:
                offers = get("/v1/play", id=k, episode=episode)["offers"]
                assert offers
                for i, doc in enumerate(offers):
                    if i:
                        excluded = ",".join(x["offer_id"] for x in offers[:i])
                        retry = get(
                            "/v1/play", id=k, episode=episode, failed_offer_ids=excluded
                        )["offers"]
                        assert doc == retry[0]
                    print(
                        row["title"],
                        episode,
                        i,
                        verify.decode(doc, args.seconds, seek=12),
                        flush=True,
                    )
        if args.fixtures:
            # Remove the primary file from a private server by stopping that listener.
            k = get("/v1/catalog", q="fault")["items"][0]["id"]
            first, second = get("/v1/play", id=k, episode="正片")["offers"]
            primary.shutdown()
            primary.server_close()
            try:
                verify.decode(first, 3)
            except ValueError as exc:
                if str(exc) != "decode":
                    raise
            else:
                raise AssertionError("primary still reachable")
            retry = get(
                "/v1/play", id=k, episode="正片", failed_offer_ids=first["offer_id"]
            )["offers"]
            assert retry == [second]
            print("fault recovery", verify.decode(second, 5, seek=12), flush=True)
        channels = get("/v1/live")["channels"]
        for channel in channels * 2:
            doc = get("/v1/live/play", id=channel["id"])["offers"][0]
            print(channel["name"], verify.decode(doc, args.seconds), flush=True)
        return failed


if __name__ == "__main__":
    raise SystemExit(main())
