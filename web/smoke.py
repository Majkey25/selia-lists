"""Optional end-to-end smoke test: pip install playwright reportlab; set CHROMIUM if needed."""
import io, os, threading
from functools import partial
from pathlib import Path
from http.server import SimpleHTTPRequestHandler,ThreadingHTTPServer
from playwright.sync_api import sync_playwright,expect
from reportlab.pdfgen import canvas
BASE=Path(__file__).resolve().parent
class Quiet(SimpleHTTPRequestHandler):
    def log_message(self,*args): pass
def sample(name,count):
    b=io.BytesIO(); c=canvas.Canvas(b)
    for n in range(count):
        c.drawString(40,700,f'Synthetic document {name} - {n+1}'); c.showPage()
    c.save()
    return {'name':name+'.pdf','mimeType':'application/pdf','buffer':b.getvalue()}
def main():
    server=ThreadingHTTPServer(('127.0.0.1',0),partial(Quiet,directory=str(BASE/'dist')))
    threading.Thread(target=server.serve_forever,daemon=True).start()
    try:
        with sync_playwright() as pw:
            b=pw.chromium.launch(executable_path=os.environ.get('CHROMIUM') or None,args=['--no-sandbox'])
            ctx=b.new_context(viewport={'width':390,'height':844});p=ctx.new_page();errors=[];p.on('pageerror',lambda e: errors.append(str(e)))
            p.goto('http://127.0.0.1:'+str(server.server_port)+'/')
            expect(p.locator('#status')).to_have_text('Připraveno offline',timeout=45000)
            p.locator('#import').set_input_files([sample('Atlas',2),sample('Bridge',1)])
            expect(p.locator('#message')).to_have_text('Přidáno: 2.',timeout=30000)
            p.locator('#sets-tab').click(); p.get_by_role('textbox',name='Název setlistu').fill('Rehearsal')
            p.get_by_text('Vytvořit',exact=True).click()
            for title in ['Atlas','Bridge']:
                p.locator('#score-choice').select_option(label=title);p.locator('#add-score button').click()
                expect(p.locator('#tracks')).to_contain_text(title)
            p.locator('#play').click();expect(p.locator('#page')).to_be_visible(timeout=20000);expect(p.locator('#counter')).to_have_text('1 / 2 · skladba 1/2')
            p.locator('#next').click();expect(p.locator('#counter')).to_have_text('2 / 2 · skladba 1/2')
            p.locator('#notebtn').click();p.locator('#note').fill('Practice this transition');p.locator('#save-note').click()
            expect(p.locator('#message')).to_contain_text('uložena')
            p.keyboard.press('PageDown');expect(p.locator('#song-name')).to_have_text('Bridge');expect(p.locator('#next')).to_be_disabled()
            p.keyboard.press('PageUp');expect(p.locator('#counter')).to_have_text('2 / 2 · skladba 1/2')
            p.locator('#notebtn').click();expect(p.locator('#note')).to_have_value('Practice this transition')
            with p.expect_download() as download: p.locator('#export').click()
            assert download.value.suggested_filename=='Atlas.pdf'
            ctx.set_offline(True);p.reload();expect(p.locator('#library')).to_contain_text('Atlas')
            p.locator('#library .row').filter(has_text='Atlas').get_by_text('Číst',exact=True).click()
            expect(p.locator('#page')).to_be_visible();expect(p.locator('#counter')).to_have_text('2 / 2')
            assert not errors, errors
            b.close();print('Passed: local import, setlist, PDF render, page turns, notes, original download, offline reload and resume.')
    finally: server.shutdown()
if __name__=='__main__':main()

