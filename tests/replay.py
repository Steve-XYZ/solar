"""Visual replay of the bundled view only. No Android bridge or access to SQLite."""

import os
from pathlib import Path
from math import sin
from playwright.sync_api import sync_playwright

root = Path(__file__).resolve().parents[1]
assets = Path(os.getenv("SOLAR_SOURCE", root)) / "src/SolarBmsMonitor.App/Resources/Raw"
out = Path(os.getenv("SOLAR_GALLERY", root / "artifacts/replay"))
out.mkdir(exist_ok=True, parents=True)
baseline = "SOLAR_SOURCE" in os.environ
html = (
    (assets / "index.html")
    .read_text()
    .replace("/*css*/", (assets / "solar.css").read_text())
    .replace("/*js*/", (assets / "solar.js").read_text())
)


def assert_contrast(locator, surface):
    """WCAG contrast for opaque, solid scanner colors in the current theme."""

    def luminance(css):
        channels = [int(v) / 255 for v in css[4:-1].split(",")]
        linear = [
            v / 12.92 if v <= 0.04045 else ((v + 0.055) / 1.055) ** 2.4
            for v in channels
        ]
        return sum(
            weight * channel
            for weight, channel in zip((0.2126, 0.7152, 0.0722), linear, strict=True)
        )

    a = luminance(locator.evaluate("el=>getComputedStyle(el).color"))
    b = luminance(surface.evaluate("el=>getComputedStyle(el).backgroundColor"))
    ratio = (max(a, b) + 0.05) / (min(a, b) + 0.05)
    assert ratio >= 4.5, ratio
    return round(ratio, 1)


with sync_playwright() as pw:
    b = pw.chromium.launch(executable_path="/usr/bin/chromium", args=["--no-sandbox"])
    p = b.new_page(viewport={"width": 390, "height": 844}, timezone_id="America/Bogota")
    errors = []
    p.on("pageerror", lambda e: errors.append(str(e)))
    p.clock.set_fixed_time("2026-12-12T17:00:00Z")
    p.set_content(
        html.replace('location.href = "solar://" + s', "window.actions.push(s)")
    )
    p.screenshot(path=out / "loading.png")
    p.evaluate("live({Reserve:10,RawDays:2})")
    p.emulate_media(reduced_motion="reduce")
    p.screenshot(path=out / "offline.png")
    assert p.locator("#needle").get_attribute("transform") is None
    for width, height in [(384, 613), (320, 568)]:
        p.set_viewport_size(dict(width=width, height=height))
        assert p.evaluate(
            "document.getElementById('start').getBoundingClientRect().bottom <= document.querySelector('nav').getBoundingClientRect().top"
        )
    if not baseline:
        for size in (24, 32):
            p.evaluate("size => {document.documentElement.style.fontSize = size + 'px'; fitText()}", size)
            assert p.evaluate(
                "document.getElementById('start').getBoundingClientRect().bottom <= document.querySelector('nav').getBoundingClientRect().top"
            )
        p.evaluate("document.documentElement.style.fontSize = ''; fitText()")
    p.set_viewport_size(dict(width=390, height=844))
    p.evaluate("window.actions=[]")
    p.locator("#start").click()
    assert p.evaluate("actions.pop()") == "scan"
    assert p.evaluate("openScanner()")
    p.evaluate("live", dict(Reserve=10, scanner=dict(active=True, attempt=2, limit=3)))
    p.screenshot(path=out / "search.png")
    if not baseline:
        assert "2 de 3" in p.locator("#scanText").text_content()
    for flag in ("IsConnecting", "IsConnected"):
        p.evaluate("live", {flag: True, "name": "PC-5C0A", "Reserve": 10})
        p.screenshot(path=out / (flag + ".png"))
    if not baseline:
        p.locator("#returnPanel").click()
        assert p.evaluate("actions.pop()") == "back"
    p.evaluate("live", dict(IsConnected=True, telemetry=False, Reserve=10))
    p.screenshot(path=out / "diagnostic-only.png")
    if not baseline:
        assert "Solo diagnóstico" in p.locator("#scanText").text_content()
        assert p.locator("#refresh").is_disabled()
    scanner = dict(
        active=False, results=[dict(key=4, Name="PC-5C0A", Rssi=-51, remembered=True)]
    )
    for dark in [False, True]:
        p.evaluate("live", dict(Reserve=10, RawDays=2, scanner=scanner, dark=dark))
        p.screenshot(path=out / ("conexion-dark.png" if dark else "conexion.png"))
        row = p.locator(".device")
        action = row.locator("strong")
        print(
            "Dark" if dark else "Light",
            "name, signal, connect",
            assert_contrast(row.locator("b"), row),
            assert_contrast(row.locator("small"), row),
            assert_contrast(action, action),
        )
        p.locator(".device").click()
        assert p.evaluate("actions.pop()") == "choose/4"
    scanner["results"].append(dict(key=7, Name="PC-<b>test</b>", Rssi=-70))
    p.evaluate("live", dict(Reserve=10, RawDays=2, scanner=scanner))
    assert p.locator(".device").nth(1).locator("b").text_content() == "PC-<b>test</b>"
    p.locator(".device").nth(1).click()
    assert p.evaluate("actions.pop()") == "choose/7"
    for outcome, action in [
        ("PermissionDenied", "permissions"),
        ("BluetoothDisabled", "rescan"),
        ("RetryLimitReached", "rescan"),
        ("Unsupported", "back"),
        ("TransientFailure", "rescan"),
    ]:
        p.evaluate("live", dict(Reserve=10, RawDays=2, scanner=dict(outcome=outcome)))
        if outcome == "Unsupported" and not baseline:
            assert "teléfono compatible" in p.locator("#scanText").text_content()
            assert "historial" not in p.locator("#scanText").text_content()
        p.screenshot(path=out / (outcome + ".png"))
        p.locator("#scanAction").click()
        assert p.evaluate("actions.pop()") == action
    p.evaluate(
        "live",
        dict(
            Reserve=10,
            scanner=scanner,
            StatusMessage="Error de conexión: tiempo de espera agotado.",
        ),
    )
    p.screenshot(path=out / "error.png")
    p.evaluate("closeScanner(false)")
    assert not p.locator("#scanner").is_visible()
    now = p.evaluate("Date.now()")
    data = []
    for i in range(480):
        t = now - (480 - i) * 180000
        if 105 < i < 140:
            continue
        w = round(660 * sin(i / 51) + 85 * sin(i / 4) + 30 * sin(i * 2.1))
        data.append(
            dict(
                A=t,
                B=t + 179000,
                T=t,
                P=w,
                L=w - 56,
                H=w + 60,
                Soc=68 - 19 * sin(i / 64),
                C=180000,
                N=180,
                I=max(0, w / 20),
                O=max(0, -w / 20),
                **{
                    "X" + str(j): 3.31 + 0.01 * sin(i * 0.05 + j * 0.1)
                    for j in range(8)
                },
            )
        )
    v = dict(
        IsConnected=True,
        build="3.1.0 (7)",
        auto=True,
        Reserve=10,
        RawDays=2,
        name="PC-5C0A",
        StatusMessage="Canal PaceEX verificado",
        rssi=-63,
        WriteMs=4,
        metrics=dict(
            mtu=247,
            p50=121,
            p95=181,
            p99=201,
            hz=0.98,
            success=421,
            failed=1,
            crc=0,
            parse=0,
            timeouts=1,
            retries=1,
            seconds=332,
        ),
        forecast=dict(Usable=5.22, Hours=8.4, Low=7.5, High=9.3, Confidence="Media"),
        s=dict(
            DeviceId="PREVIEW",
            StateOfChargePercent=78,
            StateOfHealthPercent=99,
            ChargeState=2,
            PowerWatts=-621,
            CurrentAmps=-23.37,
            PackVoltageVolts=26.57,
            CellDeltaMillivolts=9,
            CellVoltages=[3.32, 3.319, 3.323, 3.316, 3.325, 3.319, 3.321, 3.322],
            Sensors=[26.2, None, 27, 26.8, 31.5, 25.1],
            TemperaturesCelsius=[26.2, 27, 26.8, 31.5, 25.1],
            CycleCount=127,
            Packs=1,
            DesignedCapacityAh=300,
            RemainingCapacityAh=234,
        ),
    )
    if not baseline:
        saved = dict(v["s"], IsStale=True, Timestamp="2026-12-12T16:00:00Z")
        p.evaluate("live", dict(s=saved, Reserve=10))
        assert "Guardad" in p.locator("#cellAge").text_content()
        p.evaluate("live", dict(s=dict(saved, CellVoltages=[]), Reserve=10))
        assert p.locator("#cellAge").text_content() == "Sin lectura"
    p.evaluate(
        "v=>{for(let i=0;i<90;i++){v.s.CellsAt=v.s.Timestamp=new Date(Date.now()-(89-i)*1000).toISOString();v.s.PowerWatts=-621+90*Math.sin((i-89)*.25)+Math.sin((i-89)*.8)*52;live(v)}}",
        v,
    )
    p.evaluate(
        "historyData",
        {
            "series": data,
            "flows": [
                dict(
                    Start=now - 3600000,
                    EndTime=now - 2400000,
                    WattHours=120,
                    Direction=1,
                ),
                dict(Start=now - 1800000, EndTime=now, WattHours=230, Direction=-1),
            ],
            "range": 24,
            "elapsed": 22,
            "size": 10485760,
            "total": 821254,
            "input": 835210,
            "hours": [
                [
                    now - i * 3600000,
                    130 + 100 * sin(i / 4),
                    150 + 120 * sin(i / 3),
                    3500000,
                ]
                for i in range(2100)
            ],
        },
    )
    p.emulate_media(reduced_motion="reduce")
    for dark in [False, True]:
        v.update(dark=dark)
        v["s"].update(Timestamp="2026-12-12T17:00:00Z", CellsAt="2026-12-12T17:00:00Z")
        p.evaluate("live", v)
        for i, name in enumerate(["resumen", "energia", "celdas", "sistema"]):
            p.locator("nav button").nth(i).click()
            p.wait_for_timeout(200)
            p.screenshot(path=out / (name + ("-dark" if dark else "") + ".png"))
            assert p.evaluate("document.body.scrollWidth<=innerWidth")
            p.evaluate("window.scrollTo(0,document.body.scrollHeight)")
            if i == 1:
                p.locator(".shortcut").click()
                p.locator("#load").fill("1000")
                assert "5,2" in p.locator("#result").text_content()
                if dark:
                    p.screenshot(path=out / "calculator.png")
                p.locator("#ac").check()
                assert p.locator("#eff").is_visible()
                assert "4,8" in p.locator("#result").text_content()
                p.locator("#ac").uncheck()
                p.evaluate("zoom(2);move(-1)")
                assert p.evaluate("hi-lo===43200000")
                p.locator("#chart").click()
                assert "W" in p.locator("#tooltip").text_content()
    p.evaluate("tab(0)")
    assert (
        p.get_by_role("button", name="Resumen").get_attribute("aria-pressed") == "true"
    )
    assert p.get_by_role("button", name="Autonomía").count() == 1
    print("Populated replay, 446 intervals, 40 iterations")
    for operation in ["live(state)", "tab(1);tab(2);tab(3);tab(0)"]:
        print(
            operation,
            p.evaluate(
                """code=>{
        let timings=[];
        for(let i=0;i<40;i++){
          let t=performance.now();
          if(code==='live(state)')live(state);else {tab(1);tab(2);tab(3);tab(0)}
          document.body.getBoundingClientRect();
          timings.push(performance.now()-t);
        }
        timings.sort((a,b)=>a-b);
        return {medianMs:timings[19],p95Ms:timings[37]}
        }""",
                operation,
            ),
        )
    p.evaluate("tab(1)")
    p.locator("#overlay").check()
    p.wait_for_timeout(260)
    assert p.locator("#overlay").is_checked()
    assert p.locator("#overlay").evaluate(
        "el=>getComputedStyle(el,'::before').transform.includes('18')"
    )
    p.screenshot(path=out / "overlay.png")
    p.locator("#overlay").uncheck()
    for tab_id, selector, capture in [
        (1, "#sessions", "sessions"),
        (3, "#metrics", "metrics"),
        (3, "#days", "storage"),
    ]:
        p.evaluate("tab", tab_id)
        p.locator(selector).evaluate(
            "el=>{let group=el.closest('details');group.open=true;group.scrollIntoView()}"
        )
        p.screenshot(path=out / (capture + ".png"))
        p.locator(selector).evaluate("el=>el.closest('details').open=false")
    p.evaluate("tab(1)")
    if not baseline:
        tip = p.locator("#tooltip").text_content()
        p.locator("#prev").click()
        assert p.locator("#tooltip").text_content() != tip
        p.locator("#next").click()
        assert p.locator("#tooltip").text_content() == tip
        assert p.locator("#next").is_disabled()
        p.locator("#in").click()
        assert p.locator("#pan").is_visible()
        p.locator("#earlier").click()
        assert p.evaluate("hi<end")
        p.locator("#later").click()
        p.locator("#out").click()
        assert not p.locator("#pan").is_visible()
        p.locator("#ranges button").first.click()
        assert p.evaluate("actions.pop()") == "range/1"
        assert "Consultando" in p.locator("#queryStatus").text_content()
        p.evaluate("historyFailure()")
        assert p.locator("#retryHistory").is_visible()
        p.screenshot(path=out / "query-error.png")
        p.locator("#retryHistory").click()
        assert p.evaluate("actions.pop()") == "range/1"
        p.evaluate("historyData(historySet)")
        assert p.locator("#queryStatus").is_hidden()
        p.locator("#capacity").fill("7,68")
        p.locator("#load").fill("1000,0")
        assert "5,2" in p.locator("#result").text_content()
        p.locator("#load").fill("0")
        assert p.locator("#load").get_attribute("aria-invalid") == "true"
        p.locator("#load").fill("1000")
        p.locator("#capacity").fill("101")
        assert "100 kWh" in p.locator("#result").text_content()
        p.locator("#capacity").fill("7.68")
        assert "5,2" in p.locator("#result").text_content()
    p.evaluate("tab(0)")
    assert all(t in p.locator("#vitals").text_content() for t in ("99 %", "127"))
    p.locator("#link").click()
    assert p.evaluate("actions.pop()") == "scan"
    p.evaluate("openScanner()")
    assert p.locator("#scanAction").text_content() == "Desconectar batería"
    p.evaluate("closeScanner(false)")
    p.locator("#home .wide").click()
    p.locator(".cell").nth(3).click()
    assert p.locator("#metric").input_value() == "X3"
    p.screenshot(path=out / "cell-history.png")
    p.evaluate("tab(0)")
    p.locator("#estimate").click()
    assert p.locator("#assumptions").is_visible()
    p.screenshot(path=out / "assumptions.png")
    p.locator("#estimate").click()
    p.evaluate(
        "v=>{recent=[];v.s.ChargeState=1;v.s.CurrentAmps=31.62;v.forecast={Charging:true,Hours:2.0,Low:1.8,High:2.4,Usable:5.22};for(let i=0;i<90;i++){v.s.CellsAt=v.s.Timestamp=new Date(Date.now()-(89-i)*1000).toISOString();v.s.PowerWatts=840+30*Math.sin((i-89)*.2)+Math.sin((i-89)*.8)*18;live(v)}}",
        v,
    )
    p.screenshot(path=out / "charging.png")
    p.locator("#estimate").click()
    p.screenshot(path=out / "charge-assumptions.png")
    p.locator("#estimate").click()
    assert p.locator("#eta").text_content() == "Hasta el 100 %"
    p.evaluate("recent=[]")
    v["forecast"]["Charging"] = False
    for w, mode, label in [
        (300, 1, "Cargando"),
        (0, 3, "En reposo"),
        (-500, 2, "Descarga"),
    ]:
        v["s"].update(
            ChargeState=mode,
            PowerWatts=w,
            CurrentAmps=w / 26.57,
            Timestamp="2026-12-12T17:00:00Z",
            CellsAt="2026-12-12T17:00:00Z",
        )
        p.evaluate("live", v)
        assert label in p.locator("#flow").text_content()
        if mode != 2:
            assert p.locator("#duration").text_content() == "—"
    v["s"].update(
        CellVoltages=[3.26] + [3.32] * 7,
        CellDeltaMillivolts=60,
        TemperaturesCelsius=[48.2],
        Sensors=[48.2, None, None, None, None, None],
    )
    p.evaluate("live", v)
    assert (
        "45 °C" in p.locator("#risk").text_content()
        and "30 mV" in p.locator("#risk").text_content()
    )
    p.screenshot(path=out / "warning.png")
    v["s"]["CellsAt"] = "2026-12-12T16:59:00Z"
    p.evaluate("live", v)
    p.evaluate("tab(2)")
    p.screenshot(path=out / "stale.png")
    p.evaluate("tab(0)")
    assert "sin actualizar" in p.locator("#risk").text_content()
    assert "30 mV" not in p.locator("#risk").text_content()
    v["s"].update(
        CellVoltages=[],
        CellDeltaMillivolts=None,
        TemperaturesCelsius=[],
        Sensors=[],
        CellsAt=None,
    )
    p.evaluate("live", v)
    assert "Sin lectura" in p.locator("#cellAge").text_content()
    v["IsConnected"] = False
    p.evaluate("live", v)
    assert p.locator("#duration").text_content() == "—"
    assert p.locator("#empty").is_visible()
    p.screenshot(path=out / "cached.png")
    if not baseline:
        p.evaluate("openScanner()")
        p.evaluate("live", {**v, "scanner": {"outcome": "Unsupported"}})
        assert "historial guardado" in p.locator("#scanText").text_content()
        p.evaluate("closeScanner(false)")
    p.evaluate("tab(1)")
    p.screenshot(path=out / "offline-energy.png")
    if not baseline:
        assert "12:00" in p.locator("#energyAge").text_content()
        assert p.locator("#energy").text_content() == ""
    v["IsConnecting"] = True
    p.evaluate("live", v)
    p.evaluate("tab(0)")
    p.screenshot(path=out / "reconnect.png")
    v.update(IsConnecting=False, IsConnected=True)
    v["s"]["Timestamp"] = "2026-12-12T02:05:06.123Z"
    p.evaluate("live", v)
    p.screenshot(path=out / "saved-connected.png")
    assert "11 dic, 21:05" in p.locator("#empty").text_content()
    assert p.locator("#duration").text_content() == "—"
    v["IsConnected"] = False
    # Restore the same-day cache after the isolated local-midnight assertion.
    v["s"]["Timestamp"] = "2026-12-12T17:00:00Z"
    p.evaluate("live", v)
    p.set_viewport_size({"width": 320, "height": 640})
    for scale in [20, 32]:
        p.evaluate(
            "n=>{document.documentElement.style.fontSize=n+'px'; fitText()}", scale
        )
        for i in range(4):
            p.evaluate("tab", i)
            p.evaluate("document.querySelectorAll('details').forEach(d=>d.open=true)")
            assert p.evaluate("document.body.scrollWidth<=innerWidth"), (scale, i)
            p.screenshot(path=out / f"large-{scale}-{i}.png")
            p.evaluate("window.scrollTo(0, document.body.scrollHeight)")
            last = p.locator("section:not([hidden]) button:visible").last
            assert last.evaluate(
                "el=>el.getBoundingClientRect().bottom<=document.querySelector('nav').getBoundingClientRect().top"
            )
            if scale == 32 and i in (1, 3):
                p.screenshot(path=out / f"bottom-{i}.png")
    p.set_viewport_size(dict(width=390, height=844))
    p.evaluate("document.documentElement.style.fontSize='16px';fitText();tab(0)")
    p.locator(".power").click()
    assert p.locator("#metric").input_value() == "P"
    p.evaluate("historyData({range:1,series:[],hours:[]})")
    assert "Sin mediciones" in p.locator("#tooltip").text_content()
    p.screenshot(path=out / "no-history.png")
    if not baseline:
        assert p.locator("#prev").is_disabled() and p.locator("#next").is_disabled()
        assert p.locator("#in").is_disabled()
    p.evaluate("tab(3)")
    for action in ("recent", "diagnostics"):
        p.locator(f"""button[onclick="send('{action}')"]""").click()
        assert p.evaluate("actions.pop()") == action
    p.evaluate("tab(0)")
    assert not errors, errors
    b.close()
