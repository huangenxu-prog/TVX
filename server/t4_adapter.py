"""T4 protocol client for operator-approved providers; no script execution or media relay."""
import argparse
import base64
import json
from pathlib import Path
from urllib.parse import parse_qsl,urlencode,urlsplit,urlunsplit
from urllib.request import Request,urlopen
import tvx

class T4Client:
    def __init__(self,source,opener=urlopen):
        if source.get("authorized") is not True:
            raise ValueError("provider authorization required")
        self.base=urlsplit(source["api"])
        if self.base.scheme not in ("http","https") or not self.base.hostname or self.base.username or self.base.password or self.base.fragment:
            raise ValueError("invalid API")
        self.extend=source.get("extend")
        self.opener=opener

    def request(self,**params):
        query=dict(parse_qsl(self.base.query,keep_blank_values=True))
        query.update(params)
        if self.extend is not None:
            query["extend"]=self.extend if isinstance(self.extend,str) else json.dumps(self.extend,ensure_ascii=False)
        url=urlunsplit((self.base.scheme,self.base.netloc,self.base.path,urlencode(query),""))
        req=Request(url,headers={"User-Agent":"TVX/1.0","Accept":"application/json"})
        with self.opener(req,timeout=getattr(self,"timeout",15)) as response:
            raw=response.read(tvx.LIMIT+1)
        if len(raw)>tvx.LIMIT:
            raise ValueError("response too large")
        doc=json.loads(raw)
        if not isinstance(doc,(dict,list)) or isinstance(doc,dict) and doc.get("error"):
            raise ValueError("provider error")
        return doc

    @staticmethod
    def listing(doc):
        rows=doc if isinstance(doc,list) else doc.get("list")
        if not isinstance(rows,list) or any(not isinstance(x,dict) for x in rows):
            raise ValueError("invalid T4 list")
        return rows

    def home(self):
        doc=self.request(filter="true")
        if not isinstance(doc,dict) or not isinstance(doc.get("class"),list):
            raise ValueError("invalid home response")
        return doc

    def category(self,tid,page=1,filters=None):
        ext=base64.b64encode(json.dumps(filters or {},ensure_ascii=False).encode()).decode()
        return self.listing(self.request(ac="list",t=tid,pg=page,ext=ext))

    def detail(self,item_id):
        rows=self.listing(self.request(ac="detail",ids=item_id))
        matched=[row for row in rows if str(row.get("vod_id"))==str(item_id)]
        if len(matched)!=1:
            raise ValueError("detail ID mismatch")
        return matched[0]

    def search(self,keyword,page=1):
        return self.listing(self.request(wd=keyword,quick=0,pg=page))

    @staticmethod
    def episodes(detail):
        groups=str(detail.get("vod_play_from") or "").split("$$$")
        lists=str(detail.get("vod_play_url") or "").split("$$$")
        if len(groups)!=len(lists) or any(not g for g in groups):
            raise ValueError("invalid playback groups")
        out=[]
        for flag,entries in zip(groups,lists):
            for entry in entries.split("#"):
                name,sep,play_id=entry.partition("$")
                if sep and name and play_id:
                    out.append({"name":name,"flag":flag,"play_id":play_id})
        return out

    def play(self,flag,play_id):
        doc=self.request(play=play_id,flag=flag)
        if not isinstance(doc,dict):
            raise ValueError("invalid play response")
        # Only provider-authorized direct media. No web player, sniffing, DRM, or relay.
        if str(doc.get("parse",0))!="0" or str(doc.get("jx",0))!="0":
            raise ValueError("external parser required")
        url=tvx.media_url(doc["url"])
        path=urlsplit(url).path.lower()
        fmt="hls" if path.endswith(".m3u8") else "mp4" if path.endswith(".mp4") else None
        if not fmt:
            raise ValueError("unsupported direct media format")
        headers=doc.get("header",doc.get("headers",{})) or {}
        if isinstance(headers,str):
            headers=json.loads(headers)
        if not isinstance(headers,dict):
            raise ValueError("invalid headers")
        # Do not forward authentication tokens or cookies from a provider.
        allowed={}
        for k,v in headers.items():
            if not isinstance(k,str) or not isinstance(v,str) or any(c in k+v for c in "\r\n"):
                raise ValueError("invalid header")
            if k.lower() not in ("user-agent","referer","origin","accept"):
                raise ValueError("unsupported playback header")
            allowed[k]=v
        return {"url":url,"format":fmt,"headers":allowed,"expires_at":int(doc.get("expires_at") or 0)}

def main():
    p=argparse.ArgumentParser()
    p.add_argument("config",type=Path)
    p.add_argument("action",choices=("home","category","detail","search","play"))
    p.add_argument("value",nargs="?",default="")
    p.add_argument("--flag",default="")
    a=p.parse_args()
    c=T4Client(json.loads(a.config.read_text(encoding="utf-8")))
    if a.action=="home": result=c.home()
    elif a.action=="category": result=c.category(a.value)
    elif a.action=="detail": result=c.detail(a.value)
    elif a.action=="search": result=c.search(a.value)
    else: result=c.play(a.flag,a.value)
    print(json.dumps(result,ensure_ascii=False))

if __name__=="__main__":
    main()
