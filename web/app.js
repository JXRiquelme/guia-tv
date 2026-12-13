// TVOD web: "Mis canales" de la cuenta de Google, guía y Más canales, reproducidos en el navegador.
// El servidor permite leer sus canales desde un navegador (CORS abierto), así que todo ocurre aquí,
// sin intermediarios. Los datos de la cuenta viven en Supabase (los mismos que usan las apps).
(() => {
  const C = window.TVOD_CONFIG;
  const sb = window.supabase.createClient(C.supabaseUrl, C.supabaseKey);
  const $ = (s) => document.querySelector(s);
  const el = (tag, cls, text) => { const e = document.createElement(tag); if (cls) e.className = cls; if (text != null) e.textContent = text; return e; };
  const LS = {
    get(k) { try { return JSON.parse(localStorage.getItem("tvod_" + k)); } catch { return null; } },
    set(k, v) { try { localStorage.setItem("tvod_" + k, JSON.stringify(v)); } catch {} },
    del(k) { try { localStorage.removeItem("tvod_" + k); } catch {} },
  };

  let session = null;      // Google account (Supabase), or null without account
  let row = {};            // the account's saved data (favorites, xtream, guide, channel_options)
  let acc = null;          // { base, user, pass }
  let fav = null;          // "Mis canales" document (same format as the apps)
  let channels = [];       // [{ key, name, logo, options:[{label, stream}], epg }]
  let guide = {};          // key -> [[start s, stop s, title]]
  let cur = -1;            // index in channels, or -1 while a "Más canales" channel plays
  let extra = null;        // channel opened from "Más canales"
  let options = {};        // channel name -> chosen option
  let player = null, retries = 0, stallTimer = null, playToken = 0;

  // ------------------------------------------------------------------ small helpers
  const show = (id) => ["welcome", "account", "app"].forEach((s) => $("#" + s).classList.toggle("hidden", s !== id));
  let toastTimer = null;
  function toast(t) { const e = $("#toast"); e.textContent = t; e.classList.remove("hidden"); clearTimeout(toastTimer); toastTimer = setTimeout(() => e.classList.add("hidden"), 3500); }
  function status(t) { const e = $("#status"); if (!t) e.classList.add("hidden"); else { e.textContent = t; e.classList.remove("hidden"); } }
  const validAcc = (x) => x && typeof x.base === "string" && x.base.startsWith("http") && x.user && x.pass;
  const base = () => acc.base.replace(/\/+$/, "");
  const api = (q) => `${base()}/player_api.php?username=${encodeURIComponent(acc.user)}&password=${encodeURIComponent(acc.pass)}${q}`;
  // the server sends each channel on to an http:// address, which an https page may not open: on the
  // published site the channel goes through our own https gateway (api/live.mjs)
  const streamUrl = (sid) => {
    const u = `${base()}/live/${encodeURIComponent(acc.user)}/${encodeURIComponent(acc.pass)}/${sid}.ts`;
    return location.protocol === "https:" ? "/api/live?u=" + encodeURIComponent(u) : u;
  };
  const hhmm = (s) => new Date(s * 1000).toLocaleTimeString("es-CL", { hour: "2-digit", minute: "2-digit" });
  // Gmail ignores dots and letter case: jordan.riquelmeusa@ and jordanriquelmeusa@ are the same mailbox
  const normEmail = (e) => {
    const m = (e || "").trim().toLowerCase(), at = m.lastIndexOf("@");
    if (at < 0) return m;
    const dom = m.slice(at + 1);
    return dom === "gmail.com" || dom === "googlemail.com" ? m.slice(0, at).split("+")[0].replace(/\./g, "") + "@gmail.com" : m;
  };
  const isAdmin = () => session && normEmail(session.user.email) === C.adminEmail;
  const fallbackLogo = (name, logo) => {
    const n = (name || "").toLowerCase();
    for (const k of ["premiere", "cinema", "comedy", "crime", "reality"]) if (n.includes("universal " + k)) return `https://raw.githubusercontent.com/JXRiquelme/guia-tv/main/logos/universal-${k}.png`;
    return logo || "";
  };

  // ------------------------------------------------------------------ cloud
  async function saveRow(fields) {
    if (!session) {
      if (fields.xtream) LS.set("xtream", fields.xtream);
      if (fields.favorites) LS.set("favorites", fields.favorites);
      if (fields.channel_options) LS.set("options", fields.channel_options);
      return;
    }
    // updated_at changes, so the apps pick it up on their next check (about 20 s)
    const { error } = await sb.from("user_data").upsert({ user_id: session.user.id, ...fields, updated_at: new Date().toISOString() }, { onConflict: "user_id" });
    if (error) toast("No se pudo guardar en tu cuenta: " + error.message);
    else Object.assign(row, fields);
  }

  // ------------------------------------------------------------------ start
  async function boot() {
    const { data } = await sb.auth.getSession();
    session = data.session;
    if (session) return afterLogin();
    if (LS.get("noAccount") && validAcc(LS.get("xtream"))) { acc = LS.get("xtream"); return startApp(); }
    showWelcome();
  }

  function showWelcome() {
    show("welcome");
    initGoogle();
  }

  async function sha256hex(t) {
    const b = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(t));
    return [...new Uint8Array(b)].map((x) => x.toString(16).padStart(2, "0")).join("");
  }

  async function initGoogle() {
    if (!window.google || !google.accounts) { setTimeout(initGoogle, 300); return; }
    const raw = [...crypto.getRandomValues(new Uint8Array(24))].map((x) => x.toString(16).padStart(2, "0")).join("");
    const hashed = await sha256hex(raw);
    google.accounts.id.initialize({
      client_id: C.googleClientId,
      nonce: hashed,
      callback: async (r) => {
        $("#welcomeMsg").textContent = "Entrando…";
        const { data, error } = await sb.auth.signInWithIdToken({ provider: "google", token: r.credential, nonce: raw });
        if (error) { $("#welcomeMsg").textContent = "No se pudo iniciar sesión: " + error.message; initGoogle(); return; }
        session = data.session;
        LS.del("noAccount");
        afterLogin();
      },
    });
    $("#gbtn").innerHTML = "";
    google.accounts.id.renderButton($("#gbtn"), { theme: "filled_black", size: "large", shape: "pill", text: "signin_with", locale: "es" });
  }

  async function afterLogin() {
    show("app");
    status("Revisando tu cuenta…");
    const { data, error } = await sb.from("user_data").select("favorites,xtream,guide,channel_options,updated_at").maybeSingle();
    if (error && !String(error.message).includes("0 rows")) console.warn(error);
    row = data || {};
    acc = validAcc(row.xtream) ? row.xtream : null;
    if (!acc) {
      // prepared by the administrator for this Google account? then nothing is asked
      const p = await sb.from("accounts").select("xtream").eq("email", normEmail(session.user.email)).limit(1);
      const x = p.data && p.data[0] && p.data[0].xtream;
      if (validAcc(x)) { acc = { base: x.base.replace(/\/+$/, ""), user: x.user, pass: x.pass }; await saveRow({ xtream: acc }); }
    }
    status("");
    if (!acc) return showAccount("Escribe los datos de tu servicio de TV. Se guardan en tu cuenta para tus otros equipos.");
    startApp();
  }

  function showAccount(hint) {
    show("account");
    $("#accountHint").textContent = hint;
    const f = $("#accountForm");
    if (acc) { f.base.value = acc.base; f.user.value = acc.user; f.pass.value = acc.pass; }
    $("#accountCancel").classList.toggle("hidden", !acc);
  }

  $("#accountForm").addEventListener("submit", async (e) => {
    e.preventDefault();
    const f = e.target;
    const a = { base: f.base.value.trim().replace(/\/+$/, ""), user: f.user.value.trim(), pass: f.pass.value.trim() };
    $("#accountMsg").textContent = "Probando…";
    try {
      const r = await fetch(`${a.base}/player_api.php?username=${encodeURIComponent(a.user)}&password=${encodeURIComponent(a.pass)}`);
      const j = await r.json();
      if (!j.user_info || String(j.user_info.auth) !== "1") throw new Error("datos incorrectos");
    } catch (err) { $("#accountMsg").textContent = "No se pudo conectar: " + err.message; return; }
    $("#accountMsg").textContent = "";
    acc = a;
    await saveRow({ xtream: a });
    startApp();
  });
  $("#accountCancel").addEventListener("click", () => show("app"));
  $("#noAccount").addEventListener("click", () => { LS.set("noAccount", true); session = null; showAccount("Sin cuenta: los datos quedan solo en este navegador."); });

  // ------------------------------------------------------------------ channels
  async function startApp() {
    show("app");
    $("#who").textContent = session ? session.user.email : "Sin cuenta";
    $("#adminTab").classList.toggle("hidden", !isAdmin());
    options = (session ? row.channel_options : LS.get("options")) || {};
    fav = session ? row.favorites : LS.get("favorites");
    if (!fav || !Array.isArray(fav.channels) || !fav.channels.length) {
      status("Cargando tu lista de canales…");
      try {
        const t = await (await fetch(C.template)).json();
        fav = fromTemplate(t);
        await saveRow({ favorites: fav });
      } catch { status("No se pudo cargar la lista de canales."); return; }
      status("");
    }
    applyFav();
    loadGuide();
    const last = LS.get("last");
    const i = Math.max(0, channels.findIndex((c) => c.name === last));
    play(i);
    setInterval(refreshNow, 30_000);
    if (session) setInterval(pullCloud, 60_000);
  }

  function fromTemplate(t) {
    return {
      channels: t.channels.map((c) => ({
        key: c.key || c.tvgId, name: c.name, logo: c.logo || "",
        options: (c.options || []).map((o, i) => ({ label: o.label || `Opción ${i + 1}`, stream: String(o.stream) })),
        epg: c.epg || [],
      })),
      sources: {}, sourceNames: {}, updated: Date.now(),
    };
  }

  function applyFav() {
    channels = fav.channels.filter((c) => c.options && c.options.length).map((c) => ({
      key: c.key || c.tvgId, name: c.name, logo: fallbackLogo(c.name, c.logo), options: c.options, epg: c.epg || [],
    }));
    renderLive();
  }

  // other devices changed something: channels, options, guide
  async function pullCloud() {
    const { data } = await sb.from("user_data").select("favorites,guide,channel_options,updated_at").maybeSingle();
    if (!data || data.updated_at === row.updated_at) { if (data && data.guide) useCloudGuide(data.guide); return; }
    const before = JSON.stringify(fav);
    row = { ...row, ...data };
    if (data.channel_options) options = data.channel_options;
    if (data.favorites && data.favorites.channels && (data.favorites.updated || 0) >= (fav.updated || 0) && JSON.stringify(data.favorites) !== before) {
      const playing = current();
      fav = data.favorites;
      applyFav();
      if (playing && cur >= 0) cur = Math.max(0, channels.findIndex((c) => c.name === playing.name));
      renderLive();
    }
    if (data.guide) useCloudGuide(data.guide);
  }

  const current = () => (cur >= 0 ? channels[cur] : extra);

  function renderLive() {
    const q = $("#liveFilter").value.trim().toLowerCase();
    const ul = $("#liveList");
    ul.innerHTML = "";
    channels.forEach((c, i) => {
      if (q && !c.name.toLowerCase().includes(q)) return;
      const li = el("li", i === cur ? "on" : "");
      li.append(el("span", "num", String(i + 1)));
      const img = el("img"); img.src = c.logo; img.loading = "lazy"; img.onerror = () => (img.style.visibility = "hidden"); li.append(img);
      const box = el("div", "grow");
      box.append(el("div", "name", c.name));
      const p = nowOf(c);
      box.append(el("div", "prog", p ? `${p[2]}  ·  ${hhmm(p[0])}–${hhmm(p[1])}` : ""));
      li.append(box);
      li.onclick = () => play(i);
      ul.append(li);
    });
  }
  $("#liveFilter").addEventListener("input", renderLive);

  // ------------------------------------------------------------------ playback
  function optionOf(c) {
    const i = options[c.name];
    return Number.isInteger(i) && i >= 0 && i < c.options.length ? i : 0;
  }

  function play(i) {
    if (!channels.length) return;
    cur = (i + channels.length) % channels.length;
    extra = null;
    const c = channels[cur];
    LS.set("last", c.name);
    startStream(c.options[optionOf(c)].stream);
    updateNow();
    renderLive();
    const li = $("#liveList").children[cur];
    if (li && !$("#liveFilter").value) li.scrollIntoView({ block: "nearest" });
  }

  function playExtra(s) {
    cur = -1;
    extra = { key: "x" + s.stream_id, name: s.name, logo: s.stream_icon || "", options: [{ label: "Opción 1", stream: String(s.stream_id) }], epg: [], extra: true, src: s };
    startStream(String(s.stream_id));
    updateNow();
    renderLive();
  }

  function startStream(sid) {
    const token = ++playToken;
    retries = 0;
    stopStream();
    open(sid, token);
  }

  function stopStream() {
    clearTimeout(stallTimer);
    if (player) { try { player.pause(); player.unload(); player.detachMediaElement(); player.destroy(); } catch {} player = null; }
  }

  function open(sid, token) {
    if (token !== playToken) return;
    const video = $("#video");
    status(retries ? "Reconectando…" : "Cargando…");
    if (!window.mpegts || !mpegts.getFeatureList().mseLivePlayback) {
      status("Este navegador no puede reproducir los canales (usa Chrome, Edge o Firefox).");
      return;
    }
    player = mpegts.createPlayer({ type: "mpegts", isLive: true, url: streamUrl(sid) }, {
      enableWorker: true, lazyLoad: false, autoCleanupSourceBuffer: true,
      liveBufferLatencyChasing: true, liveBufferLatencyMaxLatency: 10, liveBufferLatencyMinRemain: 3,
    });
    player.attachMediaElement(video);
    player.load();
    const p = player.play(); if (p && p.catch) p.catch(() => {});
    // the server sometimes closes the stream: open it again after a moment (it allows one connection)
    player.on(mpegts.Events.ERROR, (type, detail, info) => { console.warn("TVOD", type, detail, info); reconnect(sid, token); });
    // the gateway hands over each channel in stretches of a few minutes: the next one starts right away
    player.on(mpegts.Events.LOADING_COMPLETE, () => { retries = 0; reconnect(sid, token); });
  }

  function reconnect(sid, token) {
    if (token !== playToken) return;
    retries++;
    stopStream();
    if (retries > 6) { status("Sin señal en esta opción. Prueba otra opción del canal."); return; }
    setTimeout(() => open(sid, token), Math.min(800 * retries, 4000));
  }

  $("#nowLogo").onerror = () => ($("#nowLogo").style.visibility = "hidden");
  const video = $("#video");
  video.addEventListener("playing", () => { status(""); retries = 0; clearTimeout(stallTimer); });
  video.addEventListener("waiting", () => {
    // stuck loading for a while: reconnect
    clearTimeout(stallTimer);
    const token = playToken, c = current();
    stallTimer = setTimeout(() => { if (token === playToken && c) reconnect(c.options[optionOf(c)].stream, token); }, 8000);
  });

  function updateNow() {
    const c = current();
    if (!c) return;
    $("#nowLogo").style.visibility = c.logo ? "" : "hidden"; $("#nowLogo").src = c.logo || "";
    $("#nowName").textContent = (cur >= 0 ? `${cur + 1}  ` : "") + c.name;
    const p = nowOf(c);
    $("#nowProg").textContent = p ? `${p[2]}  ·  ${hhmm(p[0])}–${hhmm(p[1])}` : "Sin información de guía";
    const sel = $("#optSel");
    sel.innerHTML = "";
    c.options.forEach((o, i) => { const op = el("option", null, o.label || `Opción ${i + 1}`); op.value = i; sel.append(op); });
    sel.value = c.extra ? 0 : optionOf(c);
    sel.classList.toggle("hidden", c.options.length < 2);
    $("#favBtn").textContent = c.extra ? "☆" : "★";
    $("#favBtn").classList.toggle("on", !c.extra);
    $("#favBtn").title = c.extra ? "Agregar a mis canales" : "Quitar de mis canales";
  }

  $("#optSel").addEventListener("change", async (e) => {
    const c = current();
    if (!c || c.extra) return;
    options = { ...options, [c.name]: Number(e.target.value) };
    startStream(c.options[Number(e.target.value)].stream);
    await saveRow({ channel_options: options });
  });

  $("#favBtn").addEventListener("click", async () => {
    const c = current();
    if (!c) return;
    if (c.extra) return addFavorite(c.src);
    if (!confirm(`¿Quitar ${c.name} de tus canales?`)) return;
    fav = { ...fav, channels: fav.channels.filter((f) => (f.key || f.tvgId) !== c.key), updated: Date.now() };
    applyFav();
    await saveRow({ favorites: fav });
    toast(`${c.name} quitado de tus canales.`);
    play(Math.min(cur, channels.length - 1));
  });

  async function addFavorite(s) {
    let key = "x" + s.stream_id;
    while (fav.channels.some((f) => (f.key || f.tvgId) === key)) key += "b";
    const f = { key, name: s.name, logo: s.stream_icon || "", options: [{ label: "Opción 1", stream: String(s.stream_id) }],
      epg: s.epg_channel_id ? [{ src: "srv", id: s.epg_channel_id, offset: 0 }] : [] };
    fav = { ...fav, channels: [...fav.channels, f], updated: Date.now() };
    applyFav();
    await saveRow({ favorites: fav });
    toast(`${s.name} agregado a tus canales.`);
    renderMore();
    if (extra && extra.src === s) play(channels.length - 1);
  }

  document.addEventListener("keydown", (e) => {
    if (e.target.tagName === "INPUT" || e.target.tagName === "SELECT") return;
    if (e.key === "ArrowUp" || e.key === "PageUp") { e.preventDefault(); play((cur < 0 ? 0 : cur) - 1); }
    if (e.key === "ArrowDown" || e.key === "PageDown") { e.preventDefault(); play((cur < 0 ? -1 : cur) + 1); }
    if (e.key === "f") { if (document.fullscreenElement) document.exitFullscreen(); else $("#videoWrap").requestFullscreen(); }
  });

  // ------------------------------------------------------------------ guide
  // built by the phone or Mac (with their time corrections) and kept in the account; otherwise the
  // automatic GitHub service's one
  function useCloudGuide(g) {
    if (!g || !g.channels || !g.made || Date.now() / 1000 - g.made > 20 * 3600) return false;
    guide = { ...guide, ...g.channels };
    refreshNow();
    return true;
  }

  async function loadGuide() {
    try { const gh = await (await fetch(C.ghGuide)).json(); guide = { ...gh, ...guide }; } catch {}
    useCloudGuide(row.guide);
    refreshNow();
  }

  function nowOf(c) {
    const list = guide[c.key];
    if (!list) return null;
    const t = Date.now() / 1000;
    return list.find((p) => p[0] <= t && p[1] > t) || null;
  }

  function refreshNow() {
    updateNow();
    renderLive();
    if (!$("#guidePane").classList.contains("hidden")) renderGuide();
  }

  function renderGuide() {
    const grid = $("#guideGrid");
    grid.innerHTML = "";
    const pxMin = 3.2, now = Date.now() / 1000;
    const start = Math.floor((now - 30 * 60) / 1800) * 1800, end = start + 4 * 3600;
    const width = ((end - start) / 60) * pxMin;
    const head = el("div", "gRow gHead");
    head.append(el("div", "gCh"));
    const ht = el("div", "gTrack"); ht.style.width = width + "px";
    for (let t = start; t < end; t += 1800) { const s = el("span", null, hhmm(t)); s.style.left = ((t - start) / 60) * pxMin + "px"; ht.append(s); }
    head.append(ht); grid.append(head);
    channels.forEach((c, i) => {
      const r = el("div", "gRow");
      const ch = el("div", "gCh");
      const img = el("img"); img.src = c.logo; img.loading = "lazy"; img.onerror = () => (img.style.visibility = "hidden"); ch.append(img, el("span", null, c.name));
      ch.onclick = () => play(i);
      r.append(ch);
      const tr = el("div", "gTrack"); tr.style.width = width + "px";
      (guide[c.key] || []).filter((p) => p[1] > start && p[0] < end).forEach((p) => {
        const b = el("div", "gProg" + (p[0] <= now && p[1] > now ? " now" : ""));
        const a = Math.max(p[0], start), z = Math.min(p[1], end);
        b.style.left = ((a - start) / 60) * pxMin + 2 + "px";
        b.style.width = Math.max(((z - a) / 60) * pxMin - 4, 6) + "px";
        b.textContent = p[2]; b.append(el("small", null, `${hhmm(p[0])}–${hhmm(p[1])}`));
        b.title = `${p[2]}  ${hhmm(p[0])}–${hhmm(p[1])}`;
        b.onclick = () => play(i);
        tr.append(b);
      });
      const line = el("div", "gNow"); line.style.left = ((now - start) / 60) * pxMin + "px"; tr.append(line);
      r.append(tr); grid.append(r);
    });
  }

  // ------------------------------------------------------------------ Más canales (whole server, on demand)
  let cats = null, streams = null, moreCat = null;
  async function openMore() {
    if (!cats) {
      $("#moreList").innerHTML = "<li class='muted'>Cargando categorías…</li>";
      try { cats = await (await fetch(api("&action=get_live_categories"))).json(); }
      catch { $("#moreList").innerHTML = "<li class='muted'>No se pudo cargar la lista del servidor.</li>"; return; }
    }
    renderMore();
  }

  async function allStreams() {
    if (!streams) streams = await (await fetch(api("&action=get_live_streams"))).json();
    return streams;
  }

  function isFavStream(id) { return fav.channels.some((f) => (f.options || []).some((o) => String(o.stream) === String(id))); }

  async function renderMore() {
    const ul = $("#moreList");
    const q = $("#moreFilter").value.trim().toLowerCase();
    $("#moreBack").classList.toggle("hidden", !moreCat);
    if (!moreCat && !q) {
      ul.innerHTML = "";
      (cats || []).forEach((c) => { const li = el("li", null, c.category_name); li.onclick = () => { moreCat = c; renderMore(); }; ul.append(li); });
      return;
    }
    ul.innerHTML = "<li class='muted'>Cargando canales…</li>";
    let list;
    try { list = await allStreams(); } catch { ul.innerHTML = "<li class='muted'>No se pudo cargar la lista del servidor.</li>"; return; }
    if (moreCat) list = list.filter((s) => String(s.category_id) === String(moreCat.category_id));
    if (q) list = list.filter((s) => (s.name || "").toLowerCase().includes(q));
    ul.innerHTML = "";
    list.slice(0, 400).forEach((s) => {
      const li = el("li");
      const img = el("img"); img.src = s.stream_icon || ""; img.loading = "lazy"; img.onerror = () => (img.style.visibility = "hidden");
      li.append(img, el("div", "grow name", s.name));
      const add = el("button", "add", isFavStream(s.stream_id) ? "✓" : "＋ Agregar");
      add.onclick = (e) => { e.stopPropagation(); if (!isFavStream(s.stream_id)) addFavorite(s); };
      li.append(add);
      li.onclick = () => playExtra(s);
      ul.append(li);
    });
    if (!list.length) ul.append(el("li", "muted", "Sin resultados"));
  }
  $("#moreBack").addEventListener("click", () => { moreCat = null; renderMore(); });
  let moreTimer = null;
  $("#moreFilter").addEventListener("input", () => { clearTimeout(moreTimer); moreTimer = setTimeout(renderMore, 250); });

  // ------------------------------------------------------------------ administrator: prepared accounts
  async function renderAdmin() {
    const ul = $("#adminList");
    ul.innerHTML = "<li class='muted'>Cargando…</li>";
    const { data, error } = await sb.from("accounts").select("email,xtream,note").order("email");
    ul.innerHTML = "";
    if (error) { ul.append(el("li", "muted", "No se pudo leer (¿falta crear la tabla de cuentas?): " + error.message)); return; }
    data.forEach((a) => {
      const li = el("li");
      const box = el("div", "grow");
      box.append(el("div", "name", a.email + (a.note ? "  ·  " + a.note : "")));
      box.append(el("div", "prog", `${(a.xtream && a.xtream.base) || ""}  ·  ${(a.xtream && a.xtream.user) || ""}`));
      li.append(box);
      const ed = el("button", "add", "Editar");
      ed.onclick = (e) => { e.stopPropagation(); const f = $("#adminForm"); f.email.value = a.email; f.base.value = a.xtream.base; f.user.value = a.xtream.user; f.pass.value = a.xtream.pass; f.note.value = a.note || ""; };
      const del = el("button", "add", "Borrar");
      del.onclick = async (e) => {
        e.stopPropagation();
        if (!confirm(`¿Borrar ${a.email}?`)) return;
        const r = await sb.from("accounts").delete().eq("email", a.email);
        toast(r.error ? "No se pudo borrar: " + r.error.message : "Cuenta borrada.");
        renderAdmin();
      };
      li.append(ed, del);
      ul.append(li);
    });
    if (!data.length) ul.append(el("li", "muted", "Todavía no hay cuentas."));
  }

  $("#adminForm").addEventListener("submit", async (e) => {
    e.preventDefault();
    const f = e.target;
    const rec = { email: normEmail(f.email.value), note: f.note.value.trim(),
      xtream: { base: f.base.value.trim().replace(/\/+$/, ""), user: f.user.value.trim(), pass: f.pass.value.trim() } };
    const r = await sb.from("accounts").upsert(rec, { onConflict: "email" });
    toast(r.error ? "No se pudo guardar: " + r.error.message : "Cuenta guardada.");
    if (!r.error) f.reset();
    renderAdmin();
  });

  // ------------------------------------------------------------------ tabs and menu
  document.querySelectorAll("#tabs button").forEach((b) => b.addEventListener("click", () => {
    document.querySelectorAll("#tabs button").forEach((x) => x.classList.toggle("on", x === b));
    const t = b.dataset.tab;
    for (const p of ["live", "guide", "more", "admin"]) $("#" + p + "Pane").classList.toggle("hidden", p !== t);
    if (t === "guide") renderGuide();
    if (t === "more") openMore();
    if (t === "admin") renderAdmin();
  }));

  $("#menuBtn").addEventListener("click", () => $("#menu").classList.toggle("hidden"));
  $("#menu").addEventListener("click", async (e) => {
    const act = e.target.dataset.act;
    $("#menu").classList.add("hidden");
    if (act === "server") showAccount("Servidor, usuario y contraseña de tu servicio de TV.");
    if (act === "default") {
      if (!confirm("¿Volver a la lista predeterminada de canales? Se pierden los cambios de tu lista.")) return;
      const t = await (await fetch(C.template)).json();
      fav = fromTemplate(t);
      applyFav();
      await saveRow({ favorites: fav });
      play(0);
    }
    if (act === "logout") {
      stopStream();
      if (session) await sb.auth.signOut({ scope: "local" }); // only this browser, not the apps
      LS.del("noAccount");
      session = null; acc = null; row = {};
      showWelcome();
    }
  });

  boot();
})();
