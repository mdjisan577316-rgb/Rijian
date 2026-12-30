"""从工程根目录运行。仅用本地 Chromium、合成内容和工程演示图。"""
from pathlib import Path
from playwright.sync_api import sync_playwright
import hashlib, base64, json, shutil

script = next(Path("androidApp/src").rglob("LegacyReader.kt")).read_text().split('private val readerScript = """')[1].split('"""')[0]
photo = Path("shared/src/commonMain/composeResources/files/journal0.jpg").read_bytes()
path = "photos/" + hashlib.sha256(photo).hexdigest() + ".jpg"
book = json.dumps(dict(version=1, bills=[dict(id="a", amount=1234)], tasks=[],
                       journal=[dict(id="pic", image=path, imageBytes=len(photo))]))
with sync_playwright() as playwright:
    browser = playwright.chromium.launch(executable_path=shutil.which("chromium"))
    page = browser.new_page()
    page.route("**/*", lambda route: route.fulfill(content_type="text/html", body="<html></html>"))
    page.goto("https://appassets.androidplatform.net/index.html")
    page.evaluate("""([book, key, bytes]) => new Promise((resolve,reject)=>{
      localStorage.setItem('rijian-v1',book);
      let req=indexedDB.open('rijian-private-media',1);
      req.onupgradeneeded=()=>req.result.createObjectStore('images');
      req.onsuccess=()=>{
        const tx=req.result.transaction('images','readwrite');
        tx.objectStore('images').put(new Uint8Array(bytes),'local/'+key);
        tx.oncomplete=()=>{req.result.close();resolve()};
        tx.onabort=reject;
      }
    })""", [book, path, list(photo)])
    def read(saved=None):
        return page.evaluate("""saved=>new Promise(resolve=>{
          const owner='local';let out='';
          const Legacy={source:()=>saved,append:x=>{out+=x;return true},
            absent:()=>resolve('absent'),fail:()=>resolve('failed'),finish:()=>resolve(JSON.parse(out))};
        """ + script + "})", saved)
    for raw in (None, book):
        result = read(raw)
        assert result["owner"] == "local"
        assert result["snapshot"]["bills"][0]["amount"] == 1234
        assert base64.b64decode(result["snapshot"]["journal"][0]["image"].split(",")[1]) == photo
    assert read(book.replace(path, "photos/" + "0"*64 + ".jpg")) == "failed"
    assert read("{") == "failed"
    assert read('{"owner":"other"}') == "failed"
    assert page.evaluate("localStorage.getItem('rijian-v1')") == book
    assert read()["snapshot"]["bills"][0]["amount"] == 1234
    print("Legacy browser OK", len(photo), path)
    browser.close()
