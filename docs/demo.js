"use strict";
// GitHub Pages cannot run the Java server, so this file answers the page's "api/" calls in the browser.
// Reports stay in this browser. The rules are the same as in RouteChecker.java and Hazard.java.
(() => {
  const MINUTE = 60000, HOUR = 60 * MINUTE, DAY = 24 * HOUR;
  const RULES = {  // time a report stays without a new confirmation, minutes lost for level 1, 2 and 3
    POTHOLE: [120 * DAY, 0.3, 1, 2], ACCIDENT: [3 * HOUR, 4, 8, 15], ROADWORK: [14 * DAY, 2, 4, 8],
    FLOOD: [12 * HOUR, 3, 8, 20], OBSTACLE: [6 * HOUR, 1, 3, 6],
  };
  const KEY = "triq.demo.reports", MAX_METRES = 35, PER_DEGREE = 111320;
  let mine = [], samples = [];
  try { mine = JSON.parse(localStorage.getItem(KEY)) || []; } catch { /* private window */ }
  const save = () => { try { localStorage.setItem(KEY, JSON.stringify(mine)); } catch { /* private window */ } };
  const active = () => [...mine.filter(h => h.lastSeen + RULES[h.type][0] > Date.now()), ...samples];

  /** Finds the reports within 35 m of a route, in driving order. */
  function check(route, hazards) {
    const hits = [];
    for (const hazard of hazards) {
      let best = MAX_METRES, at = -1, driven = 0;
      const kx = PER_DEGREE * Math.cos(hazard.lat * Math.PI / 180);
      for (let i = 1; i < route.length; i++) {
        const [a, b] = [route[i - 1], route[i]];
        const ax = (a[1] - hazard.lon) * kx, ay = (a[0] - hazard.lat) * PER_DEGREE;
        const dx = (b[1] - a[1]) * kx, dy = (b[0] - a[0]) * PER_DEGREE, length = Math.hypot(dx, dy);
        const t = length === 0 ? 0 : Math.max(0, Math.min(1, -(ax * dx + ay * dy) / (length * length)));
        const distance = Math.hypot(ax + t * dx, ay + t * dy);
        if (distance < best) { best = distance; at = driven + t * length; }
        driven += length;
      }
      if (at >= 0) hits.push({at, hazard});
    }
    hits.sort((x, y) => x.at - y.at);
    return {cost: hits.reduce((sum, h) => sum + RULES[h.hazard.type][h.hazard.level], 0), hits: hits.map(h => ({...h, at: Math.round(h.at)}))};
  }
  const metres = (a, b) => Math.hypot((b[1] - a[1]) * PER_DEGREE * Math.cos(a[0] * Math.PI / 180), (b[0] - a[0]) * PER_DEGREE);
  function along(route, fraction) {
    let left = fraction * route.reduce((sum, p, i) => i ? sum + metres(route[i - 1], p) : 0, 0);
    for (let i = 1; i < route.length; i++) {
      const a = route[i - 1], b = route[i], d = metres(a, b);
      if (d >= left && d > 0) return [a[0] + left / d * (b[0] - a[0]), a[1] + left / d * (b[1] - a[1])];
      left -= d;
    }
    return route[route.length - 1];
  }
  const report = (id, type, [lat, lon], level, note, created, sample) =>
    ({id, type, lat, lon, level, note, created, lastSeen: created, confirmations: 0, photo: false, sample, mine: !sample, voted: false});
  /** Invented reports for the "Show an example" button. */
  function example(routes) {
    const now = Date.now(), list = [];
    const add = (route, at, type, level, note, age) => list.push(report(-1 - list.length, type, along(route, at), level, note, now - age, true));
    add(routes[0], .18, "POTHOLE", 2, "Right lane", 3 * DAY);
    add(routes[0], .34, "POTHOLE", 3, "Deep, hard to see at night", 9 * DAY);
    add(routes[0], .52, "ACCIDENT", 3, "Two cars, one lane closed", 14 * MINUTE);
    add(routes[0], .71, "ROADWORK", 2, "Road narrows", DAY);
    add(routes[0], .86, "POTHOLE", 1, "", 20 * DAY);
    for (const other of routes.slice(1)) add(other, .45, "POTHOLE", 1, "", 5 * DAY);
    return list;
  }
  const parse = text => text.split("\n").filter(Boolean).map(line => line.split(" ").map(p => p.split(",").map(Number)));

  function answer(call, query, body) {
    if (call === "GET me") return {name: "Demo"};
    if (call === "GET hazards") return active();
    if (call === "POST check") return parse(body).map(route => check(route, active()));
    if (call === "POST samples") { samples = example(parse(body)); return active(); }
    if (call === "DELETE samples") { samples = []; return active(); }
    if (call === "POST hazards") {
      const h = report(Date.now(), query.get("type"), [+query.get("lat"), +query.get("lon")], +query.get("level"),
        query.get("note").trim().slice(0, 200), Date.now(), false);
      mine.push(h);
      save();
      return h;
    }
    if (call.startsWith("DELETE hazards/")) { mine = mine.filter(h => h.id !== +call.slice(15)); save(); return {}; }
    return null;
  }
  const realFetch = window.fetch.bind(window);
  window.fetch = async (url, options = {}) => {
    if (typeof url !== "string" || !url.startsWith("api/")) return realFetch(url, options);
    const [path, query] = url.slice(4).split("?");
    const data = answer((options.method || "GET") + " " + path, new URLSearchParams(query), options.body);
    return new Response(JSON.stringify(data ?? {error: "This is not part of the demo."}), {status: data ? 200 : 404});
  };
})();
