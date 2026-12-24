"""Exercise the map route in Edge and verify real backend and AMap traffic."""

import json
import os
import queue
import subprocess
import threading
import time
import urllib.request

import websocket

FRONTEND = os.environ.get("E2E_FRONTEND_ORIGIN", "http://127.0.0.1:4174")
BACKEND = os.environ.get("E2E_BACKEND_ORIGIN", "http://127.0.0.1:8081")
PORT = int(os.environ.get("E2E_BROWSER_DEBUG_PORT", "9224"))
EDGE = os.environ.get("EDGE_EXECUTABLE", "C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe")
PROFILE = os.environ.get("E2E_BROWSER_PROFILE", os.path.join(os.environ["TEMP"], "elderly-care-e2e-map"))
PASSWORD = os.environ.get("E2E_PASSWORD", "123456")


def login(phone):
    request = urllib.request.Request(
        BACKEND + "/api/auth/login",
        data=json.dumps({"phone": phone, "password": PASSWORD}).encode("utf-8"),
        headers={"Content-Type": "application/json"},
        method="POST",
    )
    with urllib.request.urlopen(request, timeout=20) as response:
        return json.load(response)["data"]["token"]


class DevToolsPage:
    def __init__(self, url):
        self.socket = websocket.create_connection(url, timeout=15)
        self.events = queue.Queue()
        self.responses = {}
        self.next_id = 0
        self.lock = threading.Lock()
        threading.Thread(target=self._read, daemon=True).start()

    def _read(self):
        while True:
            try:
                message = json.loads(self.socket.recv())
            except Exception:
                return
            if "id" in message:
                with self.lock:
                    self.responses[message["id"]] = message
            else:
                self.events.put(message)

    def command(self, method, params=None):
        with self.lock:
            self.next_id += 1
            request_id = self.next_id
        self.socket.send(json.dumps({"id": request_id, "method": method, "params": params or {}}))
        deadline = time.monotonic() + 20
        while time.monotonic() < deadline:
            with self.lock:
                message = self.responses.pop(request_id, None)
            if message:
                if "error" in message:
                    raise RuntimeError(message["error"].get("message", method))
                return message.get("result", {})
            time.sleep(0.02)
        raise TimeoutError("DevTools command timed out: " + method)

    def evaluate(self, expression):
        result = self.command("Runtime.evaluate", {
            "expression": expression,
            "returnByValue": True,
            "awaitPromise": True,
        })
        detail = result.get("exceptionDetails")
        if detail:
            raise RuntimeError(detail.get("text", "browser evaluate failed"))
        return result.get("result", {}).get("value")

    def wait_for(self, expression, label, timeout=30):
        deadline = time.monotonic() + timeout
        while time.monotonic() < deadline:
            value = self.evaluate(expression)
            if value:
                return value
            time.sleep(0.25)
        if expression.startswith("document.querySelector('#elderMap"):
            state = self.evaluate("JSON.stringify({crumbs:[...document.querySelectorAll('.map-crumb__item')].map(x=>x.innerText),map:document.querySelector('#elderMap')?.outerHTML.slice(0,500)||''})")
            raise AssertionError("Timed out waiting for " + label + ": " + json.dumps(json.loads(state), ensure_ascii=True))
        raise AssertionError("Timed out waiting for " + label)

    def click_at(self, x, y):
        for event_type in ("mousePressed", "mouseReleased"):
            self.command("Input.dispatchMouseEvent", {
                "type": event_type, "x": x, "y": y, "button": "left", "clickCount": 1,
            })

    def close(self):
        self.socket.close()


admin_token = login("13999910001")
map_request = urllib.request.Request(BACKEND + "/api/map/elders", headers={"Authorization": "Bearer " + admin_token})
with urllib.request.urlopen(map_request, timeout=20) as response:
    elders = json.load(response)["data"]
elder = next((item for item in elders if item["id"] == 920001), None)
assert elder is not None, "E2E map elder is missing from the live database"
assert elder["address"].startswith("江西省南昌市东湖区")

edge = subprocess.Popen([
    EDGE, "--headless=new", "--disable-gpu", "--disable-extensions", "--no-first-run", "--no-default-browser-check",
    "--remote-allow-origins=*", "--remote-debugging-port=" + str(PORT),
    "--user-data-dir=" + PROFILE, "about:blank",
], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL,
   creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0))
browser_socket = None
page = None
try:
    for attempt in range(60):
        try:
            with urllib.request.urlopen("http://127.0.0.1:" + str(PORT) + "/json/version", timeout=2) as response:
                browser_info = json.load(response)
            break
        except (OSError, ValueError):
            time.sleep(0.25)
    else:
        raise RuntimeError("Edge DevTools endpoint did not start")

    browser_socket = websocket.create_connection(browser_info["webSocketDebuggerUrl"], timeout=10)
    browser_socket.send(json.dumps({"id": 1, "method": "Target.createTarget", "params": {"url": "about:blank"}}))
    while True:
        message = json.loads(browser_socket.recv())
        if message.get("id") == 1:
            target_id = message["result"]["targetId"]
            break

    page = DevToolsPage("ws://127.0.0.1:" + str(PORT) + "/devtools/page/" + target_id)
    for method in ("Page.enable", "Runtime.enable", "Network.enable", "Log.enable"):
        page.command(method)
    code = os.environ.get("VITE_AMAP_SECURITY_CODE", "")
    page.command("Page.addScriptToEvaluateOnNewDocument", {
        "source": "localStorage.setItem('token', " + json.dumps(admin_token) + ");"
        + "window._AMapSecurityConfig={securityJsCode:" + json.dumps(code) + "};",
    })
    page.command("Page.navigate", {"url": FRONTEND + "/echart/map"})
    page.wait_for("document.querySelector('.map-crumb__item')?.innerText.includes('中国')", "country map")
    page.wait_for("document.querySelectorAll('.map-label').length>0", "country labels")
    page.wait_for("performance.getEntriesByType('resource').some(x=>x.name.includes('/api/map/elders'))", "map elder request")

    map_api_responses = []
    browser_errors = []
    def capture_events(timeout=0.05):
        deadline = time.monotonic() + timeout
        while time.monotonic() < deadline:
            try:
                event = page.events.get(timeout=min(0.02, deadline - time.monotonic()))
            except queue.Empty:
                continue
            method = event.get("method", "")
            if method == "Network.responseReceived":
                response = event["params"].get("response", {})
                url = response.get("url", "")
                if "/api/map/elders" in url or "amap.com" in url or "autonavi.com" in url:
                    map_api_responses.append({"url": url.split("?", 1)[0], "status": response.get("status")})
            elif method == "Runtime.exceptionThrown":
                detail = event["params"].get("exceptionDetails", {})
                if detail.get("url", "").startswith("chrome-extension://"):
                    continue
                browser_errors.append(detail.get("exception", {}).get("description", detail.get("text", "")))

    capture_events()

    def click_label(name):
        expression = "(()=>{const e=[...document.querySelectorAll('.map-label')].find(x=>x.innerText.trim().includes(" + json.dumps(name) + "));if(!e)return false;e.click();return true})()"
        page.wait_for(expression, name + " map label click")
        capture_events()
        time.sleep(2.5)
        capture_events()

    click_label("江西省")
    page.wait_for("document.querySelectorAll('.map-crumb__item').length===2 && [...document.querySelectorAll('.map-crumb__item')].some(x=>x.innerText.includes('江西省'))", "Jiangxi level")
    page.wait_for("document.querySelectorAll('.map-label').length>0", "Jiangxi city labels")
    click_label("南昌市")
    page.wait_for("document.querySelectorAll('.map-crumb__item').length===3 && [...document.querySelectorAll('.map-crumb__item')].some(x=>x.innerText.includes('南昌市'))", "Nanchang level")
    page.wait_for("document.querySelectorAll('.map-label').length>0", "Nanchang district labels")
    click_label("东湖区")
    page.wait_for("document.querySelectorAll('.map-crumb__item').length===4", "Donghu district level")
    page.wait_for("performance.getEntriesByType('resource').some(x=>x.name.includes('webapi.amap.com/loader.js') || x.name.includes('webapi.amap.com/maps'))", "AMap script request", 25)
    page.wait_for("performance.getEntriesByType('resource').some(x=>x.name.includes('restapi.amap.com/v3/geocode/geo'))", "AMap geocoder request", 25)
    page.wait_for("performance.getEntriesByType('resource').some(x=>/webrd0|wprd0|is.autonavi.com/.test(x.name))", "AMap tile request", 25)
    page.wait_for("document.querySelectorAll('#elderMap .map-elder-dot').length>0", "elder map overlays", 25)
    time.sleep(3)
    capture_events(0.3)

    district = json.loads(page.evaluate("JSON.stringify({crumbs:[...document.querySelectorAll('.map-crumb__item')].map(x=>x.innerText.trim()),elders:document.querySelector('.map-stat__item b')?.innerText,markers:document.querySelectorAll('#elderMap .map-elder-dot').length})"))
    assert any("江西省" in value for value in district["crumbs"])
    assert any("南昌市" in value for value in district["crumbs"])
    assert any("东湖区" in value for value in district["crumbs"])
    assert int(district["elders"]) >= 1, "Selected district statistics should include the fixture elder"

    def click_button(label):
        expression = "(()=>{const e=[...document.querySelectorAll('button')].find(x=>x.innerText.trim()===" + json.dumps(label) + ");if(!e||e.disabled)return false;e.click();return true})()"
        assert page.evaluate(expression), label + " action is not enabled"
        time.sleep(1.5)
        capture_events(0.2)

    click_button("标准")
    page.wait_for("document.querySelectorAll('#elderMap .map-elder-dot').length>0", "standard map remains rendered")
    click_button("卫星")
    page.wait_for("document.querySelectorAll('#elderMap .map-elder-dot').length>0", "satellite map remains rendered")
    click_button("返回上级")
    page.wait_for("document.querySelectorAll('.map-crumb__item').length===3", "return to Nanchang")

    capture_events(0.3)
    amap_responses = [item for item in map_api_responses if "amap.com" in item["url"] or "autonavi.com" in item["url"]]
    loader = [item for item in amap_responses if "webapi.amap.com/maps" in item["url"] or "loader.js" in item["url"]]
    geocoder = [item for item in amap_responses if "restapi.amap.com" in item["url"]]
    tiles = [item for item in amap_responses if any(part in item["url"] for part in ("webrd0", "wprd0", "is.autonavi.com"))]
    assert loader and all(item["status"] == 200 for item in loader), "AMap loader failed: " + json.dumps(amap_responses[-20:], ensure_ascii=True)
    assert geocoder and all(item["status"] == 200 for item in geocoder), "AMap geocoder failed"
    assert any(item["status"] == 200 for item in tiles), "No successful AMap tile request was recorded"

    assert any("/api/map/elders" in item["url"] and item["status"] == 200 for item in map_api_responses), "Browser map request did not return HTTP 200"
    assert not browser_errors, "Browser runtime errors: " + " | ".join(browser_errors)
    print(json.dumps({"mapApi": [item for item in map_api_responses if "/api/map/elders" in item["url"]], "district": district, "amap": {"loader": loader, "geocoder": geocoder, "successfulTiles": sum(item["status"] == 200 for item in tiles)}, "returnedToCity": True, "browserErrors": browser_errors}, ensure_ascii=False, indent=2))
finally:
    if page:
        page.close()
    if browser_socket:
        browser_socket.close()
    edge.terminate()
    try:
        edge.wait(timeout=5)
    except subprocess.TimeoutExpired:
        edge.kill()
