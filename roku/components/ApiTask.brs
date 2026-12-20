sub init()
    m.top.functionName = "fetchData"
end sub

sub fetchData()
    xfer = CreateObject("roUrlTransfer")
    base = m.top.server + "/player_api.php?username=" + xfer.Escape(m.top.user) + "&password=" + xfer.Escape(m.top.pass)
    kind = m.top.kind
    if kind = "m3u" then
        loadM3u()
        return
    else if kind = "guide" then
        loadGuide()
        return
    else if kind = "search" then
        search()
        return
    else if kind = "index" then
        buildIndex()
        return
    else if kind = "logos" then
        saveLogos()
        return
    else if kind = "cloud" then
        loadCloud()
        return
    else if kind = "linkreq" then
        linkRequest()
        return
    else if kind = "linkcheck" then
        linkCheck()
        return
    else if kind = "pushhist" then
        pushHistory()
        return
    end if
    url = base
    if kind = "vodcats" then url = base + "&action=get_vod_categories"
    if kind = "seriescats" then url = base + "&action=get_series_categories"
    if kind = "vod" then url = base + "&action=get_vod_streams&category_id=" + xfer.Escape(m.top.param)
    if kind = "series" then url = base + "&action=get_series&category_id=" + xfer.Escape(m.top.param)
    if kind = "info" then url = base + "&action=get_series_info&series_id=" + xfer.Escape(m.top.param)

    body = fetch(url)
    if body = invalid then
        m.top.error = "No se pudo conectar con el servidor. Revisa la dirección y tu internet."
        return
    end if
    json = ParseJson(body)
    if json = invalid then
        m.top.error = "El servidor respondió algo que no se pudo leer."
        return
    end if

    root = CreateObject("roSGNode", "ContentNode")
    if kind = "auth" then
        ok = false
        msg = "Usuario o contraseña incorrectos."
        if type(json) = "roAssociativeArray" and json.user_info <> invalid then
            info = json.user_info
            if toStr(info.auth) = "1" then
                ok = true
                msg = ""
                if info.status <> invalid and LCase(toStr(info.status)) <> "active" then
                    ok = false
                    msg = "La cuenta no está activa (" + toStr(info.status) + ")."
                end if
            end if
        end if
        root.addFields({ ok: ok, msg: msg })
    else if kind = "vodcats" or kind = "seriescats" then
        if type(json) = "roArray" then
            for each c in json
                n = root.createChild("ContentNode")
                n.title = toStr(c.category_name)
                n.id = toStr(c.category_id)
            end for
        end if
    else if kind = "vod" then
        if type(json) = "roArray" then
            for each v in json
                n = root.createChild("ContentNode")
                n.addFields({ kind: "movie", streamId: toStr(v.stream_id), ext: toStr(v.container_extension), seriesId: "" })
                n.title = toStr(v.name)
                n.shortDescriptionLine1 = toStr(v.name)
                n.hdPosterUrl = toStr(v.stream_icon)
                n.sdPosterUrl = toStr(v.stream_icon)
            end for
        end if
    else if kind = "series" then
        if type(json) = "roArray" then
            for each s in json
                n = root.createChild("ContentNode")
                n.addFields({ kind: "series", streamId: "", ext: "", seriesId: toStr(s.series_id) })
                n.title = toStr(s.name)
                n.shortDescriptionLine1 = toStr(s.name)
                n.hdPosterUrl = toStr(s.cover)
                n.sdPosterUrl = toStr(s.cover)
            end for
        end if
    else if kind = "info" then
        buildSeries(root, json)
    end if
    m.top.result = root
end sub

' GET with a 40 s limit; invalid if it failed
function fetch(url as string) as dynamic
    for attempt = 1 to 2
        xfer = CreateObject("roUrlTransfer")
        port = CreateObject("roMessagePort")
        xfer.SetMessagePort(port)
        xfer.SetUrl(url)
        xfer.SetCertificatesFile("common:/certs/ca-bundle.crt")
        xfer.InitClientCertificates()
        xfer.EnableEncodings(true)
        xfer.AddHeader("User-Agent", "AerioTV Lite Roku")
        if xfer.AsyncGetToString() then
            msg = Wait(40000, port)
            if type(msg) = "roUrlEvent" then
                if msg.GetResponseCode() = 200 then return msg.GetString()
            else
                xfer.AsyncCancel()
            end if
        end if
    end for
    return invalid
end function

' Seasons as children of root, each with its episodes as children.
sub buildSeries(root as object, json as object)
    if type(json) <> "roAssociativeArray" then return
    info = json.info
    plot = ""
    cover = ""
    if info <> invalid then
        plot = toStr(info.plot)
        cover = toStr(info.cover)
    end if
    root.addFields({ plot: plot, cover: cover })
    eps = json.episodes
    if eps = invalid then return
    seasons = []
    if type(eps) = "roAssociativeArray" then
        keys = []
        for each k in eps
            keys.push(Int(Val(k)))
        end for
        keys.Sort()
        for each k in keys
            list = eps[k.ToStr()]
            if list <> invalid then seasons.push({ num: k, list: list })
        end for
    else if type(eps) = "roArray" then
        i = 0
        for each list in eps
            i = i + 1
            if type(list) = "roArray" and list.Count() > 0 then
                num = i
                if list[0].season <> invalid then num = Int(Val(toStr(list[0].season)))
                seasons.push({ num: num, list: list })
            end if
        end for
    end if
    for each s in seasons
        sn = root.createChild("ContentNode")
        sn.title = "Temporada " + s.num.ToStr()
        for each e in s.list
            en = sn.createChild("ContentNode")
            epTitle = toStr(e.title)
            num = toStr(e.episode_num)
            poster = cover
            dur = 0
            if e.info <> invalid then
                if e.info.movie_image <> invalid and toStr(e.info.movie_image) <> "" then poster = toStr(e.info.movie_image)
                if e.info.duration_secs <> invalid then dur = Val(toStr(e.info.duration_secs))
            end if
            label = epTitle
            if num <> "" then label = num + ". " + epTitle
            en.title = label
            en.hdPosterUrl = poster
            en.addFields({ kind: "episode", streamId: toStr(e.id), ext: toStr(e.container_extension), seriesId: "", duration: dur, season: s.num, epNum: Int(Val(num)) })
        end for
    end for
end sub

function toStr(v as dynamic) as string
    if v = invalid then return ""
    t = type(v)
    if t = "roString" or t = "String" then return v
    if t = "roInt" or t = "Integer" or t = "roLongInteger" or t = "LongInteger" then return v.ToStr()
    if t = "roFloat" or t = "Float" or t = "roDouble" or t = "Double" then
        if v = Int(v) then return Int(v).ToStr()
        return Str(v).Trim()
    end if
    if t = "roBoolean" or t = "Boolean" then
        if v then return "1"
        return "0"
    end if
    return ""
end function

' ------------------------------------------------------------------ live channels (the curated list)

sub loadM3u()
    ' the list packed inside the app (pkg:/...) or the address of the list
    if Left(m.top.param, 4) = "pkg:" then body = ReadAsciiFile(m.top.param) else body = fetch(m.top.param)
    if body = "" then body = invalid
    if body = invalid then
        m.top.error = "No se pudo descargar la lista de canales."
        return
    end if
    ' same reading as the Android app: #EXTALT lines and "Name (Op. 2)" entries become options of "Name"
    lines = body.Split(Chr(10))
    cur = invalid
    rxAttr = CreateObject("roRegex", "([a-zA-Z-]+)=" + Chr(34) + "([^" + Chr(34) + "]*)" + Chr(34), "")
    rxOp = CreateObject("roRegex", "\s*\((?:Op\.?|Opci.{1,2}n)\s*(\d+)\)\s*$", "i")
    rxQ = CreateObject("roRegex", "\((F?HD|SD|4K)\)", "i")
    chans = []
    byName = {}
    target = invalid
    for each raw in lines
        line = raw.Trim()
        up = UCase(Left(line, 8))
        if up = "#EXTINF:" then
            cur = { name: "", logo: "", tvg: "" }
            comma = lastComma(line)
            if comma > 0 then cur.name = Mid(line, comma + 1).Trim()
            for each mt in rxAttr.MatchAll(line)
                k = LCase(mt[1])
                if k = "tvg-logo" then cur.logo = mt[2]
                if k = "tvg-id" then cur.tvg = mt[2]
            end for
        else if up = "#EXTALT:" then
            rest = Mid(line, 9)
            bar = 0
            for i = Len(rest) to 1 step -1
                if Mid(rest, i, 1) = "|" then
                    bar = i
                    exit for
                end if
            end for
            if bar > 1 and target <> invalid then
                u = Mid(rest, bar + 1).Trim()
                if LCase(Left(u, 4)) = "http" then target.alts.push({ label: Left(rest, bar - 1).Trim(), url: u })
            end if
        else if line <> "" and Left(line, 1) <> "#" and cur <> invalid then
            info = cur
            cur = invalid
            if LCase(Left(line, 4)) = "http" then target = addChannel(chans, byName, info, line, rxOp, target)
        end if
    end for
    root = CreateObject("roSGNode", "ContentNode")
    number = 0
    for each ch in chans
        number = number + 1
        n = root.createChild("ContentNode")
        n.title = ch.name
        n.hdPosterUrl = ch.logo
        n.shortDescriptionLine2 = number.ToStr()
        opts = [{ label: "Opción 1", url: ch.url }]
        seen = {}
        seen[ch.url] = true
        for each a in ch.alts
            if seen[a.url] = invalid then
                seen[a.url] = true
                label = "Opción " + (opts.Count() + 1).ToStr()
                q = rxQ.Match(a.label)
                if q.Count() > 0 then label = label + " " + q[0]
                opts.push({ label: label, url: a.url })
            end if
        end for
        n.addFields({ tvg: ch.tvg, options: opts, num: number })
    end for
    m.top.result = root
end sub

' one entry of the list: a new channel, or "Name (Op. 2)" added as an option of "Name"
function addChannel(chans as object, byName as object, info as object, url as string, rxOp as object, target as object) as dynamic
    name = info.name
    if name = "" then name = "Canal " + (chans.Count() + 1).ToStr()
    op = rxOp.Match(name)
    if op.Count() > 1 then
        owner = byName[LCase(rxOp.Replace(name, "").Trim())]
        if owner <> invalid then
            owner.alts.push({ label: "Opción " + op[1], url: url })
            return invalid
        end if
    end if
    ch = { name: name, logo: info.logo, tvg: info.tvg, url: url, alts: [] }
    chans.push(ch)
    if byName[LCase(name)] = invalid then byName[LCase(name)] = ch
    return ch
end function

function lastComma(line as string) as integer
    ' the name follows the last comma outside the quoted attributes
    inQuote = false
    at = 0
    for i = 1 to Len(line)
        ch = Mid(line, i, 1)
        if ch = Chr(34) then inQuote = not inQuote
        if ch = "," and not inQuote then at = i
    end for
    return at
end function

sub loadGuide()
    body = fetch("https://raw.githubusercontent.com/JXRiquelme/guia-tv/main/guia-roku.json")
    if body = invalid then
        m.top.error = "Sin guía"
        return
    end if
    data = ParseJson(body)
    if type(data) <> "roAssociativeArray" then
        m.top.error = "Sin guía"
        return
    end if
    root = CreateObject("roSGNode", "ContentNode")
    root.addFields({ guide: data })
    m.top.result = root
end sub

' ------------------------------------------------------------------ search (whole catalog, kept as a file)

' ------------------------------------------------------------------ search index
' Built in the background when Películas / Series opens: every category is asked (six at a time)
' and each title kept as one short line "name for matching<TAB>name<TAB>id<TAB>ext<TAB>poster".
' A search then only reads that small file: seconds instead of minutes.

' kept between sessions (cachefs:) and refreshed once a day in the background
function indexFile(mode as string) as string
    return "cachefs:/idx_" + mode + ".txt"
end function

sub buildIndex()
    mode = m.top.mode
    file = indexFile(mode)
    stamp = file + ".done"
    fs = CreateObject("roFileSystem")
    now = CreateObject("roDateTime").AsSeconds()
    if fs.Exists(file) and fs.Exists(stamp) then
        if now - Val(ReadAsciiFile(stamp)) < 86400 then
            m.top.progress = "done"
            return
        end if
    end if
    series = (mode = "series")
    esc = CreateObject("roUrlTransfer")
    cats = ParseJson(m.top.extra)
    if type(cats) <> "roArray" or cats.Count() = 0 then
        ' opened from the app start: ask the categories first
        catAction = "get_vod_categories"
        if series then catAction = "get_series_categories"
        body = fetch(m.top.server + "/player_api.php?username=" + esc.Escape(m.top.user) + "&password=" + esc.Escape(m.top.pass) + "&action=" + catAction)
        cats = []
        if body <> invalid then
            arr = ParseJson(body)
            if type(arr) = "roArray" then
                for each c in arr
                    if type(c) = "roAssociativeArray" then cats.push(toStr(c.category_id))
                end for
            end if
        end if
        if cats.Count() = 0 then
            m.top.progress = "failed"
            return
        end if
    end if
    ' while the user waits: six at a time; in the background (app just opened): two, to leave room for the channel
    parallel = Val(m.top.param)
    if parallel < 1 then parallel = 6
    newFile = file + ".new"
    fs.Delete(newFile)
    action = "get_vod_streams"
    if series then action = "get_series"
    base = m.top.server + "/player_api.php?username=" + esc.Escape(m.top.user) + "&password=" + esc.Escape(m.top.pass) + "&action=" + action + "&category_id="
    port = CreateObject("roMessagePort")
    active = {}
    seen = {}
    total = cats.Count()
    nextI = 0
    done = 0
    sep = Chr(9)
    while nextI < total or active.Count() > 0
        while active.Count() < parallel and nextI < total
            x = CreateObject("roUrlTransfer")
            x.SetMessagePort(port)
            x.SetUrl(base + esc.Escape(toStr(cats[nextI])))
            x.SetCertificatesFile("common:/certs/ca-bundle.crt")
            x.InitClientCertificates()
            x.EnableEncodings(true)
            if x.AsyncGetToString() then active[x.GetIdentity().ToStr()] = x
            nextI = nextI + 1
        end while
        if active.Count() = 0 then exit while
        msg = Wait(90000, port)
        if msg = invalid then exit while
        if type(msg) = "roUrlEvent" and msg.GetInt() = 1 then
            active.Delete(msg.GetSourceIdentity().ToStr())
            done = done + 1
            if msg.GetResponseCode() = 200 then
                arr = ParseJson(msg.GetString())
                if type(arr) = "roArray" then
                    lines = []
                    for each o in arr
                        if type(o) = "roAssociativeArray" then
                            if series then
                                id = toStr(o.series_id)
                                poster = toStr(o.cover)
                                ext = ""
                            else
                                id = toStr(o.stream_id)
                                poster = toStr(o.stream_icon)
                                ext = toStr(o.container_extension)
                            end if
                            if id <> "" and not seen.DoesExist(id) then
                                seen[id] = true
                                name = clean(toStr(o.name))
                                lines.push(plain(LCase(name)) + sep + name + sep + id + sep + ext + sep + clean(poster))
                            end if
                        end if
                    end for
                    if lines.Count() > 0 then
                        ba = CreateObject("roByteArray")
                        ba.FromAsciiString(lines.Join(Chr(10)) + Chr(10))
                        ba.AppendFile(newFile)
                    end if
                end if
            end if
            m.top.progress = done.ToStr() + "/" + total.ToStr()
        end if
    end while
    if done >= total and fs.Exists(newFile) then
        fs.Delete(file)
        fs.Rename(newFile, file)
        WriteAsciiFile(stamp, CreateObject("roDateTime").AsSeconds().ToStr())
        m.top.progress = "done"
    else
        fs.Delete(newFile)
        m.top.progress = "failed"
    end if
end sub

function clean(s as string) as string
    return s.Replace(Chr(9), " ").Replace(Chr(10), " ").Replace(Chr(13), " ")
end function

sub search()
    q = plain(LCase(m.top.param.Trim()))
    root = CreateObject("roSGNode", "ContentNode")
    file = indexFile(m.top.mode)
    fs = CreateObject("roFileSystem")
    if q = "" or not fs.Exists(file) then
        m.top.result = root
        return
    end if
    size = 0
    st = fs.Stat(file)
    if st <> invalid and st.size <> invalid then size = st.size
    series = (m.top.mode = "series")
    found = 0
    carry = ""
    at = 0
    sep = Chr(9)
    while at < size and found < 150
        ba = CreateObject("roByteArray")
        n = 524288
        if at + n > size then n = size - at
        if not ba.ReadFile(file, at, n) then exit while
        at = at + n
        lines = (carry + ba.ToAsciiString()).Split(Chr(10))
        last = lines.Count() - 1
        if at < size then
            carry = lines[last]
            last = last - 1
        else
            carry = ""
        end if
        for i = 0 to last
            line = lines[i]
            t1 = Instr(1, line, sep)
            if t1 > 1 and Instr(1, Left(line, t1 - 1), q) > 0 then
                f = line.Split(sep)
                if f.Count() >= 5 then
                    c = root.createChild("ContentNode")
                    if series then
                        c.addFields({ kind: "series", streamId: "", ext: "", seriesId: f[2] })
                    else
                        c.addFields({ kind: "movie", streamId: f[2], ext: f[3], seriesId: "" })
                    end if
                    c.title = f[1]
                    c.shortDescriptionLine1 = f[1]
                    c.hdPosterUrl = f[4]
                    c.sdPosterUrl = f[4]
                    found = found + 1
                    if found >= 150 then exit for
                end if
            end if
        end for
    end while
    m.top.result = root
end sub

function download(url as string, file as string) as boolean
    xfer = CreateObject("roUrlTransfer")
    port = CreateObject("roMessagePort")
    xfer.SetMessagePort(port)
    xfer.SetUrl(url)
    xfer.SetCertificatesFile("common:/certs/ca-bundle.crt")
    xfer.InitClientCertificates()
    xfer.EnableEncodings(true)
    if not xfer.AsyncGetToFile(file) then return false
    msg = Wait(300000, port)
    if type(msg) = "roUrlEvent" and msg.GetResponseCode() = 200 then return true
    xfer.AsyncCancel()
    CreateObject("roFileSystem").Delete(file)
    return false
end function

' lowercase text without accents, so "accion" finds "Acción" (JSON may also write them as \u00f3)
function plain(s as string) as string
    pairs = [["\u00e1", "a"], ["\u00e9", "e"], ["\u00ed", "i"], ["\u00f3", "o"], ["\u00fa", "u"], ["\u00f1", "n"], ["\u00fc", "u"], ["\u00c1", "a"], ["\u00c9", "e"], ["\u00cd", "i"], ["\u00d3", "o"], ["\u00da", "u"], ["\u00d1", "n"], ["á", "a"], ["é", "e"], ["í", "i"], ["ó", "o"], ["ú", "u"], ["ñ", "n"], ["ü", "u"], ["Á", "a"], ["É", "e"], ["Í", "i"], ["Ó", "o"], ["Ú", "u"], ["Ñ", "n"]]
    for each p in pairs
        s = s.Replace(p[0], p[1])
    end for
    return s
end function

' ------------------------------------------------------------------ channel logos kept on the device
' Opening the channel list then reads them from the Roku itself: no downloads competing with the
' channel being watched (that made the picture stop to load for a moment).
sub saveLogos()
    urls = ParseJson(m.top.param)
    if type(urls) <> "roArray" then return
    fs = CreateObject("roFileSystem")
    map = {}
    for each u in urls
        if u <> "" and LCase(Left(u, 4)) = "http" then
            ba = CreateObject("roByteArray")
            ba.FromAsciiString(u)
            dg = CreateObject("roEVPDigest")
            dg.Setup("md5")
            file = "cachefs:/logo_" + dg.Process(ba)
            ok = fs.Exists(file)
            if not ok then ok = download(u, file)
            if ok then map[u] = file
        end if
    end for
    root = CreateObject("roSGNode", "ContentNode")
    root.addFields({ logos: map })
    m.top.result = root
end sub

' ------------------------------------------------------------------ "Mis canales" of the Google account
' The phone (or Mac) keeps the account's channels, server login and an already-built guide in the
' cloud. The Roku reads them with a key it got when it was linked from the phone (no Google sign-in
' on the TV). Public address and key: the database only answers to a linked key.

function cloudUrl() as string
    return "https://wojgakvfcxeuywcwsktw.supabase.co"
end function

function cloudApiKey() as string
    return "sb_publishable_qiJFYfj_9JnfqBSa-VGuEA_eS4XkL0b"
end function

' POST to a cloud function; { value } on success ({ empty } when it answered nothing), invalid if it failed
function rpc(name as string, body as object) as dynamic
    for attempt = 1 to 2
        xfer = CreateObject("roUrlTransfer")
        port = CreateObject("roMessagePort")
        xfer.SetMessagePort(port)
        xfer.SetUrl(cloudUrl() + "/rest/v1/rpc/" + name)
        xfer.SetCertificatesFile("common:/certs/ca-bundle.crt")
        xfer.InitClientCertificates()
        xfer.AddHeader("apikey", cloudApiKey())
        xfer.AddHeader("Content-Type", "application/json")
        xfer.EnableEncodings(true)
        xfer.RetainBodyOnError(true)
        if xfer.AsyncPostFromString(FormatJson(body)) then
            msg = Wait(30000, port)
            if type(msg) = "roUrlEvent" then
                code = msg.GetResponseCode()
                if code >= 200 and code < 300 then
                    s = msg.GetString()
                    if s = "" or s = "null" then return { empty: true }
                    return { value: ParseJson(s) }
                end if
                if code >= 400 and code < 500 then return { failed: code, body: msg.GetString() }
            else
                xfer.AsyncCancel()
            end if
        end if
    end for
    return invalid
end function

' param = key (may be empty). Channels from the account's "Mis canales", or the default list
' (same as the other apps) when there is none; plus the server login and the guide if the account has them.
sub loadCloud()
    key = m.top.param
    linked = false
    xt = invalid
    guide = invalid
    fav = invalid
    hist = []
    if key <> "" then
        r = rpc("roku_data", { p_key: key })
        if r = invalid then
            m.top.error = "No se pudo conectar con tu cuenta."
            return
        end if
        if r.failed <> invalid then
            m.top.error = "Tu cuenta aún no está preparada para el Roku (falta un paso en la nube)."
            return
        end if
        d = r.value
        if type(d) = "roAssociativeArray" then
            linked = true
            if type(d.xtream) = "roAssociativeArray" then xt = d.xtream
            if type(d.guide) = "roAssociativeArray" then guide = d.guide
            if type(d.favorites) = "roAssociativeArray" then fav = d.favorites
            if type(d.history) = "roArray" then
                for each w in d.history
                    h = fromCloudWatch(w)
                    if h <> invalid then hist.push(h)
                end for
            end if
        end if
    end if
    server = m.top.server
    user = m.top.user
    pass = m.top.pass
    if xt <> invalid and toStr(xt.base) <> "" then
        server = toStr(xt.base)
        user = toStr(xt.user)
        pass = toStr(xt.pass)
    end if
    if Right(server, 1) = "/" then server = Left(server, Len(server) - 1)
    template = false
    if fav = invalid or type(fav.channels) <> "roArray" then
        body = fetch("https://raw.githubusercontent.com/JXRiquelme/guia-tv/main/favoritos.json")
        if body <> invalid then fav = ParseJson(body)
        template = true
    end if
    root = CreateObject("roSGNode", "ContentNode")
    sig = ""
    if type(fav) = "roAssociativeArray" and type(fav.channels) = "roArray" and server <> "" then
        number = 0
        for each c in fav.channels
            opts = []
            if type(c.options) = "roArray" then
                for each o in c.options
                    sid = toStr(o.stream)
                    if sid <> "" then
                        label = toStr(o.label)
                        if label = "" then label = "Opción " + (opts.Count() + 1).ToStr()
                        opts.push({ label: label, url: server + "/live/" + user + "/" + pass + "/" + sid + ".ts" })
                        sig = sig + sid + ","
                    end if
                end for
            end if
            if opts.Count() > 0 then
                k = toStr(c.key)
                if k = "" then k = toStr(c.tvgId)
                number = number + 1
                n = root.createChild("ContentNode")
                n.title = toStr(c.name)
                n.hdPosterUrl = fallbackLogo(n.title, toStr(c.logo))
                n.shortDescriptionLine2 = number.ToStr()
                n.addFields({ tvg: k, options: opts, num: number })
                sig = sig + k + "|" + n.title + ";"
            end if
        end for
    end if
    out = CreateObject("roSGNode", "ContentNode")
    g = {}
    made = 0
    if guide <> invalid and type(guide.channels) = "roAssociativeArray" then
        g = guide.channels
        made = guide.made
        if made = invalid then made = 0
    end if
    x = {}
    if xt <> invalid then x = { server: server, user: user, pass: pass }
    out.addFields({ channels: root, linked: linked, xtream: x, guide: g, guideMade: made, template: template, sig: sig, history: hist })
    m.top.result = out
end sub

'
' "Continuar viendo" shared with the phone and Mac. Their entries: {episode, id, ext, title (series),
' subtitle ("T1 · E3  Name"), poster, seriesId, position ms, duration ms, updated epoch ms}. The Roku's:
' {k, kind, id, ext, t ("Series · Temporada 1 · 3. Name"), p, s, pos s, dur s, sn, en, u epoch ms}.
function fromCloudWatch(w as dynamic) as dynamic
    if type(w) <> "roAssociativeArray" then return invalid
    id = toStr(w.id)
    if id = "" then return invalid
    ep = (w.episode = true)
    h = { id: id, ext: toStr(w.ext), p: toStr(w.poster), s: toStr(w.seriesId) }
    if h.ext = "" then h.ext = "mp4"
    h.pos = Int(toNum(w.position) / 1000)
    h.dur = Int(toNum(w.duration) / 1000)
    h.u = toNum(w.updated)
    title = toStr(w.title)
    if ep then
        h.kind = "episode"
        h.k = "e" + id
        h.t = title
        rx = CreateObject("roRegex", "^T(\d+) · E(\d+)\s*(.*)$", "")
        mt = rx.Match(toStr(w.subtitle))
        if mt.Count() > 3 then
            h.sn = Int(Val(mt[1]))
            h.en = Int(Val(mt[2]))
            h.t = title + " · Temporada " + mt[1] + " · " + mt[2] + ". " + mt[3]
        end if
    else
        h.kind = "movie"
        h.k = "m" + id
        h.t = title
    end if
    return h
end function

function toCloudWatch(h as object) as dynamic
    if h.u = invalid then return invalid
    ep = (h.kind = "episode")
    title = toStr(h.t)
    subtitle = ""
    if ep then
        i = Instr(1, title, " · Temporada ")
        name = ""
        if i > 0 then
            rest = Mid(title, i + 3)
            title = Left(title, i - 1)
            j = Instr(1, rest, ". ")
            if j > 0 then name = Mid(rest, j + 2)
        end if
        if h.sn <> invalid and h.en <> invalid then subtitle = "T" + h.sn.ToStr() + " · E" + h.en.ToStr() + "  " + name
    end if
    pos& = h.pos
    dur& = h.dur
    return { episode: ep, id: toStr(h.id), ext: toStr(h.ext), title: title, subtitle: subtitle, poster: toStr(h.p), seriesId: toStr(h.s), position: pos& * 1000, duration: dur& * 1000, updated: h.u }
end function

function toNum(v as dynamic) as dynamic
    t = type(v)
    if t = "roInt" or t = "Integer" or t = "roLongInteger" or t = "LongInteger" or t = "roFloat" or t = "Float" or t = "roDouble" or t = "Double" then return v
    if t = "roString" or t = "String" then return Val(v)
    return 0
end function

' param = key, extra = the Roku's history (JSON): sent to the account
sub pushHistory()
    list = ParseJson(m.top.extra)
    out = []
    if type(list) = "roArray" then
        for each h in list
            w = toCloudWatch(h)
            if w <> invalid then out.push(w)
        end for
    end if
    r = rpc("roku_save_history", { p_key: m.top.param, p_entries: out })
    res = CreateObject("roSGNode", "ContentNode")
    res.addFields({ ok: (r <> invalid and r.failed = invalid) })
    m.top.result = res
end sub

' Universal+ channels: the same square tiles as the other apps
function fallbackLogo(name as string, logo as string) as string
    n = LCase(name)
    for each k in ["premiere", "cinema", "comedy", "crime", "reality"]
        if Instr(1, n, "universal " + k) > 0 then return "https://raw.githubusercontent.com/JXRiquelme/guia-tv/main/logos/universal-" + k + ".png"
    end for
    return logo
end function

' param = "CODE|KEY": the Roku asks to be linked; the phone confirms the code
sub linkRequest()
    parts = m.top.param.Split("|")
    r = rpc("roku_request", { p_code: parts[0], p_key: parts[1] })
    out = CreateObject("roSGNode", "ContentNode")
    ok = (r <> invalid and r.failed = invalid)
    msg = ""
    if r = invalid then msg = "No se pudo conectar con la nube. Revisa el internet del Roku."
    if r <> invalid and r.failed <> invalid then msg = "La nube aún no tiene la función para vincular el Roku (falta pegar las líneas en Supabase)."
    out.addFields({ ok: ok, msg: msg })
    m.top.result = out
end sub

' param = key: already linked?
sub linkCheck()
    r = rpc("roku_data", { p_key: m.top.param })
    out = CreateObject("roSGNode", "ContentNode")
    out.addFields({ linked: (r <> invalid and r.value <> invalid and type(r.value) = "roAssociativeArray") })
    m.top.result = out
end sub
