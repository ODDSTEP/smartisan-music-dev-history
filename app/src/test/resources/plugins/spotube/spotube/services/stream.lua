local constants = require("spotube.core.constants")
local http = require("spotube.core.http")
local matcher = require("spotube.matcher.matcher")
local store = require("spotube.core.store")
local cache = require("spotube.core.cache")
local spotify = require("spotube.services.spotify")

local stream_service = {}

--- 宿主毫秒时间戳 (沙箱内禁用 os.time/os.clock，只允许 host.now)
local function now_ms()
  if host and type(host.now) == "function" then
    local ok, ms = pcall(host.now)
    if ok and type(ms) == "number" and ms > 0 then return ms end
  end
  return 0
end

--- 单次 stream 调用的软耗时上限：宿主预算 40s，超过后主动放弃后续请求，避免插件被重启
local STREAM_SOFT_BUDGET_MS = 25000

--- 纯字符串切分 "MM:SS" / "HH:MM:SS"
--- 必须避开 gmatch：宿主 lua_dardo_plus 的实现有缺陷，会抛 RangeError
local function split_time_parts(t)
  local parts = {}
  local start = 1
  while true do
    local p = string.find(t, ":", start, true)
    local piece
    if p then
      piece = string.sub(t, start, p - 1)
      start = p + 1
    else
      piece = string.sub(t, start)
    end
    table.insert(parts, tonumber(piece) or 0)
    if not p then break end
  end
  return parts
end

--- 本地化版本词过滤 (避免把翻唱/伴奏/Remix 当成原曲兜底)
local function has_suspicious_version(title)
  local t = string.lower(tostring(title or ""))
  for _, word in ipairs({ "cover", "remix", "instrumental", "karaoke", "8-bit", "reaction", "mashup" }) do
    if string.find(t, word, 1, true) then return true end
  end
  return false
end

--- 本地化标题兜底：Spotify 中文名 vs YouTube 日/英译名 (如《挪德卡莱》/ナド・クライ)
local function is_translated_title_match(track_info, candidate)
  if not candidate or not candidate.id then return false end
  if has_suspicious_version(candidate.title) then return false end
  if not matcher.artist_matches(track_info.artist, candidate.uploader, candidate.title) then return false end
  local target = tonumber(track_info.durationMs) or 0
  local dur = tonumber(candidate.durationMs) or 0
  if target <= 45000 or dur <= 0 then return false end
  return math.abs(dur - target) <= 8000
end

--- 获取 YouTube 访客标识
local function ensure_visitor_data()
  local cached = store.get("yt_visitor_data")
  if cached and string.len(cached) > 0 then
    return cached
  end

  local url = constants.HOST_MUSIC .. "/youtubei/v1/search"
  local payload = {
    context = {
      client = constants.CLIENT_WEB_REMIX
    },
    query = "music"
  }
  local headers = {
    ["Content-Type"] = "application/json",
    ["User-Agent"] = constants.CLIENT_WEB_REMIX.userAgent,
    ["Origin"] = constants.HOST_MUSIC,
    ["Referer"] = constants.HOST_MUSIC .. "/"
  }

  local res = http.post(url, payload, headers)
  if res and type(res) == "table" and res.responseContext then
    local visitor = res.responseContext.visitorData
    if visitor then
      store.set("yt_visitor_data", visitor)
      return visitor
    end
  end
  return nil
end

--- 解析 YouTube Music 单条 musicResponsiveListItemRenderer (真实 videoId + 标题/艺人/时长)
local function parse_music_item(it)
  if type(it) ~= "table" then return nil end

  local vid = nil
  if type(it.playlistItemData) == "table" then
    vid = it.playlistItemData.videoId
  end
  if not vid then
    local ov = it.overlay and it.overlay.musicItemThumbnailOverlayRenderer
    local play = ov and ov.content and ov.content.musicPlayButtonRenderer
    local ep = play and play.playNavigationEndpoint
    vid = ep and ep.watchEndpoint and ep.watchEndpoint.videoId
  end
  if not vid or type(vid) ~= "string" then return nil end

  local runs = {}
  if type(it.flexColumns) == "table" then
    for _, col in ipairs(it.flexColumns) do
      local rr = col and col.musicResponsiveListItemFlexColumnRenderer
      local text = rr and rr.text
      if text and type(text.runs) == "table" then
        for _, run in ipairs(text.runs) do
          if run and run.text then table.insert(runs, run.text) end
        end
      end
    end
  end

  local title = runs[1] or ""
  if title == "" then return nil end

  local uploader = ""
  local durationMs = 0
  for i = 2, #runs do
    local t = runs[i]
    local colon = string.find(t, ":", 1, true)
    if colon and string.len(t) <= 8 then
      local parts = split_time_parts(t)
      if #parts == 2 then
        durationMs = (parts[1] * 60 + parts[2]) * 1000
      elseif #parts == 3 then
        durationMs = (parts[1] * 3600 + parts[2] * 60 + parts[3]) * 1000
      end
    elseif uploader == "" and t ~= "•" and t ~= "&" and t ~= "and" and t ~= title then
      uploader = t
    end
  end

  return { id = vid, title = title, uploader = uploader, durationMs = durationMs }
end

--- 在 YouTube Music 检索候选音轨列表
--- 关键：只按已知路径解析，并用有界兜底扫描，绝不整树递归 (宿主单次调用仅 25 万 Lua 指令预算)
local function search_candidates(query_text)
  if not query_text or query_text == "" then return {} end

  local visitor = ensure_visitor_data()
  local client_ctx = {}
  for k, v in pairs(constants.CLIENT_WEB_REMIX) do
    if k ~= "userAgent" then client_ctx[k] = v end
  end
  if visitor then client_ctx.visitorData = visitor end

  local payload = {
    context = { client = client_ctx },
    query = query_text,
    params = "EgWKAQIIAWoQEAMQBBAJEAoQCxAEEAUQEQ==" -- 过滤仅音频/单曲
  }

  local url = constants.HOST_MUSIC .. "/youtubei/v1/search"
  local headers = {
    ["Content-Type"] = "application/json",
    ["User-Agent"] = constants.CLIENT_WEB_REMIX.userAgent,
    ["Origin"] = constants.HOST_MUSIC,
    ["Referer"] = constants.HOST_MUSIC .. "/"
  }

  local res = http.post(url, payload, headers)
  local candidates = {}
  if type(res) ~= "table" then return candidates end

  local seen_ids = {}
  local function add(item)
    local c = parse_music_item(item)
    if c and not seen_ids[c.id] then
      seen_ids[c.id] = true
      table.insert(candidates, c)
    end
  end

  -- 1. 已知路径：contents.tabbedSearchResultsRenderer.tabs[].tabRenderer.content.sectionListRenderer.contents[].musicShelfRenderer.contents[]
  local tabs = res.contents and res.contents.tabbedSearchResultsRenderer and res.contents.tabbedSearchResultsRenderer.tabs
  if type(tabs) == "table" then
    for _, tab in ipairs(tabs) do
      local content = tab and tab.tabRenderer and tab.tabRenderer.content
      local sections = content and content.sectionListRenderer and content.sectionListRenderer.contents
      if type(sections) == "table" then
        for _, sec in ipairs(sections) do
          local shelf = sec and sec.musicShelfRenderer
          local items = shelf and shelf.contents
          if type(items) == "table" then
            for _, it in ipairs(items) do
              add(it and it.musicResponsiveListItemRenderer)
              if #candidates >= 8 then return candidates end
            end
          end
        end
      end
    end
  end
  if #candidates > 0 then return candidates end

  -- 2. 结构变化时的有界兜底扫描 (最多 1500 个节点，杜绝指令预算耗尽)
  local visited = 0
  local function scan(node, depth)
    if visited >= 1500 or #candidates >= 8 or depth > 14 then return end
    if type(node) ~= "table" then return end
    visited = visited + 1
    add(node.musicResponsiveListItemRenderer)
    for _, v in pairs(node) do
      if type(v) == "table" then
        scan(v, depth + 1)
        if visited >= 1500 or #candidates >= 8 then return end
      end
    end
  end
  scan(res, 0)
  return candidates
end

--- 解析 YouTube Web videoRenderer 节点
local function parse_video_renderer(v)
  if type(v) ~= "table" or type(v.videoId) ~= "string" then return nil end
  local title = ""
  if v.title and v.title.runs and v.title.runs[1] then title = v.title.runs[1].text or "" end
  if title == "" then return nil end
  local uploader = ""
  if v.ownerText and v.ownerText.runs and v.ownerText.runs[1] then uploader = v.ownerText.runs[1].text or "" end
  local dur_str = ""
  if v.lengthText then dur_str = v.lengthText.simpleText or "" end
  local durationMs = 0
  if string.find(dur_str, ":", 1, true) then
    local parts = split_time_parts(dur_str)
    if #parts == 2 then
      durationMs = (parts[1] * 60 + parts[2]) * 1000
    elseif #parts == 3 then
      durationMs = (parts[1] * 3600 + parts[2] * 60 + parts[3]) * 1000
    end
  end
  return { id = v.videoId, title = title, uploader = uploader, durationMs = durationMs }
end

--- 通过 YouTube Web 全局搜索候选音轨 (已知路径解析 + 有界兜底，覆盖敏感词/长单曲/特殊发行)
local function search_youtube_web(query_text)
  if not query_text or query_text == "" then return {} end

  local payload = {
    context = {
      client = {
        clientName = "WEB",
        clientVersion = "2.20231204.01.00",
        hl = "en",
        gl = "US"
      }
    },
    query = query_text
  }

  local url = constants.HOST_YOUTUBE .. "/youtubei/v1/search"
  local headers = {
    ["Content-Type"] = "application/json",
    ["User-Agent"] = constants.USER_AGENT_DESKTOP,
    ["Origin"] = constants.HOST_YOUTUBE,
    ["Referer"] = constants.HOST_YOUTUBE .. "/"
  }

  local res = http.post(url, payload, headers)
  local candidates = {}
  if type(res) ~= "table" then return candidates end

  local seen_ids = {}
  local function add(v)
    local c = parse_video_renderer(v)
    if c and not seen_ids[c.id] then
      seen_ids[c.id] = true
      table.insert(candidates, c)
    end
  end

  -- 1. 已知路径：contents.twoColumnSearchResultsRenderer.primaryContents.sectionListRenderer.contents[].itemSectionRenderer.contents[].videoRenderer
  local pc = res.contents and res.contents.twoColumnSearchResultsRenderer and res.contents.twoColumnSearchResultsRenderer.primaryContents
  local sections = pc and pc.sectionListRenderer and pc.sectionListRenderer.contents
  if type(sections) == "table" then
    for _, sec in ipairs(sections) do
      local items = sec and sec.itemSectionRenderer and sec.itemSectionRenderer.contents
      if type(items) == "table" then
        for _, it in ipairs(items) do
          add(it and it.videoRenderer)
          if #candidates >= 8 then return candidates end
        end
      end
    end
  end
  if #candidates > 0 then return candidates end

  -- 2. 有界兜底扫描 (最多 1500 个节点)
  local visited = 0
  local function scan(node, depth)
    if visited >= 1500 or #candidates >= 8 or depth > 14 then return end
    if type(node) ~= "table" then return end
    visited = visited + 1
    add(node.videoRenderer)
    for _, v in pairs(node) do
      if type(v) == "table" then
        scan(v, depth + 1)
        if visited >= 1500 or #candidates >= 8 then return end
      end
    end
  end
  scan(res, 0)
  return candidates
end

--- 通过 VisionOS 协议提取 YouTube 原生免加密直链
local function extract_player_stream(video_id)
  local visitor = ensure_visitor_data()
  local client_ctx = {}
  for k, v in pairs(constants.CLIENT_VISIONOS) do
    if k ~= "userAgent" then client_ctx[k] = v end
  end
  if visitor and string.len(visitor) > 0 then
    client_ctx.visitorData = visitor
  end

  local url = constants.HOST_YOUTUBE .. "/youtubei/v1/player?prettyPrint=false"
  local payload = {
    context = {
      client = client_ctx
    },
    videoId = video_id,
    playbackContext = {
      contentPlaybackContext = {
        html5Preference = "HTML5_PREF_WANTS",
        signatureTimestamp = 20760
      }
    },
    contentCheckOk = true,
    racyCheckOk = true
  }

  local headers = {
    ["Content-Type"] = "application/json",
    ["User-Agent"] = constants.CLIENT_VISIONOS.userAgent,
    ["X-Goog-Api-Format-Version"] = "2",
    ["Origin"] = constants.HOST_YOUTUBE,
    ["X-Origin"] = constants.HOST_YOUTUBE,
    ["Referer"] = constants.HOST_YOUTUBE .. "/",
    ["X-YouTube-Client-Name"] = "101",
    ["X-YouTube-Client-Version"] = "1.02"
  }
  if visitor and string.len(visitor) > 0 then
    headers["X-Goog-Visitor-Id"] = visitor
  end

  local res = http.post(url, payload, headers)
  if res and type(res) == "table" then
    -- 1. 显式检测 YouTube 内容审查与登录限制（如 Russian Roulette 等敏感词歌曲）
    local p_status = res.playabilityStatus and res.playabilityStatus.status
    if p_status == "LOGIN_REQUIRED" then
      return nil, "该曲目受 YouTube 年龄与内容安全限制 (LOGIN_REQUIRED)，暂无法直接播放"
    elseif p_status == "UNPLAYABLE" then
      return nil, (res.playabilityStatus and res.playabilityStatus.reason) or "视频不可播放"
    end

    -- 2. 解析直链流
    if res.streamingData and res.streamingData.adaptiveFormats then
      local itag_map = {}
      local webm_list = {}
      local m4a_list = {}

      for _, fmt in ipairs(res.streamingData.adaptiveFormats) do
        local mime = fmt.mimeType or ""
        if string.find(mime, "audio/") and fmt.url and string.len(fmt.url) > 0 then
          local itag = tonumber(fmt.itag)
          if itag then itag_map[itag] = fmt end
          if string.find(mime, "webm") or string.find(mime, "opus") then
            table.insert(webm_list, fmt)
          else
            table.insert(m4a_list, fmt)
          end
        end
      end

      local chosen = itag_map[251] or itag_map[140] or itag_map[250] or itag_map[249] or itag_map[139] or webm_list[1] or m4a_list[1]

      if chosen and chosen.url then
        local mime = chosen.mimeType or "audio/webm; codecs=\"opus\""
        local suffix = (string.find(mime, "opus") or string.find(mime, "webm")) and "webm" or "m4a"
        return {
          url = chosen.url,
          bitRate = chosen.bitrate or 128000,
          suffix = suffix,
          contentType = mime,
          size = tonumber(chosen.contentLength) or 0,
          transcoded = false,
          headers = {
            ["User-Agent"] = constants.CLIENT_VISIONOS.userAgent,
            ["Origin"] = constants.HOST_YOUTUBE,
            ["Referer"] = constants.HOST_YOUTUBE .. "/",
            ["Range"] = "bytes=0-",
            ["Accept"] = "*/*",
            ["Accept-Encoding"] = "identity",
            ["Connection"] = "keep-alive"
          }
        }
      end
    end
  end

  -- 快速失败保护：杜绝漫长重试导致触发 Lazer 10 秒硬超时而杀死插件
  return nil, "无法获取可播放的音频直链"
end

--- 核心流调度方法：给定 Spotify 歌曲信息或 ID，结合双层缓存与 VideoID 记忆秒级返回直链流
function stream_service.resolve_stream(args)
  if not args then return nil, "Missing stream arguments" end

  local started_at = now_ms()
  local function elapsed_ms()
    local n = now_ms()
    if started_at <= 0 or n <= 0 or n < started_at then return 0 end
    return n - started_at
  end

  local track_id = ""
  local title = ""
  local artist = ""
  local durationMs = 0

  if type(args) == "string" then
    track_id = args
  elseif type(args) == "table" then
    track_id = args.id or args.songId or ""
    title = args.title or args.name or ""
    artist = args.artist or (args.artists and args.artists[1] and args.artists[1].name) or ""
    durationMs = tonumber(args.durationMs) or 0
  end

  local clean_id = store.clean_id(track_id)
  local cache_key = clean_id ~= "" and clean_id or (title .. "-" .. artist)

  local dbg = { id = clean_id, title = title, artist = artist, steps = {} }
  local function step(name, data)
    table.insert(dbg.steps, { step = name, ms = elapsed_ms(), data = data })
  end
  local function finish(res, err)
    dbg.title = title
    dbg.artist = artist
    dbg.total_ms = elapsed_ms()
    dbg.ok = (type(res) == "table" and res.url ~= nil)
    dbg.error = err
    if type(res) == "table" then
      dbg.stream = { suffix = res.suffix, bitRate = res.bitRate }
    end
    pcall(store.set, "debug_stream_latest", dbg)
    if clean_id and clean_id ~= "" then
      pcall(store.set, "debug_stream:" .. clean_id, dbg)
    end
    if not dbg.ok then
      pcall(host.log, "info", "[spotube stream] " .. tostring(clean_id), { error = err, total_ms = dbg.total_ms })
    end
    return res, err
  end

  -- 1. [L1/L2 双层缓存] 优先检查 2 小时有效期的直接流缓存 (切歌 0 延迟秒开)
  local cached_stream, cached_vid, cache_tier = cache.get_stream(cache_key)
  if cached_stream and cached_stream.url then
    step("cache_hit", {})
    return finish(cached_stream)
  end

  -- 2. 尝试从本地歌曲元数据缓存补全 title/artist/封面
  local track_detail = nil
  local cached_meta = store.get_track_meta(clean_id) or store.get_track_meta(track_id)
  if cached_meta then
    title = title ~= "" and title or (cached_meta.title or cached_meta.name or title)
    artist = artist ~= "" and artist or (cached_meta.artist or (cached_meta.artists and cached_meta.artists[1] and cached_meta.artists[1].name) or artist)
    durationMs = durationMs ~= 0 and durationMs or (cached_meta.durationMs or durationMs)
    track_detail = cached_meta
  end

  -- 3. 元数据缺失时向 Spotify 反查补全 (仅在必要时触发网络，避免额外耗时)
  if (title == "" or artist == "") and clean_id ~= "" and not track_detail then
    track_detail = spotify.get_track_detail(clean_id)
    if track_detail then
      if title == "" then title = track_detail.title or "" end
      if artist == "" then artist = track_detail.artist or "" end
      if durationMs == 0 then durationMs = track_detail.durationMs or 0 end
    end
  end
  step("meta", { title = title, artist = artist, from_detail = track_detail ~= nil, ms_total = elapsed_ms() })

  -- 4. [L3 永久记忆] 检查是否有此前已完成匹配验证的 YouTube Video ID
  local remembered_vid = cache.get_matched_vid(cache_key)
  if remembered_vid and string.len(remembered_vid) > 3 then
    local direct_stream, direct_err = extract_player_stream(remembered_vid)
    if direct_stream and direct_stream.url then
      step("remembered_vid", { vid = remembered_vid })
      if track_detail and track_detail.coverUrl then
        direct_stream.cover = track_detail.coverUrl
        direct_stream.coverUrl = track_detail.coverUrl
      end
      -- 存入 2 小时双层缓存并返回
      cache.set_stream(cache_key, direct_stream, remembered_vid, 7200)
      return finish(direct_stream)
    else
      step("remembered_vid_failed", { vid = remembered_vid, err = direct_err })
      -- 若已失效的 VideoID 提取失败，清除记忆并重新搜索
      cache.set_matched_vid(cache_key, nil)
    end
  end

  -- 5. 构造搜索关键词并进行候选匹配 (首次播放全新曲目)
  local query = title
  if artist and string.len(artist) > 0 and not string.find(query, artist, 1, true) then
    query = query .. " " .. artist
  end

  if query == "" then
    return finish(nil, "无法确定曲目标题与艺术家")
  end

  local track_info = {
    id = clean_id,
    title = title,
    artist = artist,
    durationMs = durationMs
  }

  local best_cand = nil
  local best_score = 0
  local web_candidates = nil

  -- 优先通道 1: YouTube Music 纯音频单曲检索
  local yt_music_candidates = search_candidates(query)
  if yt_music_candidates and #yt_music_candidates > 0 then
    best_cand, best_score = matcher.find_best_match(track_info, yt_music_candidates)
  end
  step("yt_music_search", {
    count = (yt_music_candidates and #yt_music_candidates) or 0,
    best_id = best_cand and best_cand.id,
    best_score = best_score
  })

  -- 本地化标题兜底：中文 Spotify 标题 vs 日/英 YouTube 标题
  local translated_fallback = false
  if (not best_cand or best_score < 0.45) and yt_music_candidates and #yt_music_candidates > 0 then
    local top = yt_music_candidates[1]
    if is_translated_title_match(track_info, top) then
      best_cand = top
      best_score = 0.5
      translated_fallback = true
      step("translated_title_fallback", {
        id = top.id,
        title = top.title,
        uploader = top.uploader,
        durationMs = top.durationMs
      })
    end
  end

  -- 备用通道 2: YouTube Web 全局视频检索 (当未匹配到或得分不理想时触发)
  if not translated_fallback and (not best_cand or best_score < 0.55) and elapsed_ms() < STREAM_SOFT_BUDGET_MS then
    web_candidates = search_youtube_web(query)
    if web_candidates and #web_candidates > 0 then
      local web_cand, web_score = matcher.find_best_match(track_info, web_candidates)
      if web_cand and web_score > best_score then
        best_cand = web_cand
        best_score = web_score
      end
    end
    step("web_search", {
      count = (web_candidates and #web_candidates) or 0,
      best_id = best_cand and best_cand.id,
      best_score = best_score
    })
  end

  -- 备用通道 3: 官方音频/歌词视频查询 (解决普通查询排名不佳、同名他歌抢占的问题)
  if not translated_fallback and (not best_cand or best_score < 0.75) and elapsed_ms() < STREAM_SOFT_BUDGET_MS then
    local official = search_youtube_web(query .. " official audio")
    step("official_search", { count = (official and #official) or 0 })
    if official and #official > 0 then
      web_candidates = web_candidates or {}
      local seen_ids = {}
      for _, c in ipairs(web_candidates) do seen_ids[c.id] = true end
      for _, c in ipairs(official) do
        if not seen_ids[c.id] then
          table.insert(web_candidates, c)
          seen_ids[c.id] = true
        end
      end
      local off_best, off_score = matcher.find_best_match(track_info, web_candidates)
      if off_best and off_score > best_score then
        best_cand = off_best
        best_score = off_score
      end
      step("official_pick", { best_id = best_cand and best_cand.id, best_score = best_score })
    end
  end

  if not best_cand or not best_cand.id then
    return finish(nil, "未能高精度匹配到有效音轨: " .. query)
  end
  step("choose", {
    id = best_cand.id,
    title = best_cand.title,
    uploader = best_cand.uploader,
    score = best_score
  })

  -- 6. 提取音频裸流 (优先尝试最优候选，若受限则极速降级尝试次优候选，最多重试 2 次)
  local stream_res, err = extract_player_stream(best_cand.id)
  step("player", { id = best_cand.id, ok = stream_res ~= nil, err = err })

  if not stream_res and elapsed_ms() < STREAM_SOFT_BUDGET_MS then
    if not web_candidates then
      web_candidates = search_youtube_web(query)
    end
    if web_candidates and #web_candidates > 0 then
      local retries = 0
      for _, alt in ipairs(web_candidates) do
        if retries >= 2 or elapsed_ms() >= STREAM_SOFT_BUDGET_MS then break end
        if alt.id ~= best_cand.id then
          local alt_score = matcher.score(track_info, alt)
          if alt_score >= 0.45 then
            local alt_stream, alt_err = extract_player_stream(alt.id)
            step("player_retry", { id = alt.id, ok = alt_stream ~= nil, err = alt_err })
            if alt_stream and alt_stream.url then
              stream_res = alt_stream
              best_cand = alt
              break
            end
            retries = retries + 1
          end
        end
      end
    end
  end

  if not stream_res then
    return finish(nil, err or "提取音频直链失败")
  end

  if track_detail and track_detail.coverUrl then
    stream_res.cover = track_detail.coverUrl
    stream_res.coverUrl = track_detail.coverUrl
  elseif best_cand and best_cand.cover then
    stream_res.cover = best_cand.cover
    stream_res.coverUrl = best_cand.cover
  end

  -- 7. 写入 L1 内存 + L2 本地持久化 (TTL 2小时) 并持久化记住 VideoID
  cache.set_stream(cache_key, stream_res, best_cand.id, 7200)
  return finish(stream_res)
end

return stream_service
