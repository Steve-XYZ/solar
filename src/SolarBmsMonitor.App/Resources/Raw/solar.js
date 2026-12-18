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
  "M3 5h7v14H3zM14 5h7v14h-7zM5 3h3m8 0h3",
  "M3 7h10m5 0h3M3 17h4m5 0h9M13 7a2.5 2.5 0 1 0 5 0 2.5 2.5 0 1 0-5 0M7 17a2.5 2.5 0 1 0 5 0 2.5 2.5 0 1 0-5 0",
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
const glyph = (path, size = 21) =>
  `<svg aria-hidden="true" width="${size}" height="${size}" viewBox="0 0 24 24"><path d="${path}"/></svg>`;
const signals = [
  "M4 18v2",
  "M4 18v2M9 13v7",
  "M4 18v2M9 13v7M14 8v12",
  "M4 18v2M9 13v7M14 8v12M19 3v17",
];
let returnTo, scrollTopBefore;
function connection() {
  send("scan");
}
function openScanner() {
  returnTo = document.activeElement;
  scrollTopBefore = window.scrollY;
  $("app").hidden = true;
  $("scanner").hidden = false;
  window.scrollTo(0, 0);
  $("scanTitle").focus();
  renderScanner(state);
  return true;
}
function closeScanner(connected) {
  $("scanner").hidden = true;
  $("app").hidden = false;
  if (connected) tab(0);
  else {
    if (returnTo) returnTo.focus();
    window.scrollTo(0, scrollTopBefore);
    draw();
    spark();
  }
}
function renderScanner(v) {
  if ($("scanner").hidden) return;
  const scan = v.scanner || { active: true },
    results = scan.results || [];
  let title = "Buscando baterías",
    desc = "Mantén el Bluetooth activo y el teléfono cerca de la batería.",
    action = "Buscar de nuevo",
    command = "rescan";
  const pending = v.IsConnecting,
    linked = v.IsConnected;
  const found = results.length && !pending && !linked;
  if (linked) {
    title = v.name || "Batería conectada";
    desc =
      v.telemetry === false
        ? "Solo diagnóstico. El canal de lectura no está disponible. Desconecta y vuelve a intentarlo."
        : "Bluetooth activo. Vuelve al panel para consultar las lecturas.";
    action = "Desconectar batería";
    command = "disconnect";
  } else if (pending) {
    title = "Conectando…";
    desc = "Comprobando el canal de lectura de la batería.";
    action = "Cancelar conexión";
    command = "disconnect";
  } else if (found) {
    title = results.length === 1 ? "Batería encontrada" : "Baterías cercanas";
    desc = "Comprueba el nombre antes de conectar.";
    if (/^(Error de conexión|No se pudo)/.test(v.StatusMessage)) {
      title = "No se pudo conectar";
      desc =
        "Acércate a la batería, cierra otras aplicaciones conectadas y vuelve a intentarlo.";
    }
  } else if (scan.active && scan.attempt) {
    desc =
      "Intento " +
      scan.attempt +
      " de " +
      scan.limit +
      ". Acerca el teléfono a la batería y mantén Bluetooth activo.";
  } else if (!scan.active) {
    switch (scan.outcome) {
      case "PermissionDenied":
        title = "Falta un permiso";
        desc =
          "En los ajustes de Solar Master, permite el acceso a dispositivos cercanos o a la ubicación en versiones anteriores de Android.";
        action = "Abrir ajustes";
        command = "permissions";
        break;
      case "BluetoothDisabled":
        title = "Activa Bluetooth";
        desc =
          "Actívalo en los ajustes rápidos del teléfono y vuelve a buscar.";
        break;
      case "TransientFailure":
        title = "No se pudo buscar";
        desc = "Comprueba el Bluetooth del teléfono y vuelve a intentarlo.";
        break;
      case "RetryLimitReached":
        title = "Sin resultados tras " + (scan.limit || 3) + " intentos";
        desc =
          "Acércate a la batería y cierra otras aplicaciones conectadas a ella.";
        break;
      case "Unsupported":
        title = "Bluetooth no disponible";
        desc =
          "Este dispositivo no admite Bluetooth de bajo consumo. " +
          (v.s
            ? "Puedes consultar el historial guardado."
            : "Para conectar la batería necesitas un teléfono compatible.");
        command = "back";
        action = "Volver al panel";
        break;
      default:
        title = "Sin baterías cercanas";
        desc =
          "Acércate a la batería y cierra otras aplicaciones conectadas a ella.";
    }
  }
  $("scanner").classList.toggle(
    "searching",
    !found && !linked && (pending || scan.active),
  );
  put("scanTitle", title);
  put("scanText", desc);
  const list = $("devices");
  const count = found ? results.length : 0;
  while (list.children.length > count) list.lastChild.remove();
  for (let i = 0; i < count; i++) {
    let d = results[i],
      el = list.children[i];
    if (!el) {
      el = document.createElement("button");
      el.className = "device";
      el.innerHTML =
        "<span><b></b><small></small></span><strong>Conectar</strong>";
      list.appendChild(el);
    }
    if (el.dataset.key !== String(d.key)) {
      el.dataset.key = d.key;
      delete el.dataset.quality;
      el.onclick = () => send("choose/" + d.key);
      el.querySelector("b").textContent = d.Name;
    }
    let quality = d.Rssi >= -60 ? 3 : d.Rssi >= -75 ? 2 : d.Rssi >= -85 ? 1 : 0;
    if (el.dataset.quality !== String(quality)) {
      el.dataset.quality = quality;
      el.querySelector("small").innerHTML =
        glyph(signals[quality], 18) +
        ["Señal débil", "Señal baja", "Buena señal", "Señal fuerte"][quality] +
        (d.remembered ? " · Guardada" : "");
    }
  }
  $("returnPanel").hidden = !linked;
  put("scanAction", action);
  const needsPermission =
    scan.outcome === "PermissionDenied" && !linked && !pending;
  $("retryPermission").hidden = !needsPermission;
  $("scanAction").hidden = scan.active && !pending && !linked;
  $("scanAction").className = linked ? "danger" : found ? "" : "primary";
  $("scanAction").onclick = () => send(command);
}
const ticks = Array.from({ length: 61 }, (_, i) => {
  const path = document.createElementNS("http://www.w3.org/2000/svg", "path");
  path.setAttribute("d", "M150 7V" + (i % 5 ? 29 : 34));
  path.setAttribute("transform", "rotate(" + (-126 + i * 4.2) + " 150 140)");
  $("ticks").appendChild(path);
  return path;
});
function gauge(soc) {
  if ($("soc").dataset.value === String(soc)) return;
  $("soc").dataset.value = soc;
  html("soc", Number.isFinite(soc) ? fmt(soc) + "<span>%</span>" : "—");
  ticks.forEach((path, i) =>
    path.classList.toggle("lit", soc > 0 && i <= soc * 0.6),
  );
  $("needle").style.display = Number.isFinite(soc) ? "" : "none";
  if (!Number.isFinite(soc)) return;
  $("needle").setAttribute(
    "transform",
    "rotate(" + (-126 + 2.52 * soc) + " 150 140) translate(0 -98)",
  );
}
function explain() {
  const visible = $("assumptions").hidden;
  $("assumptions").hidden = !visible;
  $("estimate").setAttribute("aria-expanded", visible);
}
function showPower() {
  tab(1);
  $("metric").value = "P";
  resetPlot();
}
function calculator() {
  $("calculator").open = true;
  $("calculator").querySelector("summary").focus();
  $("calculator").scrollIntoView();
}
function inspectCell(i) {
  tab(2);
  $("metric").value = "X" + i;
  resetPlot();
  $("trendTitle").focus();
  $("trendTitle").scrollIntoView();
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
$("metric").innerHTML = Object.keys(units)
  .map((k) => '<option value="' + k + '">' + units[k] + "</option>")
  .join("");
const selections = { 1: "P", 2: "X0" };
function tab(i) {
  if (page === 1 || page === 2) selections[page] = $("metric").value;
  page = i;
  $("link").hidden = !state.s && i === 0;
  all("section").forEach((s, j) => (s.hidden = i !== j));
  all("nav button").forEach((b, j) => {
    b.classList.toggle("active", j === i);
    b.setAttribute("aria-pressed", i === j);
  });
  if (i === 1 || i === 2) {
    $(i === 1 ? "energyPlot" : "cellPlot").appendChild($("plot"));
    $("plot").hidden = false;
    $("metric").value = selections[i];
    resetPlot();
  }
  if (i === 0) spark();
  const heading =
    i === 0
      ? $(state.s ? "readings" : "welcome").querySelector("h1")
      : document.querySelector("section:not([hidden]) h1");
  if (heading && document.activeElement !== document.body) {
    heading.tabIndex = -1;
    heading.focus({ preventScroll: true });
  }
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
  put("version", v.build ? "v" + v.build : "");
  const s = v.s || {},
    f = v.forecast || {},
    a = age(s.Timestamp),
    ca = age(s.CellsAt),
    fresh = v.IsConnected && !s.IsStale && a != null && a >= 0 && a < 6,
    p = s.PowerWatts,
    cells = s.CellVoltages || [],
    sensors = s.Sensors || [];
  if (state.s && state.s.DeviceId !== s.DeviceId) {
    put("day", "");
    recent = [];
    historyData({ series: [], hours: [], range: 24 });
    loaded = false;
  }
  if (v.s && !state.s) {
    put("queryStatus", "Consultando historial…");
    $("queryStatus").hidden = false;
  }
  if (v.dark !== state.dark) {
    document.body.classList.toggle("night", !!v.dark);
    requestAnimationFrame(() => {
      draw();
      spark();
    });
  }
  if (!v.IsConnected || s.IsStale) recent = [];
  if (
    fresh &&
    recent.length &&
    Date.parse(s.Timestamp) - Date.parse(recent[recent.length - 1].t) > 90000
  )
    recent = [];
  state = v;
  renderScanner(v);
  const charging = fresh && s.ChargeState === 1,
    discharging = fresh && s.ChargeState === 2;
  document.body.dataset.flow = charging
    ? "in"
    : discharging
      ? "out"
      : fresh
        ? "idle"
        : "saved";
  const connected = v.IsConnected,
    diagnostic = connected && v.telemetry === false;
  put(
    "link",
    connected
      ? v.name || "Conectada"
      : v.IsConnecting
        ? "Conectando…"
        : "Conectar",
  );
  $("link").classList.toggle("connected", !!connected);
  $("link").setAttribute(
    "aria-label",
    connected
      ? "Conectada a " + (v.name || "la batería") + ". Ver conexión"
      : "Ver conexión Bluetooth",
  );
  put(
    "manage",
    connected
      ? "Conectada a " + v.name
      : v.IsConnecting
        ? "Ver conexión"
        : "Buscar batería",
  );
  put(
    "bgNote",
    diagnostic
      ? "Se necesita un canal de lectura activo."
      : connected
        ? "Mantiene una notificación durante esta conexión."
        : "Disponible al conectar la batería.",
  );
  $("link").hidden = !v.s && page === 0;
  $("noEnergy").hidden = $("noCells").hidden = !!v.s;
  $("analytics").hidden = $("cellDetails").hidden = !v.s;
  $("welcome").hidden = !!v.s;
  $("readings").hidden = !v.s;
  put(
    "greeting",
    diagnostic
      ? "Solo diagnóstico"
      : connected
        ? "Batería conectada"
        : v.IsConnecting
          ? "Conectando…"
          : "Conecta tu batería",
  );
  put(
    "hint",
    diagnostic
      ? "No hay canal de lectura. Desconecta y vuelve a intentarlo."
      : connected
        ? "Esperando la primera lectura de " + (v.name || "la batería") + "."
        : v.IsConnecting
          ? "Comprobando la conexión Bluetooth."
          : "Acerca el teléfono a tu MUST LP16-24300 y activa Bluetooth. Las lecturas se guardan solo en este teléfono.",
  );
  $("start").hidden = false;
  put("start", connected || v.IsConnecting ? "Ver conexión" : "Buscar batería");
  put("age", fresh ? (a === 0 ? "Ahora" : "Hace " + since(a)) : "");

  $("empty").hidden = fresh;
  put(
    "empty",
    (v.IsConnecting
      ? "Conectando"
      : connected
        ? diagnostic
          ? "Solo diagnóstico"
          : "Sin actualizar"
        : "Sin conexión") +
      " · Última lectura " +
      (a != null && a >= 0
        ? "del " + stamp(Date.parse(s.Timestamp))
        : "sin fecha válida"),
  );
  $("energyAge").hidden = fresh;
  put(
    "energyAge",
    $("empty").textContent + ". Solo se suman los intervalos registrados.",
  );
  gauge(s.StateOfChargePercent);
  html(
    "flow",
    !fresh
      ? "Guardado"
      : charging
        ? glyph("M5 5l14 14M7 19h12V7", 18) + "Cargando"
        : discharging
          ? glyph("M5 19L19 5M7 5h12v12", 18) + "Descarga"
          : s.ChargeState === 3
            ? "En reposo"
            : "Sin estado",
  );
  put(
    "energy",
    fresh && Number.isFinite(f.Usable) ? fmt(f.Usable, 2, " kWh útiles") : "",
  );
  put("eta", charging ? "Hasta el 100 %" : "Autonomía");
  const estimate =
    (charging || discharging) &&
    Number.isFinite(f.Hours) &&
    (f.Charging == null || f.Charging === charging);
  put(
    "duration",
    estimate
      ? f.Hours < 1
        ? fmt(f.Hours * 60, 0, " min")
        : fmt(f.Hours, 1, " h")
      : "—",
  );
  put(
    "confidence",
    estimate && Number.isFinite(f.Low) && Number.isFinite(f.High)
      ? fmt(f.Low, 1) + "–" + fmt(f.High, 1, " h")
      : !fresh
        ? "Sin previsión"
        : "Reserva " + fmt(v.Reserve, 0, " %"),
  );
  put(
    "assumptions",
    "Reserva del " +
      fmt(v.Reserve, 0, " %") +
      ". Capacidad " +
      (s.FullCapacityAh ? "indicada por el BMS" : "nominal") +
      ". " +
      (estimate
        ? "Según la potencia reciente. Confianza " +
          (f.Confidence || "sin evaluar").toLowerCase() +
          ". "
        : "Sin previsión estable. ") +
      (charging
        ? "La carga puede ralentizarse al final."
        : discharging
          ? "La autonomía varía con el consumo."
          : ""),
  );
  put(
    "powerLabel",
    charging
      ? "Potencia de carga"
      : discharging
        ? "Potencia de salida"
        : "Potencia",
  );
  put(
    "power",
    fmt(Number.isFinite(p) && discharging ? Math.abs(p) : p, 0, " W"),
  );
  if (
    v.IsConnected &&
    !s.IsStale &&
    a != null &&
    a >= 0 &&
    a < 90 &&
    Number.isFinite(p) &&
    (!recent.length || recent[recent.length - 1].t !== s.Timestamp)
  ) {
    recent.push({ t: s.Timestamp, p });
    if (recent.length > 90) recent.shift();
    if (!page && fresh) spark();
  } else if (!fresh && !page) spark();
  const cellFresh = fresh && ca != null && ca >= 0 && ca <= 10;
  const ts = (cellFresh ? s.TemperaturesCelsius || [] : [])
    .concat([s.MaxCellTemperature])
    .filter(Number.isFinite);
  const health = glyph(
    "M12 21S2 15 2 8a5 5 0 0 1 10-1 5 5 0 0 1 10 1c0 7-10 13-10 13ZM5 12h4l2-3 2 6 2-3h4",
  );
  const cycles = glyph(
    "M3 11a9 9 0 0 1 16-5l2 3m0-6v6h-6M21 13a9 9 0 0 1-16 5l-2-3m0 6v-6h6",
  );
  const temp = glyph(
    "M9 14V5a3 3 0 0 1 6 0v9a5 5 0 1 1-6 0ZM12 9v9m6-13h3m-3 4h2",
  );
  html(
    "vitals",
    stat(health + "Salud", fmt(s.StateOfHealthPercent, 0, " %")) +
      stat(cycles + "Ciclos", fmt(s.CycleCount)) +
      stat(temp + "T. máxima", fmt(Math.max(...ts), 1, " °C")),
  );
  html(
    "electric",
    stat("Tensión", fmt(s.PackVoltageVolts, 2, " V")) +
      stat("Corriente", fmt(s.CurrentAmps, 2, " A")) +
      stat("Restante", fmt(s.RemainingCapacityAh, 1, " Ah")),
  );
  const valid = cells.filter(Number.isFinite);
  const min = Math.min(...valid),
    max = Math.max(...valid),
    mean = valid.reduce((a, b) => a + b, 0) / valid.length;
  const delta = fmt(s.CellDeltaMillivolts, 0, " mV");
  put(
    "spread",
    !valid.length
      ? "Sin lectura"
      : (cellFresh ? "Diferencia " : "Guardada · ") + delta,
  );
  put(
    "cellAge",
    ca == null
      ? valid.length ? "Guardado · sin hora" : "Sin lectura"
      : cellFresh && ca === 0
        ? "Ahora"
        : (cellFresh ? "Hace " : "Guardado · ") + since(ca),
  );
  $("cellDetails").classList.toggle("saved", !cellFresh);
  put(
    "sensorAge",
    "Sensores · " +
      $("cellAge").textContent +
      " · Sistema · " +
      (fresh ? $("age").textContent : "Última lectura " + since(a)),
  );
  html(
    "extremes",
    stat("Mínima", fmt(min, 3, " V")) +
      stat("Diferencia", delta) +
      stat("Máxima", fmt(max, 3, " V")),
  );
  const ratio = (x) => Math.max(6, Math.min(100, 60 + (x - mean) * 1800));
  html(
    "bars",
    Array.from({ length: 8 }, (_, i) =>
      Number.isFinite(cells[i])
        ? '<i style="height:' + ratio(cells[i]) + '%"></i>'
        : '<i class="absent" style="height:10%"></i>',
    ).join(""),
  );
  // Keep keyboard focus when telemetry changes the cell values.
  const focusedCell = Array.from($("cellList").children).indexOf(
    document.activeElement,
  );
  html(
    "cellList",
    Array.from({ length: Math.max(8, cells.length) }, (_, i) => {
      const x = cells[i],
        ok = Number.isFinite(x),
        mv = ok ? Math.round((x - mean) * 1000) : NaN;
      let width = ok ? Math.min(50, Math.abs(mv) * 2.5) : 0;
      return (
        '<button class="cell" onclick="inspectCell(' +
        i +
        ')" ' +
        (i >= 8 ? "disabled" : "") +
        "><span>C" +
        (i + 1) +
        '</span><div class="meter"><i style="width:' +
        width +
        "%;" +
        (mv < 0 ? "left:" + (50 - width) + "%" : "") +
        '"></i></div><sup>' +
        (min === max ? "" : x === min ? "mín" : x === max ? "máx" : "") +
        "</sup><small>" +
        (mv > 0 ? "+" : "") +
        fmt(mv, 0, " mV") +
        "</small><b>" +
        fmt(x, 3, " V") +
        "</b></button>"
      );
    }).join(""),
  );
  if (
    focusedCell >= 0 &&
    $("cellList").children[focusedCell] &&
    document.activeElement !== $("cellList").children[focusedCell]
  )
    $("cellList").children[focusedCell].focus({ preventScroll: true });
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
  let warnings = [];
  if (cells.length && fresh && !cellFresh)
    warnings.push("Celdas y sensores sin actualizar.");
  if (cells.length && cells.length !== 8)
    warnings.push("Perfil distinto de 8S.");
  if (cellFresh && s.CellDeltaMillivolts > 30)
    warnings.push("Diferencia superior a 30 mV. Revisa la tendencia.");
  if (fresh && Math.max(...ts) > 45)
    warnings.push("Lectura por encima de 45 °C.");
  if (
    fresh &&
    recent.length >= 10 &&
    Date.parse(s.Timestamp) - Date.parse(recent[recent.length - 10].t) < 20000
  ) {
    let avg = (r) => r.reduce((a, b) => a + b.p, 0) / r.length;
    let change = avg(recent.slice(-3)) - avg(recent.slice(-10, -3));
    if (Math.abs(change) > 250)
      warnings.push(
        "Cambio sostenido de " +
          fmt(change, 0, " W en 3 lecturas frente a las 7 anteriores."),
      );
  }
  put("risk", warnings.join(" "));
  $("risk").hidden = !warnings.length;
  html(
    "hardware",
    line("Dispositivo", v.name || "Sin vincular") +
      line(
        "Última lectura",
        s.Timestamp ? stamp(Date.parse(s.Timestamp)) : "—",
      ) +
      line("Estado", v.StatusMessage || "Sin conexión") +
      line("Packs del sistema", fmt(s.Packs)) +
      line("Completa · protocolo", fmt(s.FullCapacityAh, 2, " Ah")) +
      line("Salud informada por el BMS", fmt(s.StateOfHealthPercent, 0, " %")) +
      line("Ciclos BMS", fmt(s.CycleCount)) +
      line(
        "Restante / diseño",
        fmt(s.RemainingCapacityAh, 2) +
          " / " +
          fmt(s.DesignedCapacityAh, 0, " Ah"),
      ),
  );
  for (let k of ["auto", "dark", "bg"]) $(k).checked = !!v[k];
  $("refresh").disabled = $("bg").disabled = !v.IsConnected || diagnostic;
  put(
    "autoNote",
    !v.name && !connected
      ? "Se usará la última batería que conectes."
      : "Si se pierde la conexión, se volverá a intentar.",
  );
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
  if (!loaded && !$("calc").contains(document.activeElement)) {
    put("scenarioNote", "Simulación · Ajusta la carga inicial y el consumo.");
    $("reserve").value = v.Reserve;
    if (s.StateOfChargePercent != null) {
      $("level").value = s.StateOfChargePercent;
      put(
        "scenarioNote",
        "Simulación · Carga inicial del " +
          stamp(Date.parse(s.Timestamp)) +
          ". Ajustable.",
      );
      loaded = true;
    }
    calculate();
  }
}
function calculate() {
  for (let k of ["reserve", "level", "eff"])
    $(k).previousElementSibling.value = $(k).value + " %";
  $("efficiency").hidden = $("eff").disabled = !$("ac").checked;
  const decimal = (field) => {
    const value = $(field).value.trim();
    return /^([0-9]+([.,][0-9]+)?|[.,][0-9]+)$/.test(value)
      ? Number(value.replace(",", "."))
      : NaN;
  };
  let w = decimal("load"),
    k = decimal("capacity");
  $("load").setAttribute("aria-invalid", !(w >= 1 && Number.isFinite(w)));
  $("capacity").setAttribute("aria-invalid", !(k >= 0.1 && k <= 100));
  put(
    "result",
    Number.isFinite(w) && w >= 1 && k >= 0.1 && k <= 100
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
      : !(w >= 1 && Number.isFinite(w))
        ? "Introduce al menos 1 W."
        : "Introduce entre 0,1 y 100 kWh.",
  );
}
function scenario(w) {
  loaded = true;
  $("load").value = w;
  calculate();
}
$("calc").oninput = (event) => {
  if (event.target === $("level"))
    put("scenarioNote", "Simulación · Carga inicial ajustada manualmente.");
  loaded = true;
  calculate();
};
// Canvas colors are constant for the duration of each draw.
let palette = {};
const color = (k) =>
  palette[k] ||
  (palette[k] = getComputedStyle(document.body).getPropertyValue("--" + k));
const localDate = new Intl.DateTimeFormat("es", {
  day: "numeric",
  month: "short",
  hour: "2-digit",
  minute: "2-digit",
});
const stamp = (t) => (Number.isFinite(t) ? localDate.format(t) : "—");
const hour = 3600000;
function surface(id) {
  palette = {};
  let el = $(id),
    w = el.clientWidth,
    h = el.clientHeight,
    d = devicePixelRatio;
  el.width = w * d;
  el.height = h * d;
  let ctx = el.getContext("2d");
  ctx.scale(d, d);
  ctx.font =
    Math.min(
      16,
      Math.max(12, parseFloat(getComputedStyle(document.body).fontSize) * 0.75),
    ) + "px system-ui";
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
  if (!$("spark").clientWidth) return;
  let [c, w, h] = surface("spark");
  if (recent.length < 2 || document.body.dataset.flow === "saved") {
    stroke(c, 0, h / 2, w, h / 2, "line");
    return;
  }
  let end = Date.parse(recent[recent.length - 1].t),
    max = Math.max(...recent.map((x) => x.p)),
    min = Math.min(...recent.map((x) => x.p)),
    mid = (min + max) / 2;
  let prev;
  for (let r of recent) {
    let t = Date.parse(r.t),
      x = w - ((end - t) * w) / 90000,
      y = h / 2 - ((r.p - mid) / Math.max(60, max - min)) * (h - 6);
    if (prev && t > prev.t && t - prev.t < 6000)
      stroke(c, prev.x, prev.y, x, y, r.p >= 0 ? "mint" : "blue", 2.5);
    prev = { x, y, t };
  }
}
let requestedRange = 24;
function requestRange(hours) {
  requestedRange = hours;
  $("retryHistory").hidden = true;
  $("queryStatus").hidden = false;
  put("queryStatus", "Consultando historial…");
  send("range/" + hours);
}
function historyFailure() {
  put(
    "queryStatus",
    "No se pudo actualizar el historial. Los datos anteriores se conservan.",
  );
  $("queryStatus").hidden = $("retryHistory").hidden = false;
}
$("retryHistory").onclick = () => requestRange(requestedRange);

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
  if ((page !== 1 && page !== 2) || !$("chart").clientWidth) return;
  let [c, w, h] = surface("chart"),
    key = $("metric").value;
  $("compare").hidden = key !== "P";
  let data = historySet.series.filter(
    (x) => x.B >= lo && x.A <= hi && Number.isFinite(x[key]),
  );
  $("in").disabled = !data.length || hi - lo <= (end - start) / 60 + 1;
  $("out").disabled = hi - lo >= end - start - 1;
  $("pan").hidden = $("out").disabled;
  $("earlier").disabled = lo <= start;
  $("later").disabled = hi >= end;

  put(
    "chartHint",
    key === "P"
      ? "Potencia media · + carga / − descarga" +
          ($("overlay").checked ? " · Nivel de carga del 0 al 100 %" : "")
      : units[key] + " · Hora local",
  );
  if (!data.length) {
    $("prev").disabled = $("next").disabled = true;
    html("tooltip", "Sin mediciones en este intervalo");
    c.textAlign = "center";
    c.fillText(
      $("queryStatus").hidden ? "Elige otro periodo" : "—",
      w / 2,
      h / 2,
    );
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
  const top = 25,
    bottom = h - 31;
  const X = (t) => 5 + ((w - 10) * (t - lo)) / (hi - lo),
    Y = (v) => bottom - ((bottom - top) * (v - min)) / (max - min);
  const n = key[0] === "X" ? 3 : key === "P" || key === "Soc" ? 0 : 2;
  for (let v of [min, max]) {
    stroke(c, 4, Y(v), w - 3, Y(v), "line");
    c.fillText(fmt(v, n), 5, Y(v) - 6);
  }
  if (key === "P") {
    stroke(c, 0, Y(0), w, Y(0), "sub");
    if (Y(0) > top + 22 && Y(0) < bottom - 22) c.fillText("0", 5, Y(0) - 5);
    if ($("overlay").checked) {
      c.textAlign = "right";
      c.fillStyle = color("mint");
      c.fillText("100 %", w - 5, top - 6);
      c.fillText("0 %", w - 5, bottom - 6);
      c.textAlign = "left";
      c.fillStyle = color("sub");
    }
  }
  const shortAxis = c.measureText(stamp(lo) + stamp(hi)).width > w - 20;
  const axis = (t) =>
    !shortAxis
      ? stamp(t)
      : new Date(t).toLocaleString(
          "es",
          hi - lo <= 24 * hour
            ? { hour: "2-digit", minute: "2-digit" }
            : { day: "numeric", month: "short" },
        );
  c.fillText(axis(lo), 4, h - 5);
  c.textAlign = "right";
  c.fillText(axis(hi), w - 4, h - 5);
  let prev, near;
  for (let r of data) {
    let t = (r.A + r.B) / 2,
      x = X(t),
      y = Y(r[key]);
    if (key === "P") {
      c.globalAlpha = 0.2;
      stroke(c, x, Y(r.L), x, Y(r.H), "blue", 2);
      c.globalAlpha = 1;
    }
    if (prev && r.A - prev.B <= 10000 && r.C >= r.B - r.A && prev.full)
      stroke(c, prev.x, prev.y, x, y, "blue", 1.7);
    c.fillStyle = color("blue");
    c.fillRect(x - 1.25, y - 1.25, 2.5, 2.5);
    if (key === "P" && $("overlay").checked && Number.isFinite(r.Soc)) {
      c.fillStyle = color("mint");
      c.fillRect(x - 1, bottom - ((bottom - top) * r.Soc) / 100, 2, 2);
    }
    prev = { x, y, B: r.B, full: r.C >= r.B - r.A };
    if (!near || Math.abs(t - (cursor || hi)) < near.diff)
      near = { r, x, diff: Math.abs(t - (cursor || hi)) };
  }
  let r = near.r;
  $("prev").disabled = data[0] === r;
  $("next").disabled = data[data.length - 1] === r;
  stroke(c, near.x, top, near.x, bottom, "amber");
  c.beginPath();
  c.arc(near.x, Y(r[key]), 4, 0, 2 * Math.PI);
  c.fillStyle = color("amber");
  c.fill();
  const value = fmt(r[key], n) + " " + units[key].split(" · ")[1];
  html(
    "tooltip",
    '<div class="row"><span>' +
      stamp(r.A) +
      "</span><b>" +
      value +
      "</b></div>" +
      (key === "P"
        ? "Mín. " +
          fmt(r.L) +
          " W · Máx. " +
          fmt(r.H) +
          " W · SOC " +
          fmt(r.Soc, 1, " %")
        : ""),
  );
}
function stepReading(direction) {
  const key = $("metric").value;
  const times = historySet.series
    .filter((r) => r.B >= lo && r.A <= hi && Number.isFinite(r[key]))
    .map((r) => (r.A + r.B) / 2);
  if (!times.length) return;
  const at = cursor || hi;
  const nearest = times.reduce((a, b) =>
    Math.abs(a - at) <= Math.abs(b - at) ? a : b,
  );
  cursor = times[times.indexOf(nearest) + direction] || nearest;
  draw();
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
// Rem-based thresholds also account for the user's WebView text scale.
function fitText() {
  const columns =
    window.innerWidth /
    parseFloat(getComputedStyle(document.documentElement).fontSize);
  document.body.classList.toggle("largeText", columns < 19);
}
fitText();
window.onresize = () => {
  fitText();
  draw();
  spark();
};
const kwh = (x) => fmt(x / 1000, 2, " kWh");
const sum = (arr, key) => arr.reduce((a, b) => a + b[key], 0);
function historyData(data) {
  let reset =
    historySet.range !== data.range || !hi || !historySet.series.length;
  historySet = data;
  requestedRange = data.range;
  $("queryStatus").hidden = $("retryHistory").hidden = true;
  let { series, range, hours, total, input } = data;
  html(
    "ranges",
    ranges
      .map(
        (v, i) =>
          '<button class="' +
          (range === v ? "active" : "") +
          '" aria-pressed="' +
          (range === v) +
          '" onclick="requestRange(' +
          v +
          ')">' +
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
      stat("Carga de hoy", valid ? kwh(sum(daily, 1)) : "—", "in") +
      stat("Descarga de hoy", valid ? kwh(sum(daily, 2)) : "—", "out");
  let count = sum(series, "N"),
    covered = sum(series, "C"),
    span = range ? range * hour : series.length ? Date.now() - series[0].A : 0;
  put(
    "coverage",
    count.toLocaleString("es") +
      " muestras · cobertura " +
      (span && covered
        ? fmt(Math.min(100, (covered / span) * 100), 1, " %")
        : "—"),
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
  const firstDay = new Date(today);
  firstDay.setDate(today.getDate() - 83);
  for (let [t, i, o, c] of hours) {
    if (t < firstDay.getTime()) continue;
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
    d.setDate(d.getDate() - 83 + i);
    return d;
  });
  html(
    "heat",
    dayKeys
      .map((d) => {
        let o = days[d.toDateString()];
        return (
          '<button aria-label="' +
          d.toLocaleDateString("es") +
          " " +
          (o == null ? "sin datos" : kwh(o)) +
          '" style="background:' +
          (o == null ? "var(--line)" : "var(--blue)") +
          ";opacity:" +
          (o == null
            ? 1
            : 0.18 + (0.82 * o) / Math.max(1, ...Object.values(days))) +
          '"></button>'
        );
      })
      .join(""),
  );
  all("#heat button").forEach(
    (b, i) =>
      (b.onclick = () =>
        put(
          "day",
          dayKeys[i].toLocaleDateString("es") +
            " · " +
            (days[dayKeys[i].toDateString()] == null
              ? "Sin datos"
              : kwh(days[dayKeys[i].toDateString()])),
        )),
  );
  if (!$("day").textContent) put("day", "Toca un día para ver su descarga.");
  put(
    "peak",
    dist[peak]
      ? "Mayor descarga acumulada a las " + peak + " h."
      : Object.keys(days).length
        ? "Sin descarga registrada."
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
