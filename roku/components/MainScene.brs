' AerioTV VOD para Roku: películas y series con los datos del servicio (servidor, usuario, contraseña).
' Todo se pide de a poco (categorías, luego los títulos de una categoría, luego los capítulos de una
' serie), así nunca se descarga el catálogo completo.

sub init()
    ' fixed name: reinstalling the app keeps the account, "Continuar viendo" and "Ver más tarde"
    m.reg = CreateObject("roRegistrySection", "aeriovod")
    m.login = m.top.findNode("login")
    m.loginList = m.top.findNode("loginList")
    m.loginStatus = m.top.findNode("loginStatus")
    m.home = m.top.findNode("home")
    m.tabMark = m.top.findNode("tabMark")
    m.tabLive = m.top.findNode("tabLive")
    m.hint = m.top.findNode("hint")
    m.tabMovies = m.top.findNode("tabMovies")
    m.guide = m.top.findNode("guide")
    m.guideList = m.top.findNode("guideList")
    m.guideName = m.top.findNode("guideName")
    m.guideNow = m.top.findNode("guideNow")
    m.guideTimes = m.top.findNode("guideTimes")
    m.guideNext = m.top.findNode("guideNext")
    m.timeHead = m.top.findNode("timeHead")
    m.side = m.top.findNode("side")
    m.sideList = m.top.findNode("sideList")
    m.keys = m.top.findNode("keys")
    m.previewTimer = m.top.findNode("previewTimer")
    m.osdLogo = m.top.findNode("osdLogo")
    m.osdHelp = m.top.findNode("osdHelp")
    m.guideTimer = m.top.findNode("guideTimer")
    m.tabSeries = m.top.findNode("tabSeries")
    m.cats = m.top.findNode("cats")
    m.grid = m.top.findNode("grid")
    m.gridStatus = m.top.findNode("gridStatus")
    m.seriesView = m.top.findNode("seriesView")
    m.seriesPoster = m.top.findNode("seriesPoster")
    m.seriesTitle = m.top.findNode("seriesTitle")
    m.seriesPlot = m.top.findNode("seriesPlot")
    m.seasons = m.top.findNode("seasons")
    m.episodes = m.top.findNode("episodes")
    m.video = m.top.findNode("video")
    m.osd = m.top.findNode("osd")
    m.osdTitle = m.top.findNode("osdTitle")
    m.osdState = m.top.findNode("osdState")
    m.osdBar = m.top.findNode("osdBar")
    m.osdTime = m.top.findNode("osdTime")
    m.osdLeft = m.top.findNode("osdLeft")
    m.toast = m.top.findNode("toast")
    m.toastBg = m.top.findNode("toastBg")
    m.catTimer = m.top.findNode("catTimer")
    m.toastTimer = m.top.findNode("toastTimer")
    m.osdTimer = m.top.findNode("osdTimer")

    m.loginList.observeField("itemSelected", "onLoginSelected")
    m.cats.observeField("itemFocused", "onCatFocused")
    m.cats.observeField("itemSelected", "onCatSelected")
    m.grid.observeField("itemSelected", "onGridSelected")
    m.guideList.observeField("itemFocused", "onGuideFocused")
    m.guideList.observeField("itemSelected", "onGuideSelected")
    m.sideList.observeField("itemSelected", "onSideSelected")
    m.previewTimer.observeField("fire", "onPreviewTimer")
    m.guideTimer.observeField("fire", "refreshNow")
    m.seasons.observeField("itemFocused", "onSeasonFocused")
    m.seasons.observeField("itemSelected", "onSeasonSelected")
    m.episodes.observeField("itemSelected", "onEpisodeSelected")
    m.video.observeField("state", "onVideoState")
    m.video.observeField("position", "onVideoPosition")
    m.catTimer.observeField("fire", "onCatTimer")
    m.toastTimer.observeField("fire", "hideToast")
    m.osdTimer.observeField("fire", "onOsdTick")

    m.server = readReg("server")
    m.user = readReg("user")
    m.pass = readReg("pass")
    m.list = readReg("list")
    ' linked from the phone: "Mis canales", the server login and the guide come from the Google account
    m.cloudKey = readReg("cloudKey")
    m.cloudGuide = invalid
    m.ghGuide = invalid
    m.ghAsked = false
    m.cloudSig = ""
    m.cloudQuiet = false
    m.linkKey = ""
    if m.server = "" or m.user = "" or m.pass = "" or m.list = "" then loadDefaults()
    ' the app always opens on TV, Canal 13, full screen
    m.mode = "live"
    m.firstStart = true
    m.stayFull = false
    m.stallSince = 0
    m.liveRetry = 0
    m.reconnectTimer = invalid
    ' movies and series: presses add up to one jump, made once the arrows rest
    m.seekTarget = -1
    m.holdDir = 0
    m.holdTicks = 0
    m.seekTimer = m.top.findNode("seekTimer")
    m.seekTimer.observeField("fire", "onSeekTimer")
    m.holdTimer = m.top.findNode("holdTimer")
    m.holdTimer.observeField("fire", "onHoldTimer")
    m.pickedAt = -10000
    m.sideOpen = false
    m.liveUrl = ""
    m.liveFull = false
    m.liveIndex = invalid
    m.guide2 = invalid
    m.guideFilled = false
    m.winStart = 0
    m.tabCursor = m.mode
    m.liveMode = false
    m.channelsNode = invalid
    m.searchResults = invalid
    m.searchText = ""
    m.cache = {}
    m.cacheOrder = []
    m.catIds = []
    m.tasks = {}
    m.returnTo = "home"
    m.lastSaved = 0
    m.tabsFocused = false
    m.focusEpisodeId = ""
    m.audioChecked = false
    m.osdHideAt = 0
    m.indexReady = {}
    m.indexTasks = {}
    m.prepDone = {}
    m.prepStarted = false
    m.pendingSearch = false
    ' the search index is checked and prepared later, in background tasks (nothing here slows the start)
    m.prepTimer = m.top.findNode("prepTimer")
    m.prepTimer.observeField("fire", "onPrepTimer")
    m.clock = CreateObject("roTimespan")
    m.cloudTimer = m.top.findNode("cloudTimer")
    m.cloudTimer.observeField("fire", "onCloudTimer")
    m.linkTimer = m.top.findNode("linkTimer")
    m.linkTimer.observeField("fire", "onLinkTimer")
    if m.cloudKey <> "" then m.cloudTimer.control = "start"

    if (m.server <> "" and m.user <> "" and m.pass <> "") or m.cloudKey <> "" then
        showHome()
    else
        showLogin("")
    end if
end sub

' The installed package may carry the account (pkg:/source/account.json, never published), so a
' fresh install starts signed in.
sub loadDefaults()
    raw = ReadAsciiFile("pkg:/source/account.json")
    if raw = "" then return
    a = ParseJson(raw)
    if type(a) <> "roAssociativeArray" then return
    if a.server <> invalid and m.server = "" then m.server = a.server
    if a.user <> invalid and m.user = "" then m.user = a.user
    if a.pass <> invalid and m.pass = "" then m.pass = a.pass
    if a.list <> invalid and m.list = "" then m.list = a.list
end sub

' ------------------------------------------------------------------ sign in

sub showLogin(status as string)
    m.home.visible = false
    m.seriesView.visible = false
    m.login.visible = true
    m.loginStatus.text = status
    refreshLoginList()
    m.loginList.setFocus(true)
end sub

sub refreshLoginList()
    root = CreateObject("roSGNode", "ContentNode")
    srv = m.server
    if srv = "" then srv = "(toca para escribir)"
    usr = m.user
    if usr = "" then usr = "(toca para escribir)"
    pwd = "(toca para escribir)"
    if m.pass <> "" then pwd = String(Len(m.pass), "*")
    lst = m.list
    if lst = "" then lst = "(toca para escribir)"
    for each t in ["Vincular con tu cuenta de Google (desde el teléfono)", "Servidor:  " + srv, "Usuario:  " + usr, "Contraseña:  " + pwd, "Lista de canales (opcional):  " + lst, "Conectar"]
        n = root.createChild("ContentNode")
        n.title = t
    end for
    focused = m.loginList.itemFocused
    m.loginList.content = root
    if focused > 0 then m.loginList.jumpToItem = focused
end sub

sub onLoginSelected()
    i = m.loginList.itemSelected
    if i = 0 then
        startLink()
        return
    end if
    i = i - 1
    if i = 0 then
        value = m.server
        if value = "" then value = "http://"
        askText("Dirección del servidor", value, "server")
    else if i = 1 then
        askText("Usuario", m.user, "user")
    else if i = 2 then
        askText("Contraseña", m.pass, "pass")
    else if i = 3 then
        value = m.list
        if value = "" then value = "https://tinyurl.com/"
        askText("Enlace de la lista de canales", value, "list")
    else
        connect()
    end if
end sub

sub askText(title as string, value as string, field as string)
    dlg = CreateObject("roSGNode", "StandardKeyboardDialog")
    if dlg = invalid then dlg = CreateObject("roSGNode", "KeyboardDialog")
    dlg.title = title
    dlg.text = value
    dlg.buttons = ["Aceptar", "Cancelar"]
    dlg.observeField("buttonSelected", "onKeyboardButton")
    m.kbField = field
    m.kb = dlg
    m.top.dialog = dlg
end sub

sub onKeyboardButton()
    dlg = m.kb
    if dlg = invalid then return
    if dlg.buttonSelected = 0 then
        value = dlg.text.Trim()
        if m.kbField = "server" then m.server = value
        if m.kbField = "user" then m.user = value
        if m.kbField = "pass" then m.pass = value
        if m.kbField = "list" then m.list = value
        if m.kbField = "search" then m.searchText = value
    end if
    dlg.close = true
    m.kb = invalid
    if m.kbField = "search" then
        if dlg.buttonSelected = 0 then runSearch() else m.cats.setFocus(true)
        return
    end if
    refreshLoginList()
    m.loginList.setFocus(true)
end sub

sub connect()
    m.server = normalizeServer(m.server)
    if m.server = "" or m.user = "" or m.pass = "" then
        m.loginStatus.text = "Completa servidor, usuario y contraseña."
        return
    end if
    m.loginStatus.text = "Conectando..."
    refreshLoginList()
    runTask("auth", "", "onAuth")
end sub

sub onAuth(ev as object)
    t = ev.getRoSGNode()
    if ev.getField() = "error" then
        m.loginStatus.text = t.error
        return
    end if
    r = t.result
    if r = invalid then return
    if r.ok then
        writeReg("server", m.server)
        writeReg("user", m.user)
        writeReg("pass", m.pass)
        writeReg("list", m.list)
        m.channelsNode = invalid
        m.login.visible = false
        m.cache = {}
        m.cacheOrder = []
        showHome()
    else
        m.loginStatus.text = r.msg
    end if
end sub

function normalizeServer(s as string) as string
    s = s.Trim()
    if s = "" or s = "http://" or s = "https://" then return ""
    if LCase(Left(s, 4)) <> "http" then s = "http://" + s
    p = Instr(1, s, "://")
    if p > 0 then
        slash = Instr(p + 3, s, "/")
        if slash > 0 then s = Left(s, slash - 1)
    end if
    return s
end function

' ------------------------------------------------------------------ catalog

sub showHome()
    m.login.visible = false
    m.seriesView.visible = false
    m.video.visible = false
    m.home.visible = true
    paintTabs()
    if m.mode = "live" then
        showLive()
        return
    end if
    stopLive()
    m.guide.visible = false
    m.cats.visible = true
    m.grid.visible = true
    m.guideTimer.control = "stop"
    m.grid.content = CreateObject("roSGNode", "ContentNode")
    m.gridStatus.text = "Cargando categorías..."
    loading = CreateObject("roSGNode", "ContentNode")
    n = loading.createChild("ContentNode")
    n.title = "Cargando..."
    m.cats.content = loading
    m.catIds = [""]
    if m.tabsFocused then m.keys.setFocus(true) else m.cats.setFocus(true)
    if m.mode = "series" then runTask("seriescats", "", "onCats") else runTask("vodcats", "", "onCats")
end sub

function tabNode(mode as string) as object
    if mode = "series" then return m.tabSeries
    if mode = "movies" then return m.tabMovies
    return m.tabLive
end function

' the mark sits on the active section; while the tabs have the focus it follows the cursor (bright)
sub paintTabs()
    m.hint.visible = (m.mode <> "live")
    for each mode in ["live", "movies", "series"]
        t = tabNode(mode)
        if mode = m.mode then t.color = "0xFFFFFFFF" else t.color = "0x8A93AFFF"
    end for
    if m.tabsFocused then
        m.tabMark.translation = tabNode(m.tabCursor).translation
        m.tabMark.color = "0x2563EBFF"
    else
        m.tabMark.translation = tabNode(m.mode).translation
        m.tabMark.color = "0x2563EB55"
    end if
end sub

sub focusTabs(on as boolean)
    m.tabsFocused = on
    m.tabCursor = m.mode
    paintTabs()
    if on then
        m.keys.setFocus(true)
        if not m.keys.hasFocus() then m.top.setFocus(true)
    else if m.mode = "live" then
        m.guideList.setFocus(true)
    else
        m.cats.setFocus(true)
    end if
end sub

sub moveTabCursor(delta as integer)
    order = ["live", "movies", "series"]
    i = 0
    for j = 0 to 2
        if order[j] = m.tabCursor then i = j
    end for
    i = i + delta
    if i < 0 then i = 0
    if i > 2 then i = 2
    m.tabCursor = order[i]
    paintTabs()
end sub

sub switchMode(mode as string)
    m.tabsFocused = false
    if mode = m.mode then
        focusTabs(false)
        return
    end if
    m.mode = mode
    writeReg("mode", m.mode)
    ' what was watched on the phone or Mac shows up in "Continuar viendo"
    if mode <> "live" and m.cloudKey <> "" and m.channelsNode <> invalid then
        m.cloudQuiet = true
        runTask("cloud", m.cloudKey, "onCloud")
    end if
    showHome()
end sub

sub onCats(ev as object)
    t = ev.getRoSGNode()
    if ev.getField() = "error" then
        m.gridStatus.text = t.error + Chr(10) + "Pulsa * para revisar los datos del servicio."
        return
    end if
    r = t.result
    if r = invalid then return
    root = CreateObject("roSGNode", "ContentNode")
    n = root.createChild("ContentNode")
    n.title = "Buscar"
    n = root.createChild("ContentNode")
    n.title = "Continuar viendo"
    n = root.createChild("ContentNode")
    n.title = "★  Ver más tarde"
    m.catIds = ["__search", "__continue", "__later"]
    m.searchResults = invalid
    for i = 0 to r.getChildCount() - 1
        c = r.getChild(i)
        n = root.createChild("ContentNode")
        n.title = c.title
        m.catIds.push(c.id)
    end for
    m.cats.content = root
    m.gridStatus.text = ""
    startIndex()
    ' open on "Continuar viendo" when there is something to continue, else on the first category
    start = 1
    if historyFor(m.mode).Count() = 0 then
        start = 3
        if laterFor(m.mode).Count() > 0 then start = 2
        if start >= m.catIds.Count() then start = 1
    end if
    m.cats.jumpToItem = start
    if not m.tabsFocused then m.cats.setFocus(true)
    loadCategory(start)
end sub

sub onCatFocused()
    if m.tabsFocused then return
    m.catTimer.control = "stop"
    m.catTimer.control = "start"
end sub

sub onCatTimer()
    loadCategory(m.cats.itemFocused)
end sub

sub onCatSelected()
    if m.tabsFocused then
        switchMode(m.tabCursor)
        return
    end if
    if m.catIds[m.cats.itemSelected] = "__search" then
        what = "películas"
        if m.mode = "series" then what = "series"
        askText("Buscar " + what, m.searchText, "search")
        return
    end if
    if m.grid.content <> invalid and m.grid.content.getChildCount() > 0 then m.grid.setFocus(true)
end sub

sub runSearch()
    if m.searchText = "" then
        m.cats.setFocus(true)
        return
    end if
    m.grid.content = CreateObject("roSGNode", "ContentNode")
    m.searchMode = m.mode
    m.cats.setFocus(true)
    if m.indexReady.DoesExist(m.mode) then
        m.gridStatus.text = "Buscando «" + m.searchText + "»..."
        scanIndex()
    else
        ' the index is still being prepared (it started when the section opened): search when it ends
        m.pendingSearch = true
        startIndex()
        m.gridStatus.text = "Preparando el buscador (solo la primera vez)..."
    end if
end sub

sub scanIndex()
    t = CreateObject("roSGNode", "ApiTask")
    t.kind = "search"
    t.mode = m.mode
    t.param = m.searchText
    t.observeField("result", "onSearch")
    t.observeField("error", "onSearch")
    m.tasks["search"] = t
    t.control = "RUN"
end sub

' every title of this section into a small file, so searching takes seconds. It is kept between
' sessions and refreshed once a day; the app prepares it from the start (see onPrepTimer).
sub startIndex()
    ids = []
    for each id in m.catIds
        if Left(id, 2) <> "__" and id <> "" then ids.push(id)
    end for
    runIndex(m.mode, ids, 6)
end sub

sub runIndex(mode as string, ids as object, parallel as integer)
    if mode <> "movies" and mode <> "series" then return
    if m.indexTasks[mode] <> invalid then return
    if m.server = "" or m.user = "" or m.pass = "" then return
    t = CreateObject("roSGNode", "ApiTask")
    t.server = m.server
    t.user = m.user
    t.pass = m.pass
    t.kind = "index"
    t.mode = mode
    t.param = parallel.ToStr()
    t.extra = FormatJson(ids)
    t.observeField("progress", "onIndexProgress")
    m.indexTasks[mode] = t
    t.control = "RUN"
end sub

' a few seconds after the app opens: movies' index, then series' (only if older than a day)
sub onPrepTimer()
    if m.indexTasks["movies"] = invalid and not m.prepDone.DoesExist("movies") then
        runIndex("movies", [], 2)
    else if m.indexTasks["movies"] = invalid and m.indexTasks["series"] = invalid and not m.prepDone.DoesExist("series") then
        runIndex("series", [], 2)
    end if
end sub

sub onIndexProgress(ev as object)
    t = ev.getRoSGNode()
    mode = t.mode
    if t.progress = "done" or t.progress = "failed" then
        if t.progress = "done" then m.indexReady[mode] = true
        m.indexTasks[mode] = invalid
        m.prepDone[mode] = true
        if not m.prepDone.DoesExist("series") then m.prepTimer.control = "start"
        if m.pendingSearch = true and m.mode = mode and m.currentCat = "__search" then
            m.pendingSearch = false
            m.gridStatus.text = "Buscando «" + m.searchText + "»..."
            scanIndex()
        end if
        return
    end if
    if m.pendingSearch = true and m.mode = mode and m.currentCat = "__search" then
        m.gridStatus.text = "Preparando el buscador (solo la primera vez): " + t.progress + " categorías"
    end if
end sub

sub onSearch(ev as object)
    t = ev.getRoSGNode()
    if t.mode <> m.mode or m.currentCat <> "__search" then return
    if ev.getField() = "error" then
        m.gridStatus.text = t.error
        return
    end if
    if t.result = invalid then return
    m.searchResults = t.result
    setGrid(t.result, "Nada encontrado para «" + m.searchText + "».")
    if t.result.getChildCount() > 0 then m.grid.setFocus(true)
end sub

sub loadCategory(i as integer)
    if i < 0 or i >= m.catIds.Count() then return
    id = m.catIds[i]
    if id = "" then return
    m.currentCat = id
    if id = "__search" then
        if m.searchResults <> invalid then
            setGrid(m.searchResults, "Nada encontrado.")
        else
            m.grid.content = CreateObject("roSGNode", "ContentNode")
            m.gridStatus.text = "Pulsa OK para buscar por nombre."
        end if
        return
    end if
    if id = "__continue" then
        setGrid(continueContent(), "Aún no has visto nada.")
        return
    end if
    if id = "__later" then
        setGrid(laterContent(), "Vacío. En cualquier título pulsa * y elige «Agregar a Ver más tarde».")
        return
    end if
    key = m.mode + ":" + id
    if m.cache.DoesExist(key) then
        setGrid(m.cache[key], "Esta categoría está vacía.")
        return
    end if
    m.grid.content = CreateObject("roSGNode", "ContentNode")
    m.gridStatus.text = "Cargando..."
    m.loadingKey = key
    if m.mode = "series" then runTask("series", id, "onCategory") else runTask("vod", id, "onCategory")
end sub

sub onCategory(ev as object)
    t = ev.getRoSGNode()
    key = "movies:" + t.param
    if t.kind = "series" then key = "series:" + t.param
    if ev.getField() = "error" then
        if key = m.loadingKey then m.gridStatus.text = t.error
        return
    end if
    r = t.result
    if r = invalid then return
    ' keep the last categories in memory (going back to one is instant)
    m.cache[key] = r
    m.cacheOrder.push(key)
    if m.cacheOrder.Count() > 8 then
        old = m.cacheOrder.Shift()
        if old <> key then m.cache.Delete(old)
    end if
    if key = m.loadingKey then setGrid(r, "Esta categoría está vacía.")
end sub

sub setGrid(content as object, emptyText as string)
    m.grid.content = content
    if content.getChildCount() = 0 then m.gridStatus.text = emptyText else m.gridStatus.text = ""
end sub

sub refreshSpecialCategory()
    if m.currentCat = "__continue" then setGrid(continueContent(), "Aún no has visto nada.")
    if m.currentCat = "__later" then setGrid(laterContent(), "Vacío. En cualquier título pulsa * y elige «Agregar a Ver más tarde».")
end sub

function focusedGridItem() as dynamic
    c = m.grid.content
    if c = invalid then return invalid
    return c.getChild(m.grid.itemFocused)
end function

sub onGridSelected()
    if m.tabsFocused then
        switchMode(m.tabCursor)
        return
    end if
    c = m.grid.content
    if c = invalid then return
    item = c.getChild(m.grid.itemSelected)
    if item = invalid then return
    if item.kind = "series" then
        openSeries(item.seriesId, item.title, item.hdPosterUrl)
    else if item.kind = "episode" and item.seriesId <> "" then
        ' a series in "Continuar viendo": open its episodes, standing on the one you were watching
        name = item.title
        cut = Instr(1, name, " · ")
        if cut > 1 then name = Left(name, cut - 1)
        m.focusEpisodeId = item.streamId
        openSeries(item.seriesId, name, item.hdPosterUrl)
    else
        m.returnTo = "home"
        playItem({ kind: item.kind, streamId: item.streamId, ext: item.ext, title: item.title, poster: item.hdPosterUrl, seriesId: item.seriesId })
    end if
end sub

' ------------------------------------------------------------------ live TV
' Full screen: up/down change channel, left opens the channel list over the picture, Back shows the
' guide (channel playing small at the top, programme grid below; moving in the grid plays it there).

sub showLive()
    m.cats.visible = false
    m.grid.visible = false
    m.guide.visible = true
    m.gridStatus.text = ""
    m.guideTimer.control = "start"
    if not m.ghAsked then
        m.ghAsked = true
        runTask("guide", "", "onGuide")
    end if
    if m.channelsNode <> invalid then
        fillGuide()
        if m.liveIndex = invalid then m.liveIndex = lastChannel()
        m.guideList.jumpToItem = m.liveIndex
        showGuideInfo(m.liveIndex)
        setPip()
        playChannel(m.liveIndex)
        if m.liveFull then m.keys.setFocus(true) else if not m.tabsFocused then m.guideList.setFocus(true)
        return
    end if
    ' linked to the account, or no list address: "Mis canales" (or the default list) with the server login
    if m.cloudKey <> "" or m.list = "" then
        m.gridStatus.text = "Cargando canales..."
        m.keys.setFocus(true)
        m.cloudQuiet = false
        runTask("cloud", m.cloudKey, "onCloud")
        return
    end if
    src = m.list
    ' no address typed: the list that comes inside the app
    if src = "" and CreateObject("roFileSystem").Exists("pkg:/source/canales.m3u") then src = "pkg:/source/canales.m3u"
    if src = "" then
        m.gridStatus.text = "Falta el enlace de tu lista de canales." + Chr(10) + "Pulsa * y elige «Cambiar servidor o usuario»."
        m.keys.setFocus(true)
        return
    end if
    m.gridStatus.text = "Cargando canales..."
    m.keys.setFocus(true)
    runTask("m3u", src, "onM3u")
end sub

sub onM3u(ev as object)
    t = ev.getRoSGNode()
    if ev.getField() = "error" then
        ' the address didn't answer: use the list that comes inside the app
        if Left(t.param, 4) <> "pkg:" and CreateObject("roFileSystem").Exists("pkg:/source/canales.m3u") then
            runTask("m3u", "pkg:/source/canales.m3u", "onM3u")
            return
        end if
        if m.mode = "live" then m.gridStatus.text = t.error
        return
    end if
    if t.result = invalid then return
    useChannels(t.result)
end sub

sub useChannels(node as object)
    m.channelsNode = node
    m.sideList.content = m.channelsNode
    urls = []
    for i = 0 to m.channelsNode.getChildCount() - 1
        urls.push(m.channelsNode.getChild(i).hdPosterUrl)
    end for
    runTask("logos", FormatJson(urls), "onLogos")
    if m.mode <> "live" then return
    m.gridStatus.text = ""
    if m.channelsNode.getChildCount() = 0 then
        m.gridStatus.text = "La lista no tiene canales."
        return
    end if
    fillGuide()
    if m.firstStart then
        ' opening the app: the last channel watched (Canal 13 the first time), full screen
        m.firstStart = false
        m.previewTimer.control = "stop"
        goFull()
        playChannel(lastChannel())
        goFull()
    else
        if m.liveIndex = invalid then m.liveIndex = lastChannel()
        m.guideList.jumpToItem = m.liveIndex
        setPip()
        playChannel(m.liveIndex)
        if m.liveFull then m.keys.setFocus(true) else if not m.tabsFocused then m.guideList.setFocus(true)
    end if
end sub

sub onLogos(ev as object)
    t = ev.getRoSGNode()
    if ev.getField() = "error" or t.result = invalid or m.channelsNode = invalid then return
    map = t.result.logos
    for i = 0 to m.channelsNode.getChildCount() - 1
        ch = m.channelsNode.getChild(i)
        f = map[ch.hdPosterUrl]
        if f <> invalid then ch.hdPosterUrl = f
    end for
end sub

function canal13Index() as integer
    for i = 0 to m.channelsNode.getChildCount() - 1
        ch = m.channelsNode.getChild(i)
        if ch.tvg = "canal13" or LCase(ch.title) = "canal 13" then return i
    end for
    return 0
end function

sub onGuide(ev as object)
    t = ev.getRoSGNode()
    if ev.getField() = "error" or t.result = invalid then return
    m.ghGuide = t.result.guide
    mergeGuides()
end sub

' the account's guide (built by the phone or Mac, with their time corrections) goes over the one
' of the automatic GitHub service, if there is one
sub mergeGuides()
    g = {}
    if type(m.ghGuide) = "roAssociativeArray" then
        for each k in m.ghGuide
            g[k] = m.ghGuide[k]
        end for
    end if
    if type(m.cloudGuide) = "roAssociativeArray" then
        for each k in m.cloudGuide
            g[k] = m.cloudGuide[k]
        end for
    end if
    m.guide2 = g
    m.guideFilled = false
    refreshNow()
end sub

' ------------------------------------------------------------------ Google account (linked from the phone)

sub onCloud(ev as object)
    t = ev.getRoSGNode()
    quiet = m.cloudQuiet
    m.cloudQuiet = false
    if ev.getField() = "error" then
        if quiet then return
        ' no answer from the cloud: the list address if there is one
        if m.list <> "" then
            runTask("m3u", m.list, "onM3u")
        else if m.mode = "live" then
            m.gridStatus.text = t.error
        end if
        return
    end if
    r = t.result
    if r = invalid then return
    mergeHistory(r.history)
    x = r.xtream
    if type(x) = "roAssociativeArray" and x.server <> invalid and x.server <> "" then
        if m.server = "" or m.user = "" or m.pass = "" then
            m.server = x.server
            m.user = x.user
            m.pass = x.pass
            writeReg("server", m.server)
            writeReg("user", m.user)
            writeReg("pass", m.pass)
        end if
    end if
    made = r.guideMade
    now = CreateObject("roDateTime").AsSeconds()
    if made <> invalid and made > 0 and now - made < 20 * 3600 then m.cloudGuide = r.guide else m.cloudGuide = invalid
    if r.channels.getChildCount() = 0 then
        if quiet then return
        if m.list <> "" then
            runTask("m3u", m.list, "onM3u")
        else if m.mode = "live" then
            m.gridStatus.text = "No se pudieron cargar los canales. Revisa servidor, usuario y contraseña (* > Cambiar servidor o usuario)."
        end if
        return
    end if
    changed = (r.sig <> m.cloudSig)
    m.cloudSig = r.sig
    if quiet and m.channelsNode <> invalid then
        if changed then
            ' channels changed on another device: same channel keeps playing (found by name)
            playing = ""
            if m.liveIndex <> invalid then
                ch = m.channelsNode.getChild(m.liveIndex)
                if ch <> invalid then playing = ch.title
            end if
            m.channelsNode = r.channels
            m.sideList.content = m.channelsNode
            for i = 0 to m.channelsNode.getChildCount() - 1
                if m.channelsNode.getChild(i).title = playing then m.liveIndex = i
            end for
            if m.liveIndex <> invalid and m.liveIndex >= m.channelsNode.getChildCount() then m.liveIndex = 0
            fillGuide()
            sendLogos()
        end if
        mergeGuides()
        return
    end if
    mergeGuides()
    useChannels(r.channels)
end sub

sub sendLogos()
    urls = []
    for i = 0 to m.channelsNode.getChildCount() - 1
        urls.push(m.channelsNode.getChild(i).hdPosterUrl)
    end for
    runTask("logos", FormatJson(urls), "onLogos")
end sub

' every 10 minutes: changes made on the phone or Mac (channels, guide)
sub onCloudTimer()
    if m.cloudKey = "" or m.channelsNode = invalid then return
    m.cloudQuiet = true
    runTask("cloud", m.cloudKey, "onCloud")
end sub

' The Roku shows a code; on the phone (TVOD > Configuración > Vincular un Roku) the code is typed and
' this Roku gets read access to the account's channels, login and guide.
sub startLink()
    alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    code = ""
    for i = 1 to 8
        code = code + Mid(alphabet, Rnd(32), 1)
    end for
    key = CreateObject("roDeviceInfo").GetRandomUUID() + CreateObject("roDeviceInfo").GetRandomUUID()
    key = key.Replace("-", "")
    m.linkCode = code
    m.linkKey = key
    m.linkStarted = CreateObject("roDateTime").AsSeconds()
    showToast("Preparando el código...")
    runTask("linkreq", code + "|" + key, "onLinkReq")
end sub

sub onLinkReq(ev as object)
    t = ev.getRoSGNode()
    if ev.getField() = "error" or t.result = invalid then return
    if not t.result.ok then
        showLongToast(t.result.msg)
        return
    end if
    hideToast()
    shown = Left(m.linkCode, 4) + "-" + Mid(m.linkCode, 5)
    dlg = CreateObject("roSGNode", "StandardMessageDialog")
    lines = ["En tu teléfono abre TVOD > Configuración > «Vincular un Roku» y escribe este código:", "", shown, "", "Vale 15 minutos. Esta pantalla se cierra sola cuando quede vinculado."]
    if dlg = invalid then
        dlg = CreateObject("roSGNode", "Dialog")
        dlg.message = lines.Join(Chr(10))
    else
        dlg.message = lines
    end if
    dlg.title = "Vincular con tu cuenta de Google"
    dlg.buttons = ["Cancelar"]
    dlg.observeField("buttonSelected", "onLinkCancel")
    m.linkDlg = dlg
    m.top.dialog = dlg
    m.linkTimer.control = "start"
end sub

sub onLinkCancel()
    m.linkTimer.control = "stop"
    m.linkKey = ""
    if m.linkDlg <> invalid then m.linkDlg.close = true
    m.linkDlg = invalid
    restoreFocus()
end sub

sub onLinkTimer()
    if m.linkKey = "" then
        m.linkTimer.control = "stop"
        return
    end if
    if CreateObject("roDateTime").AsSeconds() - m.linkStarted > 15 * 60 then
        onLinkCancel()
        showLongToast("El código venció. Vuelve a elegir «Vincular con tu cuenta de Google».")
        return
    end if
    runTask("linkcheck", m.linkKey, "onLinkCheck")
end sub

sub onLinkCheck(ev as object)
    t = ev.getRoSGNode()
    if ev.getField() = "error" or t.result = invalid or m.linkKey = "" then return
    if t.param <> m.linkKey or not t.result.linked then return
    m.linkTimer.control = "stop"
    m.cloudKey = m.linkKey
    m.linkKey = ""
    writeReg("cloudKey", m.cloudKey)
    if m.linkDlg <> invalid then m.linkDlg.close = true
    m.linkDlg = invalid
    showToast("Roku vinculado con tu cuenta")
    m.cloudTimer.control = "start"
    reloadChannels()
end sub

sub unlink()
    m.cloudKey = ""
    m.cloudGuide = invalid
    m.cloudSig = ""
    writeReg("cloudKey", "")
    m.cloudTimer.control = "stop"
    showToast("Roku desvinculado")
    if m.server = "" or m.user = "" or m.pass = "" then
        showLogin("")
        return
    end if
    reloadChannels()
end sub

' channels again from their source (account, list or default list), staying on the same channel by name
sub reloadChannels()
    stopLive()
    m.channelsNode = invalid
    m.liveIndex = invalid
    m.firstStart = true
    m.mode = "live"
    if m.login.visible then m.login.visible = false
    showHome()
end sub

' the channel watched last (found by name, so it survives changes in the list); Canal 13 the first time
function lastChannel() as integer
    if m.channelsNode = invalid then return 0
    name = readReg("lastChannelName")
    if name <> "" then
        for i = 0 to m.channelsNode.getChildCount() - 1
            if m.channelsNode.getChild(i).title = name then return i
        end for
    end if
    i = Val(readReg("lastChannel"))
    if readReg("lastChannel") = "" or i < 0 or i >= m.channelsNode.getChildCount() then return canal13Index()
    return Int(i)
end function

' half-hour where the grid starts
function windowStart() as integer
    now = CreateObject("roDateTime").AsSeconds()
    return Int(now / 1800) * 1800
end function

' programmes and window into every channel, then (re)draw the grid
sub fillGuide()
    if m.channelsNode = invalid then return
    win = windowStart()
    m.winStart = win
    for i = 0 to m.channelsNode.getChildCount() - 1
        ch = m.channelsNode.getChild(i)
        progs = []
        if m.guide2 <> invalid and ch.tvg <> "" then
            list = m.guide2[ch.tvg]
            if list <> invalid then progs = list
        end if
        if ch.hasField("progs") then
            ch.progs = progs
            ch.winStart = win
        else
            ch.addFields({ progs: progs, winStart: win })
        end if
        pr = nowNext(ch.tvg)
        text = ""
        if pr.now <> invalid then text = hhmm(pr.now[0]) + "  " + pr.now[2]
        ch.description = text
    end for
    focused = m.guideList.itemFocused
    m.guideList.content = m.channelsNode
    if focused >= 0 then m.guideList.jumpToItem = focused
    drawTimeHead(win)
end sub

sub drawTimeHead(win as integer)
    m.timeHead.removeChildrenIndex(m.timeHead.getChildCount(), 0)
    for k = 0 to 5
        l = m.timeHead.createChild("Label")
        l.translation = [336 + k * 243, 0]
        l.font = "font:SmallestSystemFont"
        l.color = "0x8A93AFFF"
        l.text = hhmm(win + k * 1800)
    end for
end sub

' every minute: the side list texts; every half hour: the grid moves on
sub refreshNow()
    if m.channelsNode = invalid then return
    ' full screen: the hidden lists are left alone (they are brought up to date on the way back)
    if m.liveFull then return
    if m.winStart <> windowStart() or m.guide2 <> invalid and not m.guideFilled then
        m.guideFilled = (m.guide2 <> invalid)
        fillGuide()
    else
        updateNowTexts()
    end if
    if m.guide.visible and m.guideList.itemFocused >= 0 then showGuideInfo(m.guideList.itemFocused)
end sub

sub updateNowTexts()
    if m.channelsNode = invalid then return
    for i = 0 to m.channelsNode.getChildCount() - 1
        ch = m.channelsNode.getChild(i)
        pr = nowNext(ch.tvg)
        text = ""
        if pr.now <> invalid then text = hhmm(pr.now[0]) + "  " + pr.now[2]
        if ch.description <> text then ch.description = text
    end for
end sub

function nowNext(tvg as string) as object
    out = { now: invalid, next: invalid }
    if m.guide2 = invalid or tvg = "" then return out
    list = m.guide2[tvg]
    if list = invalid then return out
    now = CreateObject("roDateTime").AsSeconds()
    for i = 0 to list.Count() - 1
        p = list[i]
        if p[0] <= now and now < p[1] then
            out.now = p
            if i + 1 < list.Count() then out.next = list[i + 1]
            return out
        end if
        if p[0] > now then
            out.next = p
            return out
        end if
    end for
    return out
end function

function hhmm(secs as dynamic) as string
    d = CreateObject("roDateTime")
    d.FromSeconds(Int(secs))
    d.ToLocalTime()
    h = d.GetHours()
    mi = d.GetMinutes()
    hs = h.ToStr()
    if h < 10 then hs = "0" + hs
    ms = mi.ToStr()
    if mi < 10 then ms = "0" + ms
    return hs + ":" + ms
end function

sub showGuideInfo(index as integer)
    if m.channelsNode = invalid then return
    ch = m.channelsNode.getChild(index)
    if ch = invalid then return
    m.guideName.text = ch.shortDescriptionLine2 + "   " + ch.title
    pr = nowNext(ch.tvg)
    if pr.now <> invalid then
        m.guideNow.text = pr.now[2]
        m.guideTimes.text = hhmm(pr.now[0]) + " - " + hhmm(pr.now[1])
    else
        m.guideNow.text = "Sin información de programación"
        m.guideTimes.text = ""
    end if
    if pr.next <> invalid then m.guideNext.text = "Luego  " + hhmm(pr.next[0]) + "  " + pr.next[2] else m.guideNext.text = ""
end sub

' moving in the grid: show it and, after a moment, play it in the small picture
sub onGuideFocused()
    if m.tabsFocused then return
    i = m.guideList.itemFocused
    showGuideInfo(i)
    m.previewTimer.control = "stop"
    m.previewTimer.control = "start"
end sub

sub onPreviewTimer()
    if not m.home.visible or not m.guide.visible or m.liveFull or m.firstStart then return
    i = m.guideList.itemFocused
    if i >= 0 and i <> m.liveIndex then playChannel(i)
end sub

sub onGuideSelected()
    if m.tabsFocused then
        switchMode(m.tabCursor)
        return
    end if
    m.pickedAt = m.clock.TotalMilliseconds()
    i = m.guideList.itemSelected
    if i <> m.liveIndex or not m.video.visible then playChannel(i)
    goFull()
end sub

sub onSideSelected()
    m.pickedAt = m.clock.TotalMilliseconds()
    i = m.sideList.itemSelected
    closeSide()
    if i <> m.liveIndex then playChannel(i)
end sub

sub setPip()
    ' full screen only ends when the user presses Back: nothing else may shrink the picture
    if m.stayFull and m.liveMode then
        goFull()
        return
    end if
    ' the small picture only exists inside the guide
    m.home.visible = true
    m.guide.visible = true
    m.liveFull = false
    m.video.translation = [1210, 40]
    m.video.width = 650
    m.video.height = 366
    m.osd.visible = false
end sub

sub goFull()
    m.liveFull = true
    m.stayFull = true
    m.home.visible = false
    m.video.translation = [0, 0]
    m.video.width = 1920
    m.video.height = 1080
    m.keys.setFocus(true)
    showOsd()
end sub

' Back while watching full screen: the guide, with this channel small at the top
sub backToGuide()
    m.stayFull = false
    m.liveFull = false
    refreshNow()
    closeSide()
    m.home.visible = true
    m.mode = "live"
    paintTabs()
    m.guide.visible = true
    m.cats.visible = false
    m.grid.visible = false
    setPip()
    showGuideInfo(m.liveIndex)
    m.guideList.jumpToItem = m.liveIndex
    m.guideList.setFocus(true)
end sub

sub openSide()
    if m.channelsNode = invalid then return
    ' only the "now playing" texts that changed: touching the whole list makes the picture blink
    updateNowTexts()
    m.osd.visible = false
    m.sideOpen = true
    m.side.opacity = 1
    m.sideList.jumpToItem = m.liveIndex
    m.sideList.setFocus(true)
end sub

sub closeSide()
    if not m.sideOpen then return
    m.sideOpen = false
    m.side.opacity = 0
    m.keys.setFocus(true)
end sub

sub stopLive()
    m.previewTimer.control = "stop"
    if m.liveMode then
        m.video.control = "stop"
        m.video.visible = false
        m.liveMode = false
    end if
    m.liveFull = false
    m.stayFull = false
    m.video.translation = [0, 0]
    m.video.width = 1920
    m.video.height = 1080
end sub

function altIndex(name as string) as integer
    a = ParseJson(readReg("alt"))
    if type(a) <> "roAssociativeArray" then return 0
    v = a[name]
    if v = invalid then return 0
    return v
end function

sub setAlt(name as string, i as integer)
    a = ParseJson(readReg("alt"))
    if type(a) <> "roAssociativeArray" then a = {}
    a[name] = i
    writeReg("alt", FormatJson(a))
end sub

sub playChannel(index as integer, force = false as boolean)
    if m.channelsNode = invalid then return
    n = m.channelsNode.getChildCount()
    if n = 0 then return
    if index < 0 then index = n - 1
    if index >= n then index = 0
    ch = m.channelsNode.getChild(index)
    opts = ch.options
    k = altIndex(ch.title)
    if k >= opts.Count() then k = 0
    url = opts[k].url
    ' the same channel already on screen: leave it playing, never reload it
    if not force and m.liveMode and m.video.visible and m.liveUrl = url then
        st = m.video.state
        if st = "playing" or st = "buffering" or st = "paused" then return
    end if
    m.liveUrl = url
    m.liveIndex = index
    writeReg("lastChannel", index.ToStr())
    writeReg("lastChannelName", ch.title)
    m.liveMode = true
    m.playing = invalid
    m.resumeAt = 0
    m.playTitle = ch.shortDescriptionLine2 + "   " + ch.title
    m.osdTitle.text = m.playTitle
    m.osdLogo.uri = ch.hdPosterUrl
    m.osdHelp.text = "OK opción de señal  ·  arriba/abajo cambia de canal  ·  izquierda lista de canales  ·  Atrás guía"
    fmt = "ts"
    if Instr(1, LCase(url), ".m3u8") > 0 then fmt = "hls"
    other = "hls"
    if fmt = "hls" then other = "ts"
    m.cands = [{ url: url, fmt: fmt }, { url: url, fmt: other }]
    m.candIdx = 0
    m.liveRetry = 0
    if m.reconnectTimer <> invalid then m.reconnectTimer.control = "stop"
    startLiveCandidate()
    if m.liveFull then
        showOsd()
        if opts.Count() > 1 then showToast(ch.title + "  ·  " + opts[k].label)
    end if
end sub

sub scheduleReconnect(seconds as float)
    if m.reconnectTimer = invalid then
        m.reconnectTimer = m.top.findNode("reconnectTimer")
        m.reconnectTimer.observeField("fire", "onReconnectTimer")
    end if
    m.reconnectTimer.control = "stop"
    m.reconnectTimer.duration = seconds
    m.reconnectTimer.control = "start"
end sub

sub onReconnectTimer()
    if not m.liveMode or not m.video.visible then return
    if m.video.state = "playing" then return
    startLiveCandidate()
end sub

sub startLiveCandidate()
    c = m.cands[m.candIdx]
    content = CreateObject("roSGNode", "ContentNode")
    content.url = c.url
    content.streamFormat = c.fmt
    content.title = m.playTitle
    content.live = true
    m.video.content = content
    m.video.visible = true
    m.video.control = "play"
    m.osdTimer.control = "start"
end sub

' natural order: down = next channel in the list, up = previous
sub zap(delta as integer)
    playChannel(m.liveIndex + delta)
end sub

sub showSignalMenu()
    ch = m.channelsNode.getChild(m.liveIndex)
    labels = []
    actions = []
    cur = altIndex(ch.title)
    i = 0
    for each o in ch.options
        label = o.label
        if i = cur then label = "> " + label
        labels.push(label)
        actions.push("o:" + i.ToStr())
        i = i + 1
    end for
    labels.push("Subtítulos")
    actions.push("subsLive")
    labels.push("Cerrar")
    actions.push("none")
    showMenu(ch.title, labels, actions)
end sub

sub updateLiveOsd()
    ch = m.channelsNode.getChild(m.liveIndex)
    pr = nowNext(ch.tvg)
    st = m.video.state
    if pr.now <> invalid then
        m.osdState.text = pr.now[2]
        m.osdTime.text = hhmm(pr.now[0]) + " - " + hhmm(pr.now[1])
        now = CreateObject("roDateTime").AsSeconds()
        span = pr.now[1] - pr.now[0]
        if span > 0 then m.osdBar.width = Int(1760 * (now - pr.now[0]) / span) else m.osdBar.width = 0
    else
        m.osdState.text = ""
        m.osdTime.text = ""
        m.osdBar.width = 0
    end if
    if st = "buffering" then m.osdState.text = "Cargando..."
    if pr.next <> invalid then m.osdLeft.text = "Luego: " + hhmm(pr.next[0]) + "  " + pr.next[2] else m.osdLeft.text = ""
end sub

' ------------------------------------------------------------------ one series

sub openSeries(seriesId as string, title as string, poster as string)
    if m.focusEpisodeId = invalid then m.focusEpisodeId = ""
    m.home.visible = false
    m.seriesView.visible = true
    m.seriesId = seriesId
    m.seriesName = title
    m.seriesCover = poster
    m.seriesTitle.text = title
    m.seriesPlot.text = "Cargando capítulos..."
    m.seriesPoster.uri = poster
    m.seriesNode = invalid
    m.seasons.content = CreateObject("roSGNode", "ContentNode")
    m.episodes.content = CreateObject("roSGNode", "ContentNode")
    m.seasons.setFocus(true)
    runTask("info", seriesId, "onSeriesInfo")
end sub

sub onSeriesInfo(ev as object)
    t = ev.getRoSGNode()
    if t.param <> m.seriesId then return
    if ev.getField() = "error" then
        m.seriesPlot.text = t.error
        return
    end if
    r = t.result
    if r = invalid then return
    m.seriesNode = r
    m.seriesPlot.text = r.plot
    if r.cover <> "" and m.seriesCover = "" then
        m.seriesCover = r.cover
        m.seriesPoster.uri = r.cover
    end if
    if r.getChildCount() = 0 then
        m.seriesPlot.text = "Esta serie no tiene capítulos disponibles."
        return
    end if
    ' where you left each episode
    for si = 0 to r.getChildCount() - 1
        season = r.getChild(si)
        for ei = 0 to season.getChildCount() - 1
            e = season.getChild(ei)
            h = findHistory("e" + e.streamId)
            if h <> invalid and h.pos > 30 then e.title = e.title + "   (vas en " + clock(h.pos) + ")"
        end for
    end for
    m.seasons.content = r
    m.episodes.content = r.getChild(0)
    target = m.focusEpisodeId
    m.focusEpisodeId = ""
    if target <> "" then
        for si = 0 to r.getChildCount() - 1
            season = r.getChild(si)
            for ei = 0 to season.getChildCount() - 1
                if season.getChild(ei).streamId = target then
                    m.seasons.jumpToItem = si
                    m.episodes.content = season
                    m.episodes.jumpToItem = ei
                    m.episodes.setFocus(true)
                    return
                end if
            end for
        end for
    end if
    if r.getChildCount() > 1 then m.seasons.setFocus(true) else m.episodes.setFocus(true)
end sub

sub onSeasonFocused()
    if m.seriesNode = invalid then return
    s = m.seriesNode.getChild(m.seasons.itemFocused)
    if s = invalid then return
    if m.episodes.content <> invalid and m.episodes.content.isSameNode(s) then return
    m.episodes.content = s
end sub

sub onSeasonSelected()
    m.episodes.setFocus(true)
end sub

sub onEpisodeSelected()
    if m.seriesNode = invalid then return
    s = m.seriesNode.getChild(m.seasons.itemFocused)
    if s = invalid then return
    e = s.getChild(m.episodes.itemSelected)
    if e = invalid then return
    m.returnTo = "series"
    epTitle = e.title
    cut = Instr(1, epTitle, "   (vas en ")
    if cut > 1 then epTitle = Left(epTitle, cut - 1)
    title = m.seriesName + " · " + s.title + " · " + epTitle
    playItem({ kind: "episode", streamId: e.streamId, ext: e.ext, title: title, poster: m.seriesCover, seriesId: m.seriesId, sn: e.season, en: e.epNum })
end sub

' ------------------------------------------------------------------ player

sub playItem(it as object)
    stopLive()
    m.liveMode = false
    m.playing = it
    m.playTitle = it.title
    m.osdLogo.uri = ""
    m.osdHelp.text = "OK pausa  ·  izquierda/derecha 10 s  ·  abajo audio y subtítulos  ·  rebobinar/adelantar 1 min  ·  Atrás salir"
    m.resumeAt = 0
    h = findHistory(histKey(it))
    if h <> invalid then
        if h.pos > 30 and (h.dur = 0 or h.pos < h.dur - 120) then m.resumeAt = h.pos
    end if
    m.cands = candidates(it)
    m.candIdx = 0
    m.lastSaved = 0
    startCandidate()
    if m.resumeAt > 0 then showToast("Continuando desde " + clock(m.resumeAt))
end sub

sub startCandidate()
    m.audioChecked = false
    c = m.cands[m.candIdx]
    content = CreateObject("roSGNode", "ContentNode")
    content.url = c.url
    content.streamFormat = c.fmt
    content.title = m.playTitle
    if m.liveMode then content.live = true
    if m.resumeAt > 0 then content.playStart = m.resumeAt
    m.home.visible = false
    m.seriesView.visible = false
    m.video.content = content
    m.video.visible = true
    ' the keys come to the scene: our own controls (the Video node's own UI is off)
    m.keys.setFocus(true)
    m.video.control = "play"
    m.osdTitle.text = m.playTitle
    showOsd()
    m.osdTimer.control = "start"
end sub

' The service may give movies as .ts, which Roku can't play directly: try the same title as HLS,
' then MP4 / MKV, before giving up.
function candidates(it as object) as object
    path = "movie"
    if it.kind = "episode" then path = "series"
    base = m.server + "/" + path + "/" + m.user + "/" + m.pass + "/" + it.streamId
    ext = LCase(it.ext)
    if ext = "" then ext = "mp4"
    list = []
    if ext = "mp4" or ext = "m4v" or ext = "mov" then
        list.push({ url: base + "." + ext, fmt: "mp4" })
    else if ext = "mkv" then
        list.push({ url: base + ".mkv", fmt: "mkv" })
    else if ext = "m3u8" then
        list.push({ url: base + ".m3u8", fmt: "hls" })
    end if
    for each alt in [{ e: "m3u8", f: "hls" }, { e: "ts", f: "ts" }, { e: "mp4", f: "mp4" }, { e: "mkv", f: "mkv" }]
        u = base + "." + alt.e
        seen = false
        for each c in list
            if c.url = u then seen = true
        end for
        if not seen then list.push({ url: u, fmt: alt.f })
    end for
    return list
end function

sub onVideoState()
    state = m.video.state
    if state = "error" and m.liveMode and m.liveRetry < 3 then
        ' the server allows one connection and may still count the one that just closed: the same
        ' address again after a moment, before trying the other forms of the address
        m.liveRetry = m.liveRetry + 1
        if m.liveFull then showToast("Reconectando...")
        scheduleReconnect(1.5 * m.liveRetry)
        return
    else if state = "error" then
        if m.video.position > 5 then m.resumeAt = m.video.position
        m.candIdx = m.candIdx + 1
        if m.candIdx < m.cands.Count() then
            if m.liveMode and m.liveFull then showToast("Reconectando (error: " + m.video.errorMsg + ")")
            if m.liveMode then startLiveCandidate() else startCandidate()
        else if m.liveMode then
            m.osdState.text = "Sin señal en esta opción. Pulsa OK para elegir otra."
            showOsd()
            showToast("Sin señal. Pulsa OK para probar otra opción.")
        else
            msg = m.video.errorMsg
            closeVideo(false)
            showToast("No se pudo reproducir este título. " + msg)
        end if
        return
    else if state = "finished" and m.liveMode then
        ' the server closed the stream (it does every so often): reopen it after a short pause,
        ' so the old connection is gone and the new one isn't refused
        if m.liveFull then showToast("Reconectando...")
        m.candIdx = 0
        m.liveRetry = 0
        scheduleReconnect(0.8)
        return
    else if state = "finished" then
        removeHistory(histKey(m.playing))
        closeVideo(false)
        return
    else if state = "buffering" or state = "paused" then
        showOsd()
    else if state = "playing" and m.liveMode and not m.prepStarted then
        m.liveRetry = 0
        m.prepStarted = true
        m.prepTimer.control = "start"
    else if state = "playing" and not m.liveMode and not m.audioChecked then
        m.audioChecked = true
        checkAudio()
    end if
    updateOsd()
end sub

sub onVideoPosition()
    if m.liveMode then return
    at = m.video.position
    if at - m.lastSaved >= 10 or m.lastSaved - at >= 10 then
        m.lastSaved = at
        saveHistory(at, m.video.duration)
    end if
end sub

' Each press moves a pending target (shown on the bar); the video jumps once, 0.8 s after the
' last press, so several presses don't make it load again and again.
sub seekBy(delta as integer)
    if m.video.duration <= 0 then return
    target = m.seekTarget
    if target < 0 then target = m.video.position
    target = target + delta
    if target < 0 then target = 0
    if target > m.video.duration - 5 then target = m.video.duration - 5
    m.seekTarget = target
    diff = Int(target - m.video.position)
    sign = "+"
    if diff < 0 then sign = "-"
    showToast(clock(target) + "   (" + sign + clock(Abs(diff)) + ")")
    m.seekTimer.control = "stop"
    m.seekTimer.control = "start"
    showOsd()
end sub

sub onSeekTimer()
    if m.holdDir <> 0 then
        ' still holding: wait for the release
        m.seekTimer.control = "start"
        return
    end if
    if m.seekTarget >= 0 and not m.liveMode then m.video.seek = m.seekTarget
    m.seekTarget = -1
end sub

' Holding an arrow: after half a second it keeps going, faster the longer it's held
' (10 s, then 30 s, 1 min and 2 min per step).
sub startHold(dir as integer)
    m.holdDir = dir
    m.holdTicks = 0
    m.holdTimer.control = "stop"
    m.holdTimer.control = "start"
end sub

sub stopHold()
    if m.holdDir = 0 then return
    m.holdDir = 0
    m.holdTimer.control = "stop"
    m.seekTimer.control = "stop"
    m.seekTimer.control = "start"
end sub

sub onHoldTimer()
    if m.holdDir = 0 or m.liveMode or not m.video.visible then
        m.holdTimer.control = "stop"
        return
    end if
    m.holdTicks = m.holdTicks + 1
    if m.holdTicks < 2 then return
    stepSize = 10
    if m.holdTicks > 10 then stepSize = 30
    if m.holdTicks > 20 then stepSize = 60
    if m.holdTicks > 32 then stepSize = 120
    seekBy(m.holdDir * stepSize)
end sub

sub togglePause()
    if m.video.state = "paused" then
        m.video.control = "resume"
    else if m.video.state = "playing" or m.video.state = "buffering" then
        m.video.control = "pause"
    end if
    showOsd()
end sub

sub showOsd()
    if m.liveMode and not m.liveFull then return
    m.osd.visible = true
    m.osdHideAt = m.clock.TotalSeconds() + 5
    updateOsd()
end sub

sub onOsdTick()
    if not m.video.visible then
        m.osdTimer.control = "stop"
        return
    end if
    ' never a small picture over an empty screen: TV without the guide is full screen
    if m.liveMode and not m.liveFull and not m.home.visible and not m.login.visible then goFull()
    ' a live channel stuck loading: reconnect it right here, without leaving the screen
    if m.liveMode and m.video.state = "buffering" then
        if m.stallSince = 0 then m.stallSince = m.clock.TotalSeconds()
        ' stuck loading: reconnect sooner (it waited 12 s, with "buffering" on screen)
        if m.clock.TotalSeconds() - m.stallSince >= 7 then
            m.stallSince = 0
            if m.liveFull then showToast("Reconectando...")
            m.video.control = "stop"
            m.candIdx = 0
            scheduleReconnect(0.8)
        end if
    else
        m.stallSince = 0
    end if
    updateOsd()
    if m.osd.visible and m.video.state = "playing" and m.clock.TotalSeconds() >= m.osdHideAt then m.osd.visible = false
end sub

sub updateOsd()
    if not m.osd.visible then return
    if m.liveMode then
        updateLiveOsd()
        return
    end if
    dur = m.video.duration
    st = m.video.state
    stateText = ""
    if st = "buffering" then stateText = "Cargando..."
    if st = "paused" then stateText = "En pausa"
    m.osdState.text = stateText
    at = m.video.position
    if m.seekTarget >= 0 then at = m.seekTarget
    m.osdTime.text = clock(at)
    if dur > 0 then
        m.osdLeft.text = "-" + clock(dur - at) + "  ·  " + clock(dur)
        m.osdBar.width = Int(1760 * at / dur)
    else
        m.osdLeft.text = ""
        m.osdBar.width = 0
    end if
end sub

sub closeVideo(save as boolean)
    m.holdDir = 0
    m.holdTimer.control = "stop"
    m.seekTimer.control = "stop"
    m.seekTarget = -1
    if save and m.playing <> invalid and m.video.position > 5 then
        saveHistory(m.video.position, m.video.duration)
        sendHistory()
    end if
    m.video.control = "stop"
    m.video.visible = false
    m.osd.visible = false
    m.osdTimer.control = "stop"
    m.playing = invalid
    if m.returnTo = "series" then
        m.seriesView.visible = true
        m.episodes.setFocus(true)
    else
        m.home.visible = true
        refreshSpecialCategory()
        m.grid.setFocus(true)
    end if
end sub

' ------------------------------------------------------------------ audio and subtitles

sub showPlayerOptions()
    if m.liveMode then
        showSignalMenu()
        return
    end if
    showMenu("Reproducción", ["Idioma del audio", "Subtítulos", "¿Sin sonido? Probar otra versión", "Cerrar"], ["audio", "subs", "otherVersion", "none"])
end sub

' Some titles carry their audio as AAC "LATM", which Roku can't decode: picture without sound.
' Warn, so it's clear it is the title (it plays fine on the phone, Android TV or Mac).
sub checkAudio()
    tracks = m.video.availableAudioTracks
    bad = (tracks = invalid or tracks.Count() = 0)
    if not bad then
        for each t in tracks
            fmt = ""
            if t.Format <> invalid then fmt = LCase(t.Format)
            if Instr(1, fmt, "latm") > 0 or Instr(1, fmt, "mp2") > 0 or Instr(1, fmt, "dts") > 0 or Instr(1, fmt, "opus") > 0 then bad = true
        end for
    end if
    if bad then warnAudio()
end sub

sub warnAudio()
    showLongToast("Si no hay sonido: este título trae un audio que el Roku no reproduce. Pulsa abajo → «Probar otra versión», o míralo en el móvil, la TV Android o el Mac.")
end sub

' the same title from the next address the service offers (.m3u8 / .ts / .mp4 / .mkv), same minute
sub tryOtherVersion()
    if m.cands = invalid or m.cands.Count() < 2 then
        warnAudio()
        return
    end if
    m.resumeAt = m.video.position
    m.candIdx = m.candIdx + 1
    if m.candIdx >= m.cands.Count() then
        m.candIdx = 0
        warnAudio()
    else
        showToast("Probando otra versión del título...")
    end if
    startCandidate()
end sub

sub showAudioMenu()
    tracks = m.video.availableAudioTracks
    if tracks = invalid or tracks.Count() = 0 then
        showToast("Este título tiene un solo audio.")
        restoreFocus()
        return
    end if
    labels = []
    actions = []
    for each t in tracks
        name = langName(t.Language)
        if t.Name <> invalid and t.Name <> "" and t.Name <> t.Language then name = name + " (" + t.Name + ")"
        if t.Track = m.video.currentAudioTrack then name = "> " + name
        labels.push(name)
        actions.push("a:" + t.Track)
    end for
    showMenu("Idioma del audio", labels, actions)
end sub

sub showSubtitleMenu()
    tracks = m.video.availableSubtitleTracks
    labels = ["Sin subtítulos"]
    actions = ["s:off"]
    if tracks <> invalid then
        for each t in tracks
            name = langName(t.Language)
            if t.Description <> invalid and t.Description <> "" then name = name + " (" + t.Description + ")"
            if m.video.globalCaptionMode = "On" and t.TrackName = m.video.subtitleTrack then name = "> " + name
            labels.push(name)
            actions.push("s:" + t.TrackName)
        end for
    end if
    if labels.Count() = 1 then
        showToast("Este título no trae subtítulos.")
        restoreFocus()
        return
    end if
    showMenu("Subtítulos", labels, actions)
end sub

function langName(code as dynamic) as string
    if code = invalid or code = "" then return "Pista"
    c = LCase(code)
    names = { spa: "Español", es: "Español", eng: "Inglés", en: "Inglés", por: "Portugués", pt: "Portugués", fra: "Francés", fre: "Francés", fr: "Francés", ita: "Italiano", it: "Italiano", deu: "Alemán", ger: "Alemán", de: "Alemán", jpn: "Japonés", ja: "Japonés", kor: "Coreano", ko: "Coreano", und: "Sin especificar" }
    if names.DoesExist(c) then return names[c]
    return code
end function

' ------------------------------------------------------------------ "Continuar viendo" and "Ver más tarde" (kept on the Roku)

function histKey(it as object) as string
    if it.kind = "episode" then return "e" + it.streamId
    return "m" + it.streamId
end function

function loadList(name as string) as object
    raw = readReg(name)
    if raw = "" then return []
    h = ParseJson(raw)
    if type(h) <> "roArray" then return []
    return h
end function

function loadHistory() as object
    return loadList("history")
end function

function findHistory(key as string) as dynamic
    for each h in loadHistory()
        if h.k = key then return h
    end for
    return invalid
end function

function historyFor(mode as string) as object
    out = []
    for each h in loadHistory()
        if (mode = "series" and h.kind = "episode") or (mode <> "series" and h.kind = "movie") then out.push(h)
    end for
    return out
end function

sub saveHistory(at as float, dur as float)
    it = m.playing
    if it = invalid or at < 5 then return
    key = histKey(it)
    now& = CreateObject("roDateTime").AsSeconds()
    entry = { k: key, kind: it.kind, id: it.streamId, ext: it.ext, t: it.title, p: it.poster, s: it.seriesId, pos: Int(at), dur: Int(dur), u: now& * 1000 }
    if it.sn <> invalid then entry.sn = it.sn
    if it.en <> invalid then entry.en = it.en
    list = [entry]
    for each h in loadHistory()
        if h.k <> key and list.Count() < 25 then list.push(h)
    end for
    writeReg("history", FormatJson(list))
    ' to the account (the phone and Mac continue from here), at most once a minute while playing
    secs = CreateObject("roDateTime").AsSeconds()
    if m.lastHistPush = invalid or secs - m.lastHistPush >= 60 then sendHistory()
end sub

sub sendHistory()
    if m.cloudKey = "" then return
    m.lastHistPush = CreateObject("roDateTime").AsSeconds()
    t = CreateObject("roSGNode", "ApiTask")
    t.kind = "pushhist"
    t.param = m.cloudKey
    t.extra = FormatJson(loadHistory())
    m.tasks["pushhist"] = t
    t.control = "RUN"
end sub

' what the phone or Mac watched: newest position per title wins
sub mergeHistory(remote as object)
    if type(remote) <> "roArray" or remote.Count() = 0 then return
    byKey = {}
    order = []
    for each h in loadHistory()
        if h.u = invalid then h.u = 0
        byKey[h.k] = h
        order.push(h.k)
    end for
    changed = false
    for each r in remote
        old = byKey[r.k]
        if old = invalid then
            byKey[r.k] = r
            order.push(r.k)
            changed = true
        else if r.u > old.u and (r.pos <> old.pos or r.t <> old.t) then
            if old.sn <> invalid and r.sn = invalid then r.sn = old.sn
            if old.en <> invalid and r.en = invalid then r.en = old.en
            if r.sn = invalid and old.t <> invalid then r.t = old.t
            byKey[r.k] = r
            changed = true
        end if
    end for
    if not changed then return
    list = []
    for each k in order
        list.push(byKey[k])
    end for
    ' newest first, like the Roku keeps it
    list.SortBy("u", "r")
    while list.Count() > 25
        list.pop()
    end while
    writeReg("history", FormatJson(list))
    refreshSpecialCategory()
end sub

sub removeHistory(key as string)
    list = []
    for each h in loadHistory()
        if h.k <> key then list.push(h)
    end for
    writeReg("history", FormatJson(list))
end sub

' one entry per series: the most advanced episode (season, then episode number) you started
function continueList() as object
    out = []
    index = {}
    for each h in historyFor(m.mode)
        if h.kind <> "episode" or h.s = invalid or h.s = "" then
            out.push(h)
        else if not index.DoesExist(h.s) then
            index[h.s] = out.Count()
            out.push(h)
        else
            i = index[h.s]
            if episodeOrder(h) > episodeOrder(out[i]) then out[i] = h
        end if
    end for
    return out
end function

function episodeOrder(h as object) as integer
    if h.sn <> invalid and h.en <> invalid then return h.sn * 10000 + h.en
    ' older entries: read it from the title ("Serie · Temporada 1 · 2. Nombre")
    rx = CreateObject("roRegex", "Temporada (\d+) · (\d+)\.", "")
    mt = rx.Match(h.t)
    if mt.Count() > 2 then return Int(Val(mt[1])) * 10000 + Int(Val(mt[2]))
    return -1
end function

function continueContent() as object
    root = CreateObject("roSGNode", "ContentNode")
    for each h in continueList()
        n = root.createChild("ContentNode")
        n.addFields({ kind: h.kind, streamId: h.id, ext: h.ext, seriesId: h.s, histKey: h.k })
        n.title = h.t
        label = h.t
        if h.pos > 0 then label = clock(h.pos) + " · " + h.t
        n.shortDescriptionLine1 = label
        n.hdPosterUrl = h.p
        n.sdPosterUrl = h.p
    end for
    return root
end function

' later: movies and whole series
function laterKey(kind as string, id as string) as string
    return kind + ":" + id
end function

function inLater(kind as string, id as string) as boolean
    key = laterKey(kind, id)
    for each l in loadList("later")
        if laterKey(l.kind, l.id) = key then return true
    end for
    return false
end function

function laterFor(mode as string) as object
    out = []
    for each l in loadList("later")
        if (mode = "series" and l.kind = "series") or (mode <> "series" and l.kind = "movie") then out.push(l)
    end for
    return out
end function

sub toggleLater(kind as string, id as string, ext as string, title as string, poster as string)
    key = laterKey(kind, id)
    list = []
    found = false
    for each l in loadList("later")
        if laterKey(l.kind, l.id) = key then found = true else list.push(l)
    end for
    if found then
        showToast("Quitado de Ver más tarde")
    else
        list.Unshift({ kind: kind, id: id, ext: ext, t: title, p: poster })
        while list.Count() > 40
            list.Pop()
        end while
        showToast("Agregado a Ver más tarde")
    end if
    writeReg("later", FormatJson(list))
    refreshSpecialCategory()
end sub

function laterContent() as object
    root = CreateObject("roSGNode", "ContentNode")
    for each l in laterFor(m.mode)
        n = root.createChild("ContentNode")
        if l.kind = "series" then
            n.addFields({ kind: "series", streamId: "", ext: "", seriesId: l.id })
        else
            n.addFields({ kind: "movie", streamId: l.id, ext: l.ext, seriesId: "" })
        end if
        n.title = l.t
        n.shortDescriptionLine1 = l.t
        n.hdPosterUrl = l.p
        n.sdPosterUrl = l.p
    end for
    return root
end function

' ------------------------------------------------------------------ options (* key)

sub showOptions()
    labels = []
    actions = []
    if m.home.visible and m.grid.hasFocus() then
        item = focusedGridItem()
        if item <> invalid then
            id = item.streamId
            kind = "movie"
            if item.kind = "series" then
                id = item.seriesId
                kind = "series"
            end if
            if item.kind <> "episode" then
                if inLater(kind, id) then labels.push("Quitar de Ver más tarde") else labels.push("Agregar a Ver más tarde")
                actions.push("later")
            end if
            if m.currentCat = "__continue" then
                labels.push("Quitar de Continuar viendo")
                actions.push("forget")
            end if
        end if
    else if m.seriesView.visible then
        if inLater("series", m.seriesId) then labels.push("Quitar serie de Ver más tarde") else labels.push("Agregar serie a Ver más tarde")
        actions.push("laterSeries")
    end if
    if m.mode = "series" then labels.push("Ver Películas") else labels.push("Ver Series")
    actions.push("switch")
    if m.cloudKey = "" then
        labels.push("Vincular con tu cuenta de Google")
        actions.push("link")
    else
        labels.push("Actualizar mis canales")
        actions.push("reload")
        labels.push("Desvincular de la cuenta de Google")
        actions.push("unlink")
    end if
    labels.push("Cambiar servidor o usuario")
    actions.push("account")
    labels.push("Cancelar")
    actions.push("none")
    showMenu("TVOD", labels, actions)
end sub

sub showMenu(title as string, labels as object, actions as object)
    dlg = CreateObject("roSGNode", "StandardMessageDialog")
    if dlg = invalid then dlg = CreateObject("roSGNode", "Dialog")
    dlg.title = title
    dlg.buttons = labels
    dlg.observeField("buttonSelected", "onMenuButton")
    m.menuDlg = dlg
    m.menuActions = actions
    m.top.dialog = dlg
end sub

sub onMenuButton()
    dlg = m.menuDlg
    if dlg = invalid then return
    action = m.menuActions[dlg.buttonSelected]
    dlg.close = true
    m.menuDlg = invalid
    if action = invalid then action = "none"
    if action = "later" then
        item = focusedGridItem()
        if item <> invalid then
            if item.kind = "series" then
                toggleLater("series", item.seriesId, "", item.title, item.hdPosterUrl)
            else
                toggleLater("movie", item.streamId, item.ext, item.title, item.hdPosterUrl)
            end if
        end if
    else if action = "laterSeries" then
        toggleLater("series", m.seriesId, "", m.seriesName, m.seriesCover)
    else if action = "forget" then
        item = focusedGridItem()
        if item <> invalid then
            removeHistory(item.histKey)
            refreshSpecialCategory()
        end if
    else if action = "switch" then
        if m.mode = "series" then switchMode("movies") else switchMode("series")
        return
    else if action = "account" then
        showLogin("")
        return
    else if action = "link" then
        startLink()
        return
    else if action = "unlink" then
        unlink()
        return
    else if action = "reload" then
        reloadChannels()
        return
    else if action = "audio" then
        showAudioMenu()
        return
    else if action = "otherVersion" then
        tryOtherVersion()
        return
    else if action = "subs" then
        showSubtitleMenu()
        return
    else if Left(action, 2) = "o:" then
        ch = m.channelsNode.getChild(m.liveIndex)
        setAlt(ch.title, Val(Mid(action, 3)))
        playChannel(m.liveIndex, true)
        return
    else if action = "subsLive" then
        showSubtitleMenu()
        return
    else if Left(action, 2) = "a:" then
        m.video.audioTrack = Mid(action, 3)
    else if action = "s:off" then
        m.video.globalCaptionMode = "Off"
    else if Left(action, 2) = "s:" then
        m.video.subtitleTrack = Mid(action, 3)
        m.video.globalCaptionMode = "On"
    end if
    restoreFocus()
end sub

sub restoreFocus()
    if m.sideOpen then
        m.sideList.setFocus(true)
    else if m.video.visible and (m.liveFull or not m.liveMode) then
        m.keys.setFocus(true)
    else if m.home.visible and m.mode = "live" and not m.tabsFocused then
        m.guideList.setFocus(true)
    else if m.seriesView.visible then
        m.episodes.setFocus(true)
    else if m.home.visible then
        if m.tabsFocused then
            m.keys.setFocus(true)
        else if m.grid.content <> invalid and m.grid.content.getChildCount() > 0 then
            m.grid.setFocus(true)
        else
            m.cats.setFocus(true)
        end if
    else if m.login.visible then
        m.loginList.setFocus(true)
    end if
end sub

' ------------------------------------------------------------------ keys

function onKeyEvent(key as string, press as boolean) as boolean
    if not press then
        if (key = "left" or key = "right" or key = "rewind" or key = "fastforward") and m.holdDir <> 0 then stopHold()
        return false
    end if
    if m.sideOpen then
        if key = "back" or key = "right" or key = "left" then closeSide()
        return true
    end if
    if m.liveMode and m.liveFull then
        if key = "back" then
            backToGuide()
        else if key = "down" or key = "channeldown" then
            zap(1)
        else if key = "up" or key = "channelup" then
            zap(-1)
        else if key = "left" then
            openSide()
        else if key = "options" or key = "OK" then
            ' while video plays the Roku keeps * for its own menu: OK opens the signal options
            ' (but not the OK that just picked a channel in a list)
            if key = "options" or m.clock.TotalMilliseconds() - m.pickedAt > 400 then showPlayerOptions()
        else
            showOsd()
        end if
        return true
    end if
    if m.video.visible and not m.liveMode then
        ' the remote repeats a held arrow: the hold already handles it
        if m.holdDir <> 0 and (key = "left" or key = "right" or key = "rewind" or key = "fastforward") then return true
        if key = "back" then
            closeVideo(true)
        else if key = "OK" or key = "play" then
            togglePause()
        else if key = "replay" then
            seekBy(-10)
        else if key = "left" then
            seekBy(-10)
            startHold(-1)
        else if key = "right" then
            seekBy(10)
            startHold(1)
        else if key = "rewind" then
            seekBy(-60)
            startHold(-3)
        else if key = "fastforward" then
            seekBy(60)
            startHold(3)
        else if key = "options" or key = "down" or key = "up" then
            showPlayerOptions()
        else
            showOsd()
        end if
        return true
    end if
    if key = "options" then
        showOptions()
        return true
    end if
    if m.home.visible then
        if m.tabsFocused then
            ' left/right only move the cursor; OK opens that section
            if key = "left" then
                moveTabCursor(-1)
            else if key = "right" then
                moveTabCursor(1)
            else if key = "OK" then
                switchMode(m.tabCursor)
            else if key = "down" then
                focusTabs(false)
            else if key = "back" then
                return false
            end if
            return true
        end if
        if key = "up" and (m.grid.hasFocus() or (m.cats.hasFocus() and m.cats.itemFocused <= 0) or (m.guideList.hasFocus() and m.guideList.itemFocused <= 0)) then
            focusTabs(true)
            return true
        else if key = "back" and m.mode = "live" then
            focusTabs(true)
            showToast("Atrás otra vez para salir de la app")
            return true
        else if key = "right" and m.cats.hasFocus() then
            if m.grid.content <> invalid and m.grid.content.getChildCount() > 0 then m.grid.setFocus(true)
            return true
        else if (key = "left" or key = "back") and m.grid.hasFocus() then
            m.cats.setFocus(true)
            return true
        else if key = "back" then
            focusTabs(true)
            showToast("Atrás otra vez para salir de la app")
            return true
        end if
    else if m.seriesView.visible then
        if key = "right" and m.seasons.hasFocus() then
            m.episodes.setFocus(true)
            return true
        else if key = "left" and m.episodes.hasFocus() then
            m.seasons.setFocus(true)
            return true
        else if key = "back" then
            m.seriesView.visible = false
            m.home.visible = true
            refreshSpecialCategory()
            m.grid.setFocus(true)
            return true
        end if
    else if m.login.visible then
        if key = "back" and m.server <> "" and readReg("pass") <> "" then
            showHome()
            return true
        end if
    end if
    return false
end function

' ------------------------------------------------------------------ helpers

sub runTask(kind as string, param as string, callback as string)
    t = CreateObject("roSGNode", "ApiTask")
    t.server = m.server
    t.user = m.user
    t.pass = m.pass
    t.kind = kind
    t.param = param
    t.observeField("result", callback)
    t.observeField("error", callback)
    m.tasks[kind] = t
    t.control = "RUN"
end sub

sub showToast(text as string)
    m.toast.text = text
    m.toast.visible = true
    m.toastBg.visible = true
    m.toastTimer.control = "stop"
    m.toastTimer.control = "start"
end sub

sub showLongToast(text as string)
    m.toastBg.height = 160
    m.toast.height = 160
    m.toastTimer.duration = 9
    showToast(text)
end sub

sub hideToast()
    m.toastBg.height = 80
    m.toast.height = 80
    m.toastTimer.duration = 3
    m.toast.visible = false
    m.toastBg.visible = false
end sub

function clock(secs as dynamic) as string
    s = Int(secs)
    if s < 0 then s = 0
    h = Int(s / 3600)
    mi = Int((s Mod 3600) / 60)
    se = s Mod 60
    mm = mi.ToStr()
    if mi < 10 then mm = "0" + mm
    ss = se.ToStr()
    if se < 10 then ss = "0" + ss
    if h > 0 then return h.ToStr() + ":" + mm + ":" + ss
    return mm + ":" + ss
end function

function readReg(key as string) as string
    if m.reg.Exists(key) then return m.reg.Read(key)
    return ""
end function

sub writeReg(key as string, value as string)
    m.reg.Write(key, value)
    m.reg.Flush()
end sub
