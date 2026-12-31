"use strict";
// Map services. Change them here to use your own server.
const TILES = "https://tile.openstreetmap.org/{z}/{x}/{y}.png";
const ROUTER = "https://router.project-osrm.org/route/v1/driving/";
const SEARCH = "https://nominatim.openstreetmap.org/";

const $ = id => document.getElementById(id);
const icon = body => `<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">${body}</svg>`;
const TYPES = {
  POTHOLE: {name: "Pothole", many: "potholes", icon: icon('<path d="M2 9h4l2 5h8l2-5h4"/><path d="M10 14l1 3h3"/>')},
  ACCIDENT: {name: "Accident", many: "accidents", icon: icon('<path d="M12 3 2.5 20h19z"/><path d="M12 10v4M12 17v.1"/>')},
  ROADWORK: {name: "Roadworks", many: "roadworks", icon: icon('<path d="M10 4h4l4 15H6z"/><path d="M8.5 10h7M7.5 15h9M3 19h18"/>')},
  FLOOD: {name: "Flood", many: "floods", icon: icon('<path d="M2 9c3-3 5 3 8 0s5 3 8 0 3-1 4 0M2 16c3-3 5 3 8 0s5 3 8 0 3-1 4 0"/>')},
  OBSTACLE: {name: "Obstacle", many: "obstacles", icon: icon('<path d="M5 7h14v12H5zM5 12h14M12 7v5"/>')},
};
const LEVELS = ["", "Light", "Medium", "Serious"];

const map = L.map("map", {zoomControl: false}).setView([33.5731, -7.5898], 12);
L.control.zoom({position: "topright"}).addTo(map);
L.tileLayer(TILES, {maxZoom: 19, attribution: '&copy; <a href="https://www.openstreetmap.org/copyright">OpenStreetMap</a> contributors, routes by <a href="https://project-osrm.org">OSRM</a>'}).addTo(map);

const places = {from: null, to: null};  // {lat, lon, name}
const ends = {};
let routes = [], selected = 0, lines = [], hazards = [], placing = false, spot = null, checking = 0;
const markers = new Map();
let me = null, creating = false, afterSignIn = null;

// ---------------------------------------------------------------- helpers

/** Random name of this window, so only this window sees the example reports it asked for. */
const visitor = (() => {
  const fresh = Array.from(crypto.getRandomValues(new Uint8Array(16)), b => b.toString(16).padStart(2, "0")).join("");
  try {
    if (!sessionStorage.getItem("triq.visitor")) sessionStorage.setItem("triq.visitor", fresh);
    return sessionStorage.getItem("triq.visitor");
  } catch { return fresh; }
})();

function el(tag, className, text) {
  const e = document.createElement(tag);
  if (className) e.className = className;
  if (text !== undefined) e.textContent = text;
  return e;
}
function pin(type) {
  const e = el("span", "pin " + type);
  e.innerHTML = TYPES[type].icon;
  return e;
}
function say(text) {
  $("message").textContent = text || "";
  $("message").hidden = !text;
}
async function api(method, path, body) {
  let r;
  try { r = await fetch("api/" + path, {method, body, headers: {"X-Triq-Visitor": visitor}}); }
  catch { throw new Error("Triq did not answer. Check that it is running, then reload this page."); }
  const data = await r.json().catch(() => ({error: "Triq did not answer. Try again in a minute."}));
  if (r.status === 401 && me) showMe(null);
  if (!r.ok) throw new Error(data.error);
  return data;
}
async function online(url, service) {
  let r;
  try { r = await fetch(url, {signal: AbortSignal.timeout(15000)}); }
  catch { throw new Error(`The ${service} did not answer. Check your internet connection and try again.`); }
  if (!r.ok && r.status !== 400) throw new Error(`The ${service} is busy. Try again in a minute.`);
  return r.json();
}
function ago(time) {
  const m = Math.max(0, Math.round((Date.now() - time) / 60000));
  if (m < 1) return "just now";
  if (m < 60) return m + " min ago";
  if (m < 48 * 60) return Math.round(m / 60) + " h ago";
  return Math.round(m / 1440) + " days ago";
}
const km = m => m < 950 ? Math.round(m / 50) * 50 + " m" : (m / 1000).toFixed(1) + " km";
const minutes = s => { const m = Math.max(1, Math.round(s / 60)); return m < 60 ? m + " min" : Math.floor(m / 60) + " h " + String(m % 60).padStart(2, "0"); };
function summary(hits) {
  const n = {};
  hits.forEach(h => n[h.hazard.type] = (n[h.hazard.type] || 0) + 1);
  return Object.keys(TYPES).filter(t => n[t])
    .map(t => n[t] + " " + (n[t] === 1 ? TYPES[t].name.toLowerCase() : TYPES[t].many)).join(", ");
}
const stored = (key, fallback) => { try { return JSON.parse(localStorage.getItem(key)) ?? fallback; } catch { return fallback; } };
const store = (key, value) => { try { localStorage.setItem(key, JSON.stringify(value)); } catch { /* private window */ } };

// ---------------------------------------------------------------- places

function setPlace(which, place) {
  places[which] = place;
  $(which).value = place.name;
  $(which + "-results").replaceChildren();
  if (ends[which]) ends[which].remove();
  const mark = el("div", "end" + (which === "to" ? " b" : ""), which === "to" ? "B" : "A");
  ends[which] = L.marker([place.lat, place.lon], {icon: L.divIcon({className: "", html: mark, iconSize: [26, 26]}), interactive: false}).addTo(map);
}
for (const which of ["from", "to"]) {
  $(which).addEventListener("input", () => { places[which] = null; $(which + "-results").replaceChildren(); });
}
/** The map often has the same place more than once, for example every platform of a station. */
function withoutTwins(options) {
  return options.filter((o, i) => !options.slice(0, i).some(p => p.name === o.name && map.distance([p.lat, p.lon], [o.lat, o.lon]) < 1000));
}
/** Finds the typed address. Returns false while the user still has to pick one of several places. */
async function resolve(which) {
  if (places[which]) return true;
  const text = $(which).value.trim();
  if (!text) { $(which).focus(); throw new Error(which === "from" ? "Enter where you start." : "Enter where you are going."); }
  const c = map.getCenter();
  const box = [c.lng - 1, c.lat + 1, c.lng + 1, c.lat - 1].join(",");
  const found = await online(SEARCH + "search?format=jsonv2&limit=4&viewbox=" + box + "&q=" + encodeURIComponent(text), "place search");
  if (!found.length) throw new Error(`"${text}" was not found. Try adding the city, or click the place on the map.`);
  const options = withoutTwins(found.map(f => ({lat: +f.lat, lon: +f.lon, name: f.display_name.split(",").slice(0, 3).join(",")})));
  if (options.length === 1) { setPlace(which, options[0]); return true; }
  $(which + "-results").replaceChildren(...options.map(o => {
    const li = el("li"), b = el("button", "", o.name);
    b.type = "button";
    b.onclick = () => { setPlace(which, o); if ($("from").value && $("to").value) check(); };
    li.append(b);
    return li;
  }));
  return false;
}
$("locate").onclick = () => {
  if (!navigator.geolocation) return say("Your browser cannot share your location. Click your start on the map.");
  say("Looking for your location...");
  navigator.geolocation.getCurrentPosition(p => {
    say("");
    setPlace("from", {lat: p.coords.latitude, lon: p.coords.longitude, name: "My location"});
    map.setView([p.coords.latitude, p.coords.longitude], 14);
  }, () => say("Your location is not available. Click your start on the map instead."), {timeout: 10000});
};
map.on("click", e => {
  if (placing) return place(e.latlng);
  const box = el("div"), row = el("div", "row");
  box.append(el("b", "", "Use this place"));
  for (const [which, text] of [["from", "Start here"], ["to", "Go here"]]) {
    const b = el("button", "", text);
    b.onclick = () => {
      setPlace(which, {lat: e.latlng.lat, lon: e.latlng.lng, name: "Point on the map"});
      map.closePopup();
      if (places.from && places.to) check();
    };
    row.append(b);
  }
  box.append(row);
  L.popup().setLatLng(e.latlng).setContent(box).openOn(map);
});

// ---------------------------------------------------------------- the trip

$("trip").onsubmit = e => { e.preventDefault(); check(); };

async function check() {
  const id = ++checking;
  $("go").disabled = true;
  $("go").textContent = "Checking...";
  say("");
  try {
    if (!await resolve("from")) return say("Which start did you mean?");
    if (!await resolve("to")) return say("Which destination did you mean?");
    const a = places.from, b = places.to;
    const data = await online(`${ROUTER}${a.lon},${a.lat};${b.lon},${b.lat}?alternatives=3&overview=full&geometries=geojson`, "route service");
    if (id !== checking) return;
    if (data.code !== "Ok") throw new Error("No road was found between these two places.");
    routes = data.routes.map(r => ({seconds: r.duration, metres: r.distance, points: r.geometry.coordinates.map(([lon, lat]) => [lat, lon])}));
    await checkHazards();
    selected = best();
    draw(true);
  } catch (e) {
    say(e.message);
  } finally {
    if (id === checking) { $("go").disabled = false; $("go").textContent = "Check my road"; }
  }
}
const routeText = () => routes.map(r => r.points.map(p => p[0].toFixed(5) + "," + p[1].toFixed(5)).join(" ")).join("\n");
async function checkHazards() {
  const checks = await api("POST", "check", routeText());
  routes.forEach((r, i) => Object.assign(r, checks[i]));
}
/** The best route is the shortest one in time, once the estimated delays are added. */
const best = () => routes.reduce((b, r, i) => r.seconds + r.cost * 60 < routes[b].seconds + routes[b].cost * 60 ? i : b, 0);

function draw(fit) {
  lines.forEach(l => l.remove());
  lines = [];
  const order = routes.map((_, i) => i).filter(i => i !== selected).concat(selected);
  for (const i of order) {
    const on = i === selected;
    lines.push(L.polyline(routes[i].points, {color: "#14161a", weight: on ? 10 : 7, opacity: on ? 1 : .35, interactive: false}).addTo(map));
    lines.push(L.polyline(routes[i].points, {color: on ? "#ffc22e" : "#8d959e", weight: on ? 6 : 4, bubblingMouseEvents: false}).addTo(map).on("click", e => placing ? place(e.latlng) : choose(i)));
  }
  if (fit) map.fitBounds(L.latLngBounds(routes.flatMap(r => r.points)), {padding: [50, 50]});
  showResult();
  showMarkers();
}
function choose(i) { selected = i; draw(false); }

function showResult() {
  const r = routes[selected], top = best(), serious = r.hits.filter(h => h.hazard.type === "ACCIDENT" || h.hazard.level === 3);
  $("result").hidden = false;
  $("welcome").hidden = true;
  $("verdict").textContent = !r.hits.length ? "No reported problems" : serious.length ? "Be careful on this road" : r.hits.length === 1 ? "1 thing to know" : r.hits.length + " things to know";
  $("verdict").style.color = !r.hits.length ? "var(--ok)" : serious.length ? "var(--accident)" : "var(--accent)";
  $("verdict-detail").textContent = r.hits.length ? "On this road: " + summary(r.hits) + "." : "Nobody has reported anything on this road.";

  $("options").replaceChildren(...routes.map((o, i) => {
    const b = el("button", "option");
    b.type = "button";
    b.setAttribute("aria-pressed", i === selected);
    b.append(el("b", "", minutes(o.seconds)), el("span", "best", i === top && routes.length > 1 ? "Best choice" : ""));
    b.append(el("small", "", km(o.metres) + (o.hits.length ? ", " + summary(o.hits) : ", nothing reported")), el("small", "", o.cost >= 1 ? "about +" + Math.round(o.cost) + " min" : ""));
    b.onclick = () => choose(i);
    return b;
  }));

  $("hazards").replaceChildren(...r.hits.map(({at, hazard: h}) => {
    const li = el("li"), b = el("button"), top = el("div", "item-top"), sub = el("div", "item-sub");
    b.type = "button";
    top.append(el("span", "", TYPES[h.type].name), el("span", "", at < 50 ? "at the start" : "after " + km(at)));
    sub.append([LEVELS[h.level], h.note, ago(h.lastSeen)].filter(Boolean).join(" · ") + " ");
    if (h.sample) sub.append(el("span", "tag", "Example"));
    b.append(top, sub);
    b.onclick = () => { map.setView([h.lat, h.lon], Math.max(map.getZoom(), 15)); markers.get(h.id)?.openPopup(); };
    li.append(pin(h.type), b);
    return li;
  }));
  $("sample").textContent = hazards.some(h => h.sample) ? "Remove the example" : "Show an example";
}
$("sample").onclick = async () => {
  try {
    hazards = hazards.some(h => h.sample) ? await api("DELETE", "samples") : await api("POST", "samples", routeText());
    await checkHazards();
    selected = best();
    draw(false);
  } catch (e) { say(e.message); }
};

// ---------------------------------------------------------------- first screen

const LEGEND = {POTHOLE: "Stays 120 days", ACCIDENT: "Stays 3 hours", ROADWORK: "Stays 14 days", FLOOD: "Stays 12 hours", OBSTACLE: "Stays 6 hours"};
$("legend").append(...Object.keys(TYPES).map(t => {
  const li = el("li"), text = el("div");
  text.append(el("b", "", TYPES[t].name), el("small", "", LEGEND[t] + ", longer if confirmed"));
  li.append(pin(t), text);
  return li;
}));
$("try").onclick = async () => {
  setPlace("from", {lat: 33.5906, lon: -7.5911, name: "Casa-Voyageurs, Casablanca"});
  setPlace("to", {lat: 33.5948, lon: -7.6705, name: "Ain Diab, Casablanca"});
  await check();
  if (routes.length && !hazards.some(h => h.sample)) $("sample").click();
};

// ---------------------------------------------------------------- reports on the map

function showMarkers() {
  const near = new Set(routes[selected]?.hits.map(h => h.hazard.id));
  const alive = new Set(hazards.map(h => h.id));
  for (const [id, m] of markers) if (!alive.has(id)) { m.remove(); markers.delete(id); }
  for (const h of hazards) {
    const off = routes.length > 0 && !near.has(h.id), size = off ? 22 : 32;
    const image = L.divIcon({className: "marker" + (off ? " off" : ""), html: pin(h.type), iconSize: [size, size]});
    let m = markers.get(h.id);
    if (m) m.setIcon(image);
    else {
      m = L.marker([h.lat, h.lon], {icon: image, alt: TYPES[h.type].name}).bindPopup(() => popup(h.id)).addTo(map);
      markers.set(h.id, m);
    }
    m.setZIndexOffset(off ? 0 : 500);
  }
}
function popup(id) {
  const h = hazards.find(x => x.id === id), box = el("div"), title = el("p");
  if (!h) return box;
  title.append(el("b", "", TYPES[h.type].name + ", " + LEVELS[h.level].toLowerCase()));
  if (h.sample) title.append(" ", el("span", "tag", "Example"));
  box.append(title);
  if (h.note) box.append(el("p", "", h.note));
  box.append(el("p", "item-sub", (h.confirmations ? "Confirmed " : "Reported ") + ago(h.lastSeen) + (h.confirmations ? `, by ${h.confirmations} more` : "")));
  if (h.photo) { const img = el("img"); img.src = "photos/" + h.id + ".jpg"; img.alt = "Photo of the problem"; box.append(img); }
  if (h.sample) return box;
  if (h.voted) { box.append(el("p", "item-sub", "Thanks, you already answered.")); return box; }
  const row = el("div", "row");
  const choices = h.mine ? [["DELETE", "hazards/" + id, "Remove my report"]]
    : [["POST", `hazards/${id}/confirm`, "Still there"], ["POST", `hazards/${id}/gone`, "Gone"]];
  for (const [method, path, text] of choices) {
    const b = el("button", "", text);
    b.onclick = () => signedIn("Sign in to answer, so everyone counts once.", async () => {
      b.disabled = true;
      try { await api(method, path); map.closePopup(); await refresh(); }
      catch (e) { b.disabled = false; map.closePopup(); say(e.message); }
    });
    row.append(b);
  }
  box.append(row);
  return box;
}
/** New reports appear by themselves, also on the trip that is open. */
async function refresh() {
  hazards = await api("GET", "hazards");
  if (routes.length) { await checkHazards(); showResult(); }
  showMarkers();
}

// ---------------------------------------------------------------- reporting

$("types").append(...Object.entries(TYPES).map(([type, t], i) => {
  const label = el("label"), input = el("input"), body = el("span");
  Object.assign(input, {type: "radio", name: "type", value: type, defaultChecked: i === 0});
  body.append(pin(type), t.name);
  label.append(input, body);
  return label;
}));
function stopPlacing() { placing = false; $("placing").hidden = true; document.body.classList.remove("placing"); }
$("report").onclick = () => signedIn("Sign in to report a problem.", startPlacing);
function startPlacing() { map.closePopup(); placing = true; $("placing").hidden = false; document.body.classList.add("placing"); }
$("placing-cancel").onclick = stopPlacing;
document.addEventListener("keydown", e => { if (e.key === "Escape" && placing) stopPlacing(); });
function place(where) { spot = where; stopPlacing(); openReport(); }
function openReport() {
  $("report-form").reset();
  $("photo-result").hidden = $("report-error").hidden = true;
  $("report-dialog").showModal();
}
$("report-cancel").onclick = () => $("report-dialog").close();

$("photo").onchange = async () => {
  const file = $("photo").files[0], out = $("photo-result");
  out.hidden = true;
  if (!file || $("report-form").elements.type.value !== "POTHOLE") return;
  out.hidden = false;
  out.textContent = "Looking for potholes in the photo...";
  try {
    const seen = await api("POST", "photo", file);
    if ($("photo").files[0] !== file) return;
    if (seen.potholes) {
      $("report-form").elements.level.value = seen.level;
      out.textContent = `Found ${seen.potholes} ${seen.potholes === 1 ? "pothole" : "potholes"}, rated ${LEVELS[seen.level].toLowerCase()}. Change it if that looks wrong.`;
    } else out.textContent = "No pothole was recognised. You can still send the report.";
  } catch (e) { out.textContent = e.message; }
};
$("report-form").onsubmit = async e => {
  e.preventDefault();
  const f = $("report-form").elements, send = $("report-send");
  send.disabled = true;
  $("report-error").hidden = true;
  try {
    const q = new URLSearchParams({type: f.type.value, level: f.level.value, lat: spot.lat, lon: spot.lng, note: $("note").value});
    await api("POST", "hazards?" + q, $("photo").files[0]);
    $("report-dialog").close();
    say("Thanks, your report is on the map.");
    await refresh();
  } catch (err) {
    $("report-error").textContent = err.message;
    $("report-error").hidden = false;
  } finally { send.disabled = false; }
};

// ---------------------------------------------------------------- account

function showMe(name) {
  me = name;
  $("account").textContent = me || "Sign in";
}
/** Runs the action now, or after signing in. */
function signedIn(why, action) {
  if (me) return action();
  openAccount(why, action);
}
function openAccount(why, action) {
  afterSignIn = action || null;
  $("account-form").reset();
  $("account-hint").textContent = why || "";
  $("account-hint").hidden = !why;
  setCreating(false);
  $("account-dialog").showModal();
}
function setCreating(on) {
  creating = on;
  $("account-title").textContent = $("account-send").textContent = on ? "Create account" : "Sign in";
  $("account-switch").textContent = on ? "I already have an account" : "New here? Create an account";
  $("account-password").autocomplete = on ? "new-password" : "current-password";
  $("account-password").placeholder = on ? "At least 8 characters" : "";
  $("account-error").hidden = true;
}
$("account").onclick = () => {
  if (!me) return openAccount();
  $("me-title").textContent = "Signed in as " + me;
  $("me-error").hidden = true;
  $("delete-account").textContent = "Delete my account";
  $("me-dialog").showModal();
};
$("account-switch").onclick = () => setCreating(!creating);
$("account-cancel").onclick = () => $("account-dialog").close();
$("account-form").onsubmit = async e => {
  e.preventDefault();
  $("account-send").disabled = true;
  $("account-error").hidden = true;
  try {
    const form = new URLSearchParams({name: $("account-name").value, password: $("account-password").value});
    showMe((await api("POST", creating ? "register" : "login", form.toString())).name);
    const next = afterSignIn;
    $("account-dialog").close();
    await refresh();
    if (next) await next();
  } catch (err) {
    $("account-error").textContent = err.message;
    $("account-error").hidden = false;
  } finally { $("account-send").disabled = false; }
};
$("me-close").onclick = () => $("me-dialog").close();
async function leave(method, path, text) {
  try {
    await api(method, path);
    showMe(null);
    $("me-dialog").close();
    say(text);
    await refresh();
  } catch (e) { $("me-error").textContent = e.message; $("me-error").hidden = false; }
}
$("logout").onclick = () => leave("POST", "logout", "You are signed out.");
$("delete-account").onclick = e => {
  const sure = "Really delete? Click again";
  if (e.target.textContent !== sure) { e.target.textContent = sure; return; }
  leave("DELETE", "me", "Your account is deleted.");
};

// ---------------------------------------------------------------- saved trips

function showTrips() {
  const trips = stored("triq.trips", []);
  $("saved").hidden = !trips.length;
  $("trips").replaceChildren(...trips.map((t, i) => {
    const li = el("li"), open = el("button", "open", t.from.name + " → " + t.to.name), remove = el("button", "", "Remove");
    open.title = open.textContent;
    open.onclick = () => { setPlace("from", t.from); setPlace("to", t.to); check(); };
    remove.onclick = () => { store("triq.trips", trips.filter((_, k) => k !== i)); showTrips(); };
    li.append(open, remove);
    return li;
  }));
}
$("save").onclick = () => {
  if (!places.from || !places.to) return;
  const trips = stored("triq.trips", []), t = {from: places.from, to: places.to};
  if (!trips.some(x => JSON.stringify(x) === JSON.stringify(t))) store("triq.trips", [...trips, t]);
  showTrips();
  say("Trip saved. Next time, check it with one click.");
};

showTrips();
api("GET", "me").then(r => showMe(r.name)).catch(() => {});
refresh().catch(e => say(e.message));
setInterval(() => { if (!document.hidden) refresh().catch(() => {}); }, 20000);
