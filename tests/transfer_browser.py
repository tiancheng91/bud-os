"""Optional offline UI smoke. Install Python Playwright and Chromium first."""
import os
from pathlib import Path
import shutil
import subprocess
from tempfile import TemporaryDirectory
import time

from playwright.sync_api import sync_playwright, expect

ROOT = Path(__file__).resolve().parents[1]
SCREENSHOTS = os.environ.get('BUD_SCREENSHOTS')


def capture(page, name):
    assert page.evaluate("document.documentElement.scrollWidth <= innerWidth")
    if SCREENSHOTS:
        page.screenshot(path=f"{SCREENSHOTS}/{name}.png", full_page=True)


def smoke(folder, url, code):
    with sync_playwright() as pw:
        browser = pw.chromium.launch(executable_path=os.environ.get('CHROMIUM_BIN') or shutil.which('chromium'), headless=True)
        page = browser.new_page(viewport={'width': 1280, 'height': 820})
        errors = []
        page.on("pageerror", lambda e: errors.append(str(e)))
        page.set_default_timeout(6000)
        page.goto(url)
        capture(page, "pair")
        page.set_viewport_size({'width': 360, 'height': 740})
        capture(page, "pair-phone")
        assert len(code)==4 and code.isdigit()
        page.locator("#code").press_sequentially(code)
        page.click("#connect")
        expect(page.locator('#workspace')).to_be_visible()
        capture(page, "connected-phone")
        page.set_viewport_size({'width': 1280, 'height': 820})
        page.click('[data-cat="music"]')
        page.set_input_files('#files', [dict(name=n, mimeType='audio/mpeg', buffer=b'offline')
                                        for n in ['one.mp3', 'retry.mp3', 'cover.jpg']])
        expect(page.locator('#message')).to_contain_text("跳过 1")
        album = folder/'睡前音乐'/'第一辑'
        album.mkdir(parents=True)
        (album/'星星.wav').write_bytes(b'not a real audio file')
        page.set_input_files('#directory',folder/'睡前音乐')
        expect(page.locator('#jobs li')).to_have_count(3)
        page.click('[data-cat="story"]')
        page.evaluate("""() => {
          const data = new DataTransfer()
          data.items.add(new File(['test'], '小鹿.ogg'))
          document.querySelector('#drop').dispatchEvent(new DragEvent('drop', {dataTransfer: data, bubbles: true}))
        }""")
        expect(page.locator('#jobs li')).to_have_count(4)
        capture(page, "queue")
        page.click("#send")
        expect(page.locator('#send')).to_have_text("重试失败项")
        expect(page.locator('#jobs .done')).to_have_count(3)
        page.click('#send')
        expect(page.locator('#jobs .done')).to_have_count(4)
        expect(page.locator('#total')).to_contain_text('100%')
        page.click('#reload')
        expect(page.locator('#rows li')).to_have_count(5)
        expect(page.locator('#rows')).to_contain_text('music/睡前音乐/第一辑/星星.wav')
        expect(page.locator('#rows')).to_contain_text('story/小鹿.ogg')
        page.locator("#search").press_sequentially("星星")
        expect(page.locator('#rows li')).to_have_count(1)
        page.set_viewport_size({'width':320, 'height':640})
        capture(page,"done-phone")
        page.click('#clear')
        expect(page.locator('#queue')).to_be_hidden()
        # Exercise Chromium's native directory drag, not just the directory picker.
        page.set_viewport_size({'width': 1080, 'height': 780})
        drop = page.locator('#drop')
        drop.scroll_into_view_if_needed()
        box = drop.bounding_box()
        cdp = page.context.new_cdp_session(page)
        payload = dict(items=[],files=[str(folder/'睡前音乐')],dragOperationsMask=1)
        for event in ('dragEnter', 'dragOver', 'drop'):
            cdp.send('Input.dispatchDragEvent', dict(type=event, x=box['x']+35, y=box['y']+25, data=payload))
        expect(page.locator('#jobs')).to_contain_text('睡前音乐/第一辑/星星.wav')
        # Cancel a real in-flight file upload without touching the saved rows.
        page.set_input_files('#files', dict(name='cancel.m4a',mimeType='audio/mp4',buffer=b'0'*512000))
        expect(page.locator('#jobs li')).to_have_count(2)
        cdp.send('Network.enable')
        cdp.send('Network.emulateNetworkConditions', dict(offline=False,latency=40,
                                                        downloadThroughput=10**6,uploadThroughput=50000))
        page.click('#send')
        expect(page.locator('#jobs li').last.locator('progress')).to_have_js_property('value',0)
        page.wait_for_function("() => document.querySelector('#jobs li:last-child progress').value > 0")
        page.click('#stop')
        expect(page.locator('#jobs li').last).to_contain_text('已取消')
        expect(page.locator('#send')).to_be_visible()
        assert not errors, errors
        browser.close()


with TemporaryDirectory() as tmp:
    folder = Path(tmp)
    ready = folder/'session'
    proc = subprocess.Popen(['go','test','-run','^TestBrowserServer$','-count=1','./transfer'],
                            cwd=ROOT/'agent',env=dict(os.environ,BUD_BROWSER_FIXTURE=str(ready)))
    try:
        for _ in range(400):
            if ready.exists() and len(ready.read_text().split())==2:
                break
            assert proc.poll() is None, 'test server exited'
            time.sleep(.1)
        smoke(folder,*ready.read_text().split())
    finally:
        ready.unlink(missing_ok=True)
        assert proc.wait(timeout=12)==0
    print("PASS browser login, multi-file, directory picker and drag, retry, progress, cancel, search, mobile")
