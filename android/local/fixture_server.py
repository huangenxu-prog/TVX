"""Synthetic, owned test media only; exercises the actual device-side JS runtime."""
import json
import sys
from pathlib import Path
sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "client"))
from mock_gateway import Handler, ITEMS, CHANNELS, ThreadingHTTPServer

class LocalFixture(Handler):
    def do_GET(self):
        base=self.server.media_base
        if self.path=="/config.json":
            return self.reply({"sites":[{"key":"fixture","name":"Synthetic fixture","type":3,"api":base+"/fixture.js","searchable":1}],"lives":[{"name":"Synthetic channels","type":0,"url":base+"/live.txt"}]})
        if self.path=="/live.txt":
            # All channels are synthetic video, including the test default label.
            return self.send_text("测试,#genre#\n"+"\n".join(x["name"]+","+base+"/fixture.m3u8" for x in CHANNELS),"text/plain")
        if self.path=="/fixture.js":
            rows=[]
            for i,x in enumerate(ITEMS,1):
                rows.append({"vod_id":str(i),"vod_name":x["title"],"vod_pic":base+f"/poster-{(i-1)%8+1}.png","vod_year":"2026","vod_content":x["description"],"type_name":{"movie":"电影","series":"电视剧","show":"综艺"}[x["kind"]]})
            script="const rows="+json.dumps(rows,ensure_ascii=False)+"; const base="+json.dumps(base)+";\n"
            script+="""
const classes=[{type_id:"电影",type_name:"电影"},{type_id:"电视剧",type_name:"电视剧"},{type_id:"综艺",type_name:"综艺"}];
function pack(list){return JSON.stringify({list,total:list.length,pagecount:1,page:1});}
function detail(id){
  const v=rows.find(x=>x.vod_id===id);
  if(!v)return pack([]);
  let flags=["direct","backup"],episodes=["正片"];
  if(id==="2")episodes=["第1集","第2集"];
  let links=flags.map((f,i)=>episodes.map(e=>e+"$"+base+(id==="2"&&i===0?"/missing.mp4":i===0?"/fixture.mp4":"/fixture.m3u8")).join("#"));
  return pack([{...v,vod_play_from:flags.join("$$$"),vod_play_url:links.join("$$$")}]);
}
export default {
  init(){}, home(){return JSON.stringify({class:classes,list:rows,total:rows.length,pagecount:1});},
  homeVod(){return pack(rows);}, category(tid){return pack(rows.filter(x=>x.type_name===tid));},
  search(q){return pack(rows.filter(x=>x.vod_name.includes(q)));},
  detail, play(flag,id){return JSON.stringify({parse:0,jx:0,url:id});}
};
"""
            return self.send_text(script,"application/javascript")
        return super().do_GET()
    def send_text(self,body,mime):
        b=body.encode("utf-8")
        self.send_response(200);self.send_header("Content-Type",mime+"; charset=utf-8");self.send_header("Content-Length",str(len(b)));self.end_headers();self.wfile.write(b)

if __name__=="__main__":
    import argparse
    p=argparse.ArgumentParser()
    p.add_argument("--media-dir",required=True,type=Path)
    a=p.parse_args()
    s=ThreadingHTTPServer(("127.0.0.1",8877),LocalFixture)
    s.media_base="http://10.0.2.2:8877"
    s.media_dir=a.media_dir
    s.serve_forever()
