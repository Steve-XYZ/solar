"use strict";
const $ = (id) => document.getElementById(id),
  all = (s) => Array.from(document.querySelectorAll(s));
const put = (id, t) => {
  if ($(id).textContent !== String(t)) $(id).textContent = t;
};
const html = (id, t) => {
  if ($(id).dataset.last !== t) {
    $(id).innerHTML = t;
    $(id).dataset.last = t;
  }
};
const fmt = (x, n = 0, u = "") =>
  Number.isFinite(x) ? x.toFixed(n).replace(".", ",") + u : "—";
const esc = (t) =>
  String(t).replace(/&/g, "&amp;").replace(/</g, "&lt;").replace(/>/g, "&gt;");
const line = (a, b) =>
  '<div class="line"><span>' + esc(a) + "</span><b>" + esc(b) + "</b></div>";
const stat = (a, b, c = "") =>
  "<div><small>" + a + '</small><b class="' + c + '">' + b + "</b></div>";
const send = (s) => (location.href = "solar://" + s);
function toggle(el) {
  send(el.id + "/" + Number(el.checked));
}
let timer;
function notice(s) {
  put("notice", s);
  $("notice").hidden = false;
  clearTimeout(timer);
  timer = setTimeout(() => ($("notice").hidden = true), 6500);
}
const icons = [
  "M3 11L12 3L21 11V21H15V14H9V21H3Z",
  "M14 2L4 14H11L10 22L20 9H13Z",
  "M3 6H19V19H3Z M22 10V15 M8 10V15 M13 10V15",
  "M4 6H9M14 6H20M4 18H14M19 18H21M4 12H5M10 12H21M9 4H14V8H9ZM5 10H10V14H5ZM14 16H19V20H14Z",
];
document.querySelector("nav").innerHTML = [
  "Resumen",
  "Energía",
  "Celdas",
  "Sistema",
]
  .map(
    (s, i) =>
      '<button onclick="tab(' +
      i +
      ')"><svg width="23" height="23" viewBox="0 0 24 24"><path d="' +
      icons[i] +
      '"/></svg>' +
      s +
      "</button>",
  )
  .join("");
let page = 0,
  state = {},
  historySet = { series: [], hours: [], range: 24 },
  recent = [],
  loaded = false;
function connection() {
  send(state.IsConnected || state.IsConnecting ? "disconnect" : "scan");
}
const units = {
  P: "Potencia · W",
  Soc: "SOC · %",
  V: "Tensión · V",
  Ah: "Capacidad restante · Ah",
  Temp: "Temperatura máxima · °C",
  Delta: "Diferencia máxima · mV",
};
for (let i = 0; i < 8; i++) units["X" + i] = "Celda " + (i + 1) + " · V";
function tab(i) {
  page = i;
  all("section").forEach((s, j) => (s.hidden = i !== j));
  all("nav button").forEach((b, j) => {
    b.classList.toggle("active", j === i);
    b.setAttribute("aria-pressed", i === j);
  });
  if (i === 1 || i === 2) {
    $(i === 1 ? "energyPlot" : "cellPlot").appendChild($("plot"));
    $("plot").hidden = false;
    $("metric").innerHTML = Object.keys(units)
      .map((k) => '<option value="' + k + '">' + units[k] + "</option>")
      .join("");
    $("metric").value = i === 1 ? "P" : "X0";
    resetPlot();
  }
  if (i === 0) spark();
  window.scrollTo(0, 0);
}
const age = (t) => (t ? Math.floor((Date.now() - Date.parse(t)) / 1000) : null);
const since = (t) =>
  t == null
    ? "Sin lectura"
    : t < 0
      ? "Revisar reloj"
      : t < 60
        ? t + " s"
        : new Date(Date.now() - t * 1000).toLocaleString("es", {
            day: "numeric",
            month: "short",
            hour: "2-digit",
            minute: "2-digit",
          });
function live(v) {
  put("version", "Solar Master " + (v.build || ""));
  const s = v.s || {},
    f = v.forecast || {},
    a = age(s.Timestamp),
    ca = age(s.CellsAt),
    fresh = v.IsConnected && !s.IsStale && a != null && a >= 0 && a < 6,
    p = s.PowerWatts,
    cells = s.CellVoltages || [],
    sensors = s.Sensors || [];
  if (state.s && state.s.DeviceId !== s.DeviceId) {
    recent = [];
    historyData({ series: [], hours: [], range: 24 });
    loaded = false;
  }
  if (v.dark !== state.dark) {
    document.body.classList.toggle("night", v.dark);
    requestAnimationFrame(draw);
  }
  state = v;
  const color = p > 0 ? "in" : "out";
  put(
    "link",
    v.IsConnecting
      ? "Cancelar"
      : v.IsConnected
        ? "● Conectada"
        : "Conectar  ＋",
  );
  put(
    "manage",
    v.IsConnected
      ? "Desconectar"
      : v.IsConnecting
        ? "Cancelar"
        : "Buscar batería",
  );
  put(
    "age",
    a == null ? "Sin lecturas" : (fresh ? "Hace " : "Guardado · ") + since(a),
  );
  $("age").className = fresh ? "in" : "warn";
  $("empty").hidden = fresh;
  put(
    "empty",
    !v.s
      ? v.IsConnected
        ? "Esperando la primera lectura…"
        : "Conecta tu batería para empezar. Puedes consultar el historial sin Bluetooth."
      : "Última lectura guardada · datos sin actualizar",
  );
  put("soc", fmt(s.StateOfChargePercent, 0, " %"));
  $("arc").style.opacity = s.StateOfChargePercent > 0 ? "1" : "0";
  $("arc").style.strokeDasharray = (s.StateOfChargePercent || 0) + " 100";
  put(
    "flow",
    !fresh
      ? "Sin señal"
      : s.ChargeState === 1
        ? "Cargando"
        : s.ChargeState === 2
          ? "Descarga"
          : "En reposo",
  );
  $("flow").className = fresh ? color : "";
  put("energy", fmt(f.Usable, 2, " kWh"));
  put("eta", p > 0 ? "Hasta el 100 %" : "Autonomía");
  put("duration", fresh ? fmt(f.Hours, 1, " h") : "—");
  put(
    "confidence",
    fresh && f.Hours != null
      ? fmt(f.Low, 1) + "–" + fmt(f.High, 1) + " h"
      : "Reserva " + fmt(v.Reserve, 0, " %"),
  );
  put("power", fmt(p, 0, " W"));
  $("power").className = color;
  if (
    a >= 0 &&
    a < 90 &&
    v.IsConnected &&
    p != null &&
    (!recent.length || recent[recent.length - 1].t !== s.Timestamp)
  ) {
    recent.push({ t: s.Timestamp, p });
    if (recent.length > 90) recent.shift();
    spark();
  }
  const ts = (
    ca != null && ca <= 10 && fresh ? s.TemperaturesCelsius || [] : []
  )
    .concat([s.MaxCellTemperature])
    .filter(Number.isFinite);
  html(
    "electric",
    stat("Tensión", fmt(s.PackVoltageVolts, 2, " V")) +
      stat("Corriente", fmt(s.CurrentAmps, 2, " A")) +
      stat("T. máxima", fmt(Math.max(...ts), 1, " °C")),
  );
  put(
    "spread",
    (ca == null || ca > 10 || !fresh ? "Ant. " : "") +
      fmt(s.CellDeltaMillivolts, 0, " mV"),
  );
  const min = Math.min(...cells),
    max = Math.max(...cells),
    mean = cells.reduce((x, y) => x + y, 0) / cells.length;
  const ratio = (x) => Math.max(5, Math.min(100, 50 + (x - mean) * 1500));
  html(
    "bars",
    Array.from(
      { length: 8 },
      (_, i) =>
        '<i style="height:' +
        (cells[i] ? ratio(cells[i]) : 20) +
        "%;background:var(--" +
        (cells[i] ? (cells[i] - min > 0.03 ? "amber" : "blue") : "line") +
        ')"></i>',
    ).join(""),
  );
  put(
    "cellAge",
    "Celdas y sensores · " +
      since(ca) +
      (ca == null || ca > 10 || !fresh ? " · sin actualizar" : "") +
      " · Δ " +
      $("spread").textContent,
  );
  html(
    "cellList",
    Array.from({ length: Math.max(8, cells.length) }, (_, i) => {
      let x = cells[i];
      return (
        '<div class="line"><span>C' +
        (i + 1) +
        (min === max ? "" : x === min ? " · mín" : x === max ? " · máx" : "") +
        '</span><div class="meter"><i style="width:' +
        (x ? ratio(x) : 0) +
        '%"></i></div><b>' +
        fmt(x, 3, " V") +
        "</b><small>" +
        fmt((x - mean) * 1000, 0, " mV") +
        "</small></div>"
      );
    }).join(""),
  );
  html(
    "temps",
    [
      "Celda T1",
      "Celda T2",
      "Celda T3",
      "Celda T4",
      "MOSFET",
      "Ambiente",
      "Máx. sistema",
      "Mín. sistema",
    ]
      .map((k, i) =>
        line(
          k,
          fmt(
            i === 6
              ? s.MaxCellTemperature
              : i === 7
                ? s.MinCellTemperature
                : sensors[i],
            1,
            " °C",
          ),
        ),
      )
      .join(""),
  );
  let warnings = ["Alarmas del BMS sin datos."];
  if (cells.length && (ca == null || ca > 10))
    warnings.push("Celdas y sensores sin actualizar.");
  if (cells.length && cells.length !== 8)
    warnings.push("Perfil distinto de 8S.");
  if (s.CellDeltaMillivolts > 30)
    warnings.push("Diferencia superior a 30 mV. Revisa la tendencia.");
  if (Math.max(...ts) > 45) warnings.push("Lectura por encima de 45 °C.");
  if (recent.length >= 10) {
    let avg = (r) => r.reduce((a, b) => a + b.p, 0) / r.length;
    let change = avg(recent.slice(-3)) - avg(recent.slice(-10, -3));
    if (Math.abs(change) > 250)
      warnings.push(
        "Cambio sostenido de " +
          fmt(change, 0, " W en 3 lecturas frente a las 7 anteriores."),
      );
  }
  put(
    "risk",
    warnings.join(" ") +
      " Estimación con capacidad " +
      (s.FullCapacityAh ? "reportada" : "nominal") +
      " y potencia reciente. " +
      (fresh ? f.Confidence || "" : ""),
  );
  $("risk").className = warnings.length > 1 ? "warn" : "";
  html(
    "hardware",
    line("Dispositivo", v.name || "Sin vincular") +
      line("Estado", v.StatusMessage) +
      line("Packs del sistema", fmt(s.Packs)) +
      line("Completa · protocolo", fmt(s.FullCapacityAh, 2, " Ah")) +
      line("Salud · SOH", fmt(s.StateOfHealthPercent, 0, " %")) +
      line("Ciclos BMS", fmt(s.CycleCount)) +
      line(
        "Restante / diseño",
        fmt(s.RemainingCapacityAh, 2) +
          " / " +
          fmt(s.DesignedCapacityAh, 0, " Ah"),
      ),
  );
  for (let k of ["auto", "dark", "bg"]) $(k).checked = !!v[k];
  $("refresh").disabled = $("bg").disabled = !v.IsConnected;
  $("days").value = v.RawDays;
  let m = v.metrics || {};
  html(
    "metrics",
    line("BLE · RSSI inicial", v.rssi ? fmt(v.rssi, 0, " dBm") : "—") +
      line("MTU", fmt(m.mtu)) +
      line(
        "RTT p50 / p95 / p99",
        [m.p50, m.p95, m.p99].map((x) => fmt(x)).join(" / ") + " ms",
      ) +
      line("Sistema / celdas", fmt(m.hz, 2) + " / " + fmt(m.cellHz, 2, " Hz")) +
      line("Primera lectura", fmt(m.firstMs || null, 0, " ms")) +
      line("Entrega a vista", fmt(v.renderMs || null, 0, " ms")) +
      line("Lectura de caché", fmt(v.cacheMs, 0, " ms")) +
      line("Correctas / fallidas", fmt(m.success) + " / " + fmt(m.failed)) +
      line("CRC / análisis", fmt(m.crc) + " / " + fmt(m.parse)) +
      line("Timeouts / reintentos", fmt(m.timeouts) + " / " + fmt(m.retries)) +
      line("Sesión actual", fmt(m.seconds, 0, " s")) +
      line("Sistema · celdas y T", since(a) + " · " + since(ca)) +
      line(
        "Escritura / consulta",
        fmt(v.WriteMs) + " / " + fmt(historySet.elapsed) + " ms",
      ) +
      line("SQLite", fmt(historySet.size / 1048576, 1, " MB")),
  );
  if (!loaded && document.activeElement !== $("reserve")) {
    $("reserve").value = v.Reserve;
    if (s.StateOfChargePercent != null) {
      $("level").value = s.StateOfChargePercent;
      loaded = true;
    }
    calculate();
  }
}
function calculate() {
  for (let k of ["reserve", "level", "eff"])
    $(k).previousElementSibling.value = $(k).value + " %";
  $("eff").disabled = !$("ac").checked;
  let w = +$("load").value,
    k = +$("capacity").value;
  put(
    "result",
    w > 0 && k > 0 && k <= 100
      ? "≈ " +
          fmt(
            (10 *
              k *
              Math.max(0, $("level").value - $("reserve").value) *
              ($("ac").checked ? $("eff").value / 100 : 1)) /
              w,
            1,
            " h",
          )
      : "Revisa potencia y capacidad",
  );
}
function scenario(w) {
  $("load").value = w;
  calculate();
}
$("calc").oninput = calculate;
const color = (k) => getComputedStyle(document.body).getPropertyValue("--" + k);
const stamp = (t) =>
  new Date(t).toLocaleString("es", {
    day: "numeric",
    month: "short",
    hour: "2-digit",
    minute: "2-digit",
  });
const hour = 3600000;
function surface(id) {
  let el = $(id),
    w = el.clientWidth,
    h = el.clientHeight,
    d = devicePixelRatio;
  el.width = w * d;
  el.height = h * d;
  let ctx = el.getContext("2d");
  ctx.scale(d, d);
  ctx.font = "11px system-ui";
  ctx.fillStyle = color("sub");
  return [ctx, w, h];
}
function stroke(c, x, y, a, b, k, width = 1) {
  c.beginPath();
  c.moveTo(x, y);
  c.lineTo(a, b);
  c.lineWidth = width;
  c.strokeStyle = color(k);
  c.stroke();
}
function spark() {
  let [c, w, h] = surface("spark");
  if (recent.length < 2) {
    stroke(c, 0, h / 2, w, h / 2, "line");
    return;
  }
  let end = Date.parse(recent[recent.length - 1].t),
    max = Math.max(1, ...recent.map((x) => Math.abs(x.p)));
  let prev;
  for (let r of recent) {
    let t = Date.parse(r.t),
      x = w - ((end - t) * w) / 90000,
      y = h / 2 - (r.p / max) * (h / 2 - 4);
    if (prev && t - prev.t < 6000)
      stroke(c, prev.x, prev.y, x, y, r.p >= 0 ? "mint" : "blue", 2.5);
    prev = { x, y, t };
  }
}
let lo = 0,
  hi = 0,
  start = 0,
  end = 0,
  cursor = null;
const ranges = [1, 6, 24, 168, 720, 2160, 0];
function resetPlot() {
  let { series, range } = historySet;
  end = hi = Date.now();
  start = lo = range
    ? end - hour * range
    : Math.min(end - hour, series.length ? series[0].A : end);
  cursor = null;
  draw();
}
function zoom(f) {
  let w = Math.min(end - start, Math.max((end - start) / 60, (hi - lo) / f)),
    mid = cursor || (lo + hi) / 2;
  lo = Math.max(start, Math.min(end - w, mid - w / 2));
  hi = lo + w;
  draw();
}
function move(dir) {
  let w = hi - lo;
  lo = Math.max(start, Math.min(end - w, lo + dir * w * 0.35));
  hi = lo + w;
  cursor = null;
  draw();
}
function draw() {
  if (page !== 1 && page !== 2) return;
  let [c, w, h] = surface("chart"),
    key = $("metric").value;
  $("compare").hidden = key !== "P";
  let data = historySet.series.filter(
    (x) => x.B >= lo && x.A <= hi && Number.isFinite(x[key]),
  );
  if (!data.length) {
    put("tooltip", "Sin mediciones en este intervalo");
    return;
  }
  let min = Math.min(...data.map((x) => (key === "P" ? x.L : x[key]))),
    max = Math.max(...data.map((x) => (key === "P" ? x.H : x[key])));
  if (key === "P") {
    min = Math.min(0, min);
    max = Math.max(0, max);
  }
  if (max === min) {
    max += 0.01;
    min -= 0.01;
  }
  const X = (t) => 5 + ((w - 10) * (t - lo)) / (hi - lo),
    Y = (v) => h - 29 - ((h - 55) * (v - min)) / (max - min);
  const n = key[0] === "X" ? 3 : key === "P" || key === "Soc" ? 0 : 2;
  for (let v of [min, max]) {
    stroke(c, 4, Y(v), w - 3, Y(v), "line");
    c.fillText(fmt(v, n), 5, Y(v) - 5);
  }
  if (key === "P") stroke(c, 0, Y(0), w, Y(0), "sub");
  c.fillText(stamp(lo), 4, h - 5);
  c.textAlign = "right";
  c.fillText(stamp(hi), w - 4, h - 5);
  let prev, near;
  for (let r of data) {
    let t = (r.A + r.B) / 2,
      x = X(t),
      y = Y(r[key]);
    if (key === "P") {
      c.globalAlpha = 0.36;
      stroke(c, x, Y(r.L), x, Y(r.H), "blue", 2);
      c.globalAlpha = 1;
    }
    if (prev && r.A - prev.B <= 10000 && r.C >= r.B - r.A && prev.full)
      stroke(c, prev.x, prev.y, x, y, "blue", 1.7);
    c.fillStyle = color("blue");
    c.fillRect(x - 1, y - 1, 2.5, 2.5);
    if (key === "P" && $("overlay").checked && Number.isFinite(r.Soc)) {
      c.fillStyle = color("mint");
      c.fillRect(x - 1, h - 29 - ((h - 55) * r.Soc) / 100, 2, 2);
    }
    prev = { x, y, B: r.B, full: r.C >= r.B - r.A };
    if (!near || Math.abs(t - (cursor || hi)) < near.diff)
      near = { r, x, diff: Math.abs(t - (cursor || hi)) };
  }
  let r = near.r;
  stroke(c, near.x, 10, near.x, h - 20, "amber");
  put(
    "tooltip",
    stamp(r.A) +
      " · " +
      fmt(r[key], n) +
      (key === "P"
        ? " W · mín " +
          fmt(r.L) +
          " / máx " +
          fmt(r.H) +
          " W · SOC " +
          fmt(r.Soc, 1, " %")
        : ""),
  );
}
let drag;
$("chart").onpointerdown = (e) => {
  drag = [e.offsetX, lo, hi];
  $("chart").setPointerCapture(e.pointerId);
  cursor = lo + ((hi - lo) * e.offsetX) / $("chart").clientWidth;
  draw();
};
$("chart").onpointermove = (e) => {
  if (!drag) return;
  let w = drag[2] - drag[1],
    d = e.offsetX - drag[0];
  if (w < end - start && Math.abs(d) > 12) {
    lo = Math.max(
      start,
      Math.min(end - w, drag[1] - (d * w) / $("chart").clientWidth),
    );
    hi = lo + w;
    cursor = null;
  } else cursor = lo + (w * e.offsetX) / $("chart").clientWidth;
  draw();
};
$("chart").onpointercancel = $("chart").onpointerup = () => (drag = null);
window.onresize = () => {
  draw();
  spark();
};
const kwh = (x) => fmt(x / 1000, 2, " kWh");
const sum = (arr, key) => arr.reduce((a, b) => a + b[key], 0);
function historyData(data) {
  let reset =
    historySet.range !== data.range || !hi || !historySet.series.length;
  historySet = data;
  let { series, range, hours, total, input } = data;
  html(
    "ranges",
    ranges
      .map(
        (v, i) =>
          '<button class="' +
          (range === v ? "active" : "") +
          '" onclick="send(\'range/' +
          v +
          "')\">" +
          ["1 h", "6 h", "24 h", "7 d", "30 d", "90 d", "Todo"][i] +
          "</button>",
      )
      .join(""),
  );
  let today = new Date();
  today.setHours(0, 0, 0, 0);
  let daily = hours.filter((r) => r[0] >= today),
    valid = sum(daily, 3) > 0;
  for (let el of all(".today"))
    el.innerHTML =
      stat("Cargada hoy", valid ? kwh(sum(daily, 1)) : "—", "in") +
      stat("Descargada", valid ? kwh(sum(daily, 2)) : "—", "out");
  let count = sum(series, "N"),
    covered = sum(series, "C"),
    span = range ? range * hour : series.length ? Date.now() - series[0].A : 0;
  put(
    "coverage",
    fmt(count) +
      " muestras · cobertura " +
      (span && covered
        ? fmt(Math.min(100, (covered / span) * 100), 1, " %")
        : "—") +
      " · " +
      fmt(data.elapsed, 0, " ms"),
  );
  let overview =
    line(
      "Entrada / salida",
      covered ? kwh(sum(series, "I")) + " / " + kwh(sum(series, "O")) : "—",
    ) +
    line(
      "Media neta / pico de salida",
      count
        ? fmt(series.reduce((a, r) => a + r.P * r.N, 0) / count, 0, " W") +
            " / " +
            fmt(Math.max(0, ...series.map((r) => -r.L)), 0, " W")
        : "—",
    );
  for (let d of [7, 30]) {
    let current = hours.filter((r) => r[0] >= Date.now() - 24 * d * hour),
      prior = hours.filter(
        (r) =>
          r[0] < Date.now() - 24 * d * hour &&
          r[0] >= Date.now() - 48 * d * hour,
      );
    overview += line(
      "Salida " + d + " d / anteriores",
      (sum(current, 3) ? kwh(sum(current, 2)) : "—") +
        " / " +
        (sum(prior, 3) ? kwh(sum(prior, 2)) : "—"),
    );
  }
  html(
    "summary",
    overview +
      line(
        "Total entrada / salida",
        total != null ? kwh(input) + " / " + kwh(total) : "—",
      ) +
      line(
        "Ciclos equivalentes · salida / 7,68",
        total == null ? "—" : fmt(total / 7680, 2),
      ),
  );
  let dist = Array(24).fill(0),
    days = {};
  for (let [t, i, o, c] of hours) {
    let d = new Date(t);
    dist[d.getHours()] += o;
    if (c) days[d.toDateString()] = (days[d.toDateString()] || 0) + o;
  }
  html(
    "distribution",
    dist
      .map(
        (x, i) =>
          '<i title="' +
          i +
          " h · " +
          kwh(x) +
          '" style="height:' +
          (100 * x) / Math.max(1, ...dist) +
          '%"></i>',
      )
      .join(""),
  );
  let peak = dist.indexOf(Math.max(...dist));
  $("distribution").setAttribute("aria-label", "00 a 23 h");
  let dayKeys = Array.from({ length: 84 }, (_, i) => {
    let d = new Date(today);
    d.setDate(d.getDate() - 7 * Math.floor(i / 7) - 6 + (i % 7));
    return d;
  });
  $("heat").innerHTML = dayKeys
    .map((d) => {
      let o = days[d.toDateString()];
      return (
        '<button aria-label="' +
        d.toLocaleDateString("es") +
        " " +
        kwh(o) +
        '" style="background:' +
        (o == null ? "var(--line)" : "var(--blue)") +
        ";opacity:" +
        (o == null
          ? 1
          : 0.18 + (0.82 * o) / Math.max(1, ...Object.values(days))) +
        '"></button>'
      );
    })
    .join("");
  all("#heat button").forEach(
    (b, i) =>
      (b.onclick = () =>
        put(
          "day",
          dayKeys[i].toLocaleDateString("es") +
            " · " +
            kwh(days[dayKeys[i].toDateString()]),
        )),
  );
  put(
    "day",
    dist[peak]
      ? "00–23 h · mayor descarga acumulada a las " + peak + " h. Toca un día."
      : "Sin cobertura reciente.",
  );
  let runs = (data.flows || [])
    .map((r) => ({
      t: r.Start,
      end: r.EndTime,
      wh: r.WattHours,
      sign: r.Direction,
    }))
    .reverse();
  html(
    "sessions",
    runs
      .slice(-8)
      .reverse()
      .map((x) =>
        line(
          (x.sign === 1 ? "Carga " : "Descarga ") + stamp(x.t),
          fmt((x.end - x.t) / 60000, 0, " min · ") + kwh(x.wh),
        ),
      )
      .join("") || "<p>Sin tramos medidos</p>",
  );
  let deviations = series.map((r) => {
    let xs = Array.from({ length: 8 }, (_, i) => r["X" + i]);
    let avg = xs.every(Number.isFinite)
      ? xs.reduce((a, b) => a + b, 0) / 8
      : NaN;
    return xs.map((x) => (x - avg) * 1000);
  });
  let flags = [];
  html(
    "matrix",
    Array.from({ length: 8 }, (_, i) => {
      let low = deviations.filter((a) => a[i] < -15).length;
      if (low >= 5 && low > deviations.length * 0.25)
        flags.push("C" + (i + 1) + " · " + low + " intervalos");
      return (
        "<div>C" +
        (i + 1) +
        deviations
          .slice(-24)
          .map(
            (a) =>
              '<div class="matrixCell" style="background:var(--' +
              (a[i] > 0 ? "amber" : "blue") +
              ");opacity:" +
              (isFinite(a[i]) ? Math.min(1, 0.1 + Math.abs(a[i]) / 25) : 0) +
              '"></div>',
          )
          .join("") +
        "</div>"
      );
    }).join(""),
  );
  put(
    "weak",
    flags.length
      ? "Más de 15 mV por debajo en al menos 5 intervalos y más del 25 % del rango. " +
          flags.join(", ")
      : "Sin evidencia suficiente de desviación recurrente.",
  );
  if (reset || hi - lo >= end - start - 1) resetPlot();
  else draw();
}
tab(0);
historyData(historySet);
calculate();
