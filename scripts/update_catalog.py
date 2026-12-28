"""Refresh the searchable CCTV catalogue. Only album metadata is packaged."""
import collections
import json
import re
import time
import urllib.parse
import urllib.request
from pathlib import Path

CHANNELS = {"电视剧":"CHAL1460955853485115", "动画片":"CHAL1460955899450127", "纪录片":"CHAL1460955924871139"}
def page(category, channel, number):
    query = urllib.parse.urlencode(dict(channelid=channel,fc=category,p=number,n=100,serviceId="tvcctv",topv=1))
    for attempt in range(3):
        try:
            with urllib.request.urlopen("https://api.cntv.cn/list/getVideoAlbumList?"+query, timeout=15) as response:
                return json.load(response)["data"]
        except Exception:
            if attempt==2: raise
            time.sleep(1+attempt)

def main():
    output = Path(__file__).resolve().parents[1]/'app/src/main/assets/cctv.json'
    extras = json.loads(Path(__file__).with_name("extra_albums.json").read_text(encoding="utf8"))
    albums = {row[1]:row for row in extras}
    for category, channel in CHANNELS.items():
        for i in range(1,201):
            data=page(category,channel,i)
            if i==1: print(category,data["total"],flush=True)
            for item in data['list']:
                if not re.fullmatch(r'VIDA[a-zA-Z0-9]+',item.get('id','')) or str(item.get("count")) in ("0","0集"):continue
                name=re.sub(r'^(?:电视剧|动画片|纪录片)?《(.*?)》$',r'\1',item['title'].strip())
                albums[item['id']]=[name,item['id'],category,str(item.get("year") or ""),item.get("image") or "",item.get('actors') or "",item.get('url') or ""]
            if i*100>=int(data['total']):break
            if not data['list']:raise ValueError("unexpected empty page")
            time.sleep(.12)
    print(collections.Counter(a[2] for a in albums.values()),flush=True)
    output.write_text(json.dumps(list(albums.values()),ensure_ascii=False,separators=(',',':')), encoding='utf8')

if __name__=='__main__':main()

