"""Adapter for the reviewed, loopback-only Java Spider host."""
import json
import re
from urllib.request import urlopen
from t4_adapter import T4Client

class SpiderClient(T4Client):
    def __init__(self,source,opener=urlopen):
        key=source["site_key"]
        if not re.fullmatch(r"[A-Za-z0-9_-]{1,64}",key):
            raise ValueError("invalid site key")
        super().__init__({"authorized":source.get("authorized"),
                          "api":"http://127.0.0.1:9978/api/spider/"+key},opener)
    def home(self):
        doc=self.request(do="home",filter=1)
        if not isinstance(doc,dict) or not isinstance(doc.get("class"),list):
            raise ValueError("invalid Spider home")
        return doc
    def category(self,tid,page=1,filters=None):
        return self.listing(self.request(do="category",tid=tid,pg=page,filter=1,
                            extend=json.dumps(filters or {},ensure_ascii=False)))
    def detail(self,item_id):
        rows=self.listing(self.request(do="detail",ids=item_id))
        matched=[r for r in rows if str(r.get("vod_id"))==str(item_id)]
        if len(matched)!=1:
            raise ValueError("detail ID mismatch")
        return matched[0]
    def search(self,keyword,page=1):
        return self.listing(self.request(do="search",key=keyword,quick=0,pg=page))
    def request(self,**params):
        # Reuse T4's validated direct-media play response handling.
        if "play" in params:
            params={"do":"player","flag":params["flag"],"id":params["play"]}
        return super().request(**params)
