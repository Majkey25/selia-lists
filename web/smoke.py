"""End-to-end smoke test for the built web app. Uses only synthetic files."""
import io, os, threading
from functools import partial
from pathlib import Path
from http.server import SimpleHTTPRequestHandler,ThreadingHTTPServer
from playwright.sync_api import sync_playwright,expect
from reportlab.pdfgen import canvas
from PIL import Image
BASE=Path(__file__).resolve().parent
class Quiet(SimpleHTTPRequestHandler):
    # Keep connections open while the offline reader caches its PDF fonts and maps.
    protocol_version = 'HTTP/1.1'
    def handle(self):
        try:
            super().handle()
        except (ConnectionResetError, ConnectionAbortedError, BrokenPipeError):
            # Closing the browser can reset an idle connection on Windows.
            pass
    def log_message(self,*args): pass
class ReaderServer(ThreadingHTTPServer):
    request_queue_size = 128
def sample(name,count):
    b=io.BytesIO(); c=canvas.Canvas(b)
    for n in range(count):
        c.drawString(40,700,f'Synthetic document {name} - {n+1}'); c.showPage()
    c.save()
    return {'name':name+'.pdf','mimeType':'application/pdf','buffer':b.getvalue()}
def picture(color):
    b=io.BytesIO()
    Image.new("RGB",(500,760),color).save(b,"JPEG")
    return {'name':color+'.jpg','mimeType':'image/jpeg','buffer':b.getvalue()}
def open_note(p):
    p.locator('#extras').evaluate('e=>e.open=true')
    p.locator('#notebtn').click()
    return p.locator('#note')
def check_pen_takeover(p):
    points = p.locator('#ink').evaluate("""ink => {
      const {left, top, width, height} = ink.getBoundingClientRect();
      const send = (type, pointerType, pointerId, x) => ink.dispatchEvent(new PointerEvent(type, {
        pointerType, pointerId, clientX: left + width*x, clientY: top + height/2
      }));
      // Synthetic pointer IDs cannot use native capture.
      ink.setPointerCapture = () => {};
      try {
        send('pointerdown', 'touch', 41, .1);
        send('pointermove', 'touch', 41, .2);
        send('pointerdown', 'pen', 42, .5);
        send('pointercancel', 'touch', 41, .3);
        send('pointermove', 'pen', 42, .6);
        send('pointerup', 'pen', 42, .7);
        const saved = ink.firstElementChild;
        send('pointerdown', 'pen', 43, .2);
        send('pointermove', 'pen', 43, .3);
        const preview = ink.lastElementChild;
        send('pointermove', 'pen', 43, .4);
        send('pointerup', 'pen', 43, .5);
        if (ink.firstElementChild !== saved || ink.lastElementChild !== preview)
          throw Error('Drawing replaced a saved stroke or its preview');
        send('pointerdown', 'pen', 44, .6);
        send('pointermove', 'pen', 44, .7);
        send('lostpointercapture', 'pen', 44, .8);
        if (ink.firstElementChild !== saved || ink.lastElementChild !== preview)
          throw Error('Lost pointer capture changed saved ink');
        return Array.from(ink.querySelectorAll('polyline'), line =>
          Array.from(line.points, point => Math.round(point.x / 100)));
      } finally { delete ink.setPointerCapture; }
    }""")
    assert points == [[5, 6, 7], [2, 3, 4, 5]], points
    p.locator('#undo').click()
    expect(p.locator('#ink polyline')).to_have_count(1)
    p.locator('#undo').click()
    expect(p.locator('#ink polyline')).to_have_count(0)
def check_legacy(p, atlas):
    # The previous reader allowed more than 48 MiB across multiple scores.
    # Select the small part and leave the other blobs untouched.
    import base64
    p.evaluate("""payload => Promise.race([(async () => {
      const req = indexedDB.open('selialists-web-v1', 1);
      req.onupgradeneeded = () => {
        for (const name of ['scores','files','sets']) req.result.createObjectStore(name,{keyPath:'id'});
      };
      const db = await new Promise((ok,no) => {req.onsuccess=()=>ok(req.result);req.onerror=no});
      const tx = db.transaction(['scores','files','sets'],'readwrite');
      const sample = new Blob([Uint8Array.from(atob(payload), c=>c.charCodeAt(0))]);
      const big = new Blob([new Uint8Array(24*1024*1024)]);
      for (const id of ['a','b','c']) {
        tx.objectStore('scores').put({id,name:'Legacy '+id,notes:{1:'soft'}});
        tx.objectStore('files').put({id,blob:id==='c'?sample:big});
      }
      tx.objectStore('sets').put({id:'s',name:'Legacy set',items:['a','c','c']});
      await new Promise((ok,no) => {tx.oncomplete=ok;tx.onabort=no});
      db.close();
    })(), new Promise((_,no)=>setTimeout(()=>no(Error("IndexedDB fixture timed out")),30000))])""",
               base64.b64encode(atlas['buffer']).decode())
    p.locator('#legacy').evaluate('e=>e.closest("details").open=true')
    p.locator('#legacy').click()
    expect(p.locator('#legacy-parts button')).to_have_count(2)
    p.locator('#legacy-parts button').last.click()
    expect(p.locator('#library')).to_contain_text('Legacy c')
    with p.expect_download() as migrated: p.locator('#backup').click()
    import json
    backup = json.loads(Path(migrated.value.path()).read_bytes())
    assert migrated.value.suggested_filename == 'codacue-backup.json'
    assert backup['format'] == 'selia-lists-web-1'
    assert backup['scores'][-1]['notes']['1']=='soft'
    assert backup['sets'][-1]['items']==[backup['scores'][-1]['id']]*2

def main():
    server=ReaderServer(('127.0.0.1',0),partial(Quiet,directory=str(BASE/'dist')))
    threading.Thread(target=server.serve_forever,daemon=True).start()
    try:
        with sync_playwright() as pw:
            b=pw.webkit.launch() if os.environ.get('WEBKIT') else pw.chromium.launch(executable_path=os.environ.get('CHROMIUM') or None)
            ctx=b.new_context(viewport={'width':390,'height':844},is_mobile=True,has_touch=True)
            p=ctx.new_page();errors=[];p.on('pageerror',lambda e: errors.append(str(e)))
            p.set_default_timeout(30000)
            expect.set_options(timeout=30000)
            requests=[]
            p.on("request", lambda r: requests.append((r.method,r.url)))
            p.goto('http://127.0.0.1:'+str(server.server_port)+'/')
            expect(p.locator('#status')).to_have_text('Připraveno offline',timeout=45000)
            p.locator('#import').set_input_files({'name':'Broken.pdf','mimeType':'application/pdf','buffer':b'broken'})
            expect(p.locator('#message')).to_contain_text('Broken.pdf')
            p.locator('#gallery').set_input_files({'name':'Broken.png','mimeType':'image/png','buffer':b'broken'})
            expect(p.locator('#message')).to_contain_text('Fotky nejdou')
            atlas=sample('Atlas',2); p.locator('#import').set_input_files([atlas,sample('Bridge',1)])
            expect(p.locator('#message')).to_have_text('Přidáno: 2.',timeout=30000)
            p.locator('#sets-tab').click(); p.get_by_role('textbox',name='Název setlistu').fill('Rehearsal')
            p.get_by_text('Vytvořit',exact=True).click()
            for title in ['Atlas','Bridge']:
                p.locator('#score-choice').select_option(label=title);p.locator('#add-score button').click()
                expect(p.locator('#tracks')).to_contain_text(title)
            p.locator('#play').click();expect(p.locator('#counter')).to_have_text('1 / 2 · skladba 1/2')
            open_note(p).fill('Opening cue')
            p.locator('#next').click()
            expect(p.locator('#counter')).to_have_text('2 / 2 · skladba 1/2')
            expect(open_note(p)).to_have_value('')
            p.locator('#prev').click()
            expect(p.locator('#counter')).to_have_text('1 / 2 · skladba 1/2')
            expect(open_note(p)).to_have_value('Opening cue')
            p.locator("#track").select_option("1")
            expect(p.locator('#song-name')).to_have_text("Bridge")
            expect(open_note(p)).to_have_value('')
            p.locator('#note').fill('Bridge cue')
            p.locator("#track").select_option("0")
            expect(p.locator('#counter')).to_have_text('1 / 2 · skladba 1/2')
            expect(p.locator('#note')).to_have_value('Opening cue')
            p.locator('#extras').evaluate('e=>e.open=false')
            p.locator('#pen').click()
            check_pen_takeover(p)
            box=p.locator('#ink').bounding_box()
            p.mouse.move(box['x']+20,box['y']+25);p.mouse.down();p.mouse.move(box['x']+88,box['y']+42,steps=6);p.mouse.up()
            expect(p.locator('#ink polyline')).to_have_count(1)
            p.locator('#extras summary').click()
            with p.expect_download() as marked:p.locator('#copy').click()
            assert marked.value.suggested_filename.endswith('.png')
            with p.expect_download() as markedpdf:p.locator('#marked-pdf').click()
            import pymupdf
            pdf=pymupdf.open(markedpdf.value.path())
            assert len(pdf)==2 and pdf[0].get_images()
            pix=pdf[0].get_pixmap(); raw=pix.samples
            assert any(raw[i]>110 and raw[i+1]<110 and raw[i+2]<110 and raw[i]-raw[i+1]>60 for i in range(0,len(raw)-2,3))
            pdf.close()
            expect(p.locator('#close-read')).to_be_enabled()
            p.screenshot(path=os.environ['LISTS_SCREENSHOT']) if os.environ.get('LISTS_SCREENSHOT') else None
            p.locator('#stage').click();expect(p.locator('#stage')).to_have_text('Opustit pódium')
            p.locator('#stage').click()
            p.locator('#next').click();expect(p.locator('#counter')).to_have_text('2 / 2 · skladba 1/2')
            open_note(p).fill('Practice this transition')
            p.set_viewport_size({'width':480,'height':610})
            width = p.locator('#reader').evaluate('reader => reader.clientWidth')
            expect(p.locator('#page')).to_have_attribute('style', f'width: {width}px;')
            expect(p.locator('#note')).to_be_visible()
            expect(p.locator('#note')).to_have_value('Practice this transition')
            p.locator('#save-note').click()
            expect(p.locator('#message')).to_contain_text('uložena')
            p.keyboard.press('PageDown');expect(p.locator('#song-name')).to_have_text('Bridge');expect(p.locator('#next')).to_be_disabled()
            expect(p.locator('#note')).to_have_value('Bridge cue')
            p.keyboard.press('PageUp');expect(p.locator('#counter')).to_have_text('2 / 2 · skladba 1/2')
            expect(open_note(p)).to_have_value('Practice this transition')
            p.locator('#extras').evaluate('(e)=>e.open=true')
            with p.expect_download() as download: p.locator('#export').click()
            assert download.value.suggested_filename=='Atlas.pdf' and Path(download.value.path()).read_bytes()==atlas['buffer']
            p.locator('#note').fill('Revised before closing')
            p.locator('#close-read').click()
            p.locator('#close-edit').click()
            with p.expect_download() as saved: p.locator('#backup').click()
            assert not p.evaluate("indexedDB.databases().then(d=>d.some(x=>x.name==='selialists-web-v1'))")
            ctx.set_offline(True);p.reload()
            expect(p.locator('#library .empty')).to_be_visible()
            expect(p.locator('#library .row')).to_have_count(0)
            p.locator('#restore').set_input_files(saved.value.path())
            expect(p.locator('#library')).to_contain_text('Atlas')
            p.locator('#library .row').filter(has_text='Atlas').get_by_text('Číst',exact=True).click()
            expect(p.locator('#page')).to_be_visible();expect(p.locator('#counter')).to_have_text('2 / 2')
            expect(open_note(p)).to_have_value('Revised before closing')
            p.locator('#close-read').click()
            p.locator('#restore').set_input_files(saved.value.path())
            expect(p.locator('#message')).to_contain_text('Obnovená')
            expect(p.locator('#library .row')).to_have_count(4)
            p.set_viewport_size({'width':1024,'height':768})
            p.locator('#library .row').first.get_by_text('Číst',exact=True).click()
            expect(p.locator('#counter')).to_have_text('2 / 2');expect(p.locator('#close-read')).to_be_enabled();p.wait_for_timeout(400);expect(p.locator('#close-read')).to_be_enabled();p.locator('#extras').evaluate('(e)=>e.open=true');p.locator('#jump').fill('1');p.locator('#go').click()
            expect(p.locator('#ink polyline')).to_have_count(1)
            p.locator('#close-read').click()
            p.locator('#gallery').set_input_files([picture('blue'),picture('green')])
            expect(p.locator('#library .row')).to_have_count(5)
            p.locator('#library .row').filter(has_text='blue').get_by_text('Číst',exact=True).click()
            expect(p.locator('#song-name')).to_have_text('blue')
            expect(p.locator('#counter')).to_have_text('1 / 2')
            def pixel():
                return p.locator('#page').evaluate('c=>Array.from(c.getContext("2d").getImageData(20,20,1,1).data)')
            assert pixel()[2]>200,pixel()
            p.locator('#next').click()
            expect(p.locator('#counter')).to_have_text('2 / 2')
            assert pixel()[1]>100,pixel()
            p.locator('#close-read').click()
            p.locator('#camera').set_input_files(picture("red"))
            expect(p.locator('#library .row')).to_have_count(6)
            p.locator('#restore').set_input_files({"name":"bad.json","mimeType":"application/json","buffer":b'{}'})
            expect(p.locator('#message')).to_contain_text("nepodařilo")
            expect(p.locator('#library .row')).to_have_count(6)
            ctx.set_offline(False)
            if os.name == 'nt' and os.environ.get('WEBKIT'):
                # Windows WebKit cannot finish creating the legacy IndexedDB Blob fixture.
                print('Skipped legacy Blob fixture on Windows WebKit. Run Chromium for this migration.')
                p.locator('#legacy').evaluate('e=>e.closest("details").open=true')
                p.locator('#legacy').click()
                expect(p.locator('#message')).to_contain_text('Původní data se nezměnila')
                expect(p.locator('#library .row')).to_have_count(6)
            else:
                check_legacy(p, atlas)
            assert all(method=='GET' and url.startswith(('blob:', 'data:', 'http://127.0.0.1:')) for method,url in requests)
            assert not errors, errors
            b.close();print('Passed: import, setlists, rendering, turns, notes across navigation and restore, pen takeover, exports, photos and rejected input.')
    finally: server.shutdown();server.server_close()
if __name__=='__main__':main()


