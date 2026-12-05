local transport = require("ytm.core.transport")
local constants = require("ytm.core.constants")
local store = require("ytm.core.store")
local nav = require("ytm.core.navigation")
local search_parser = require("ytm.parsers.search")
local browse_parser = require("ytm.parsers.browse")

local catalog_service = {}

-- 内存搜索缓存 (LRU / FIFO 限制 100 条)，消除榜单重复查询与二次匹配延迟
local search_cache = {}
local search_cache_keys = {}
local MAX_SEARCH_CACHE = 100

local function get_cached_search(key)
  return search_cache[key]
end

local function set_cached_search(key, val)
  if not search_cache[key] then
    table.insert(search_cache_keys, key)
    if #search_cache_keys > MAX_SEARCH_CACHE then
      local oldest = table.remove(search_cache_keys, 1)
      search_cache[oldest] = nil
    end
  end
  search_cache[key] = val
end

--- 综合搜索业务
function catalog_service.search(args)
  local query = ""
  local requested_limit = 20
  if type(args) == "string" then
    query = args
  elseif type(args) == "table" then
    query = args.query or args.keyword or ""
    if args.limit then
      requested_limit = tonumber(args.limit) or 20
    end
  end

  query = nav.trim_str(query)
  if string.len(query) == 0 then
    return { songs = {}, albums = {}, artists = {}, playlists = {} }
  end

  local cache_key = query .. "::" .. tostring(requested_limit)
  local cached = get_cached_search(cache_key)
  if cached then
    return cached
  end

  transport.ensure_visitor_data()

  local payload = {
    query = query
  }

  local data = transport.post_music("search", payload, constants.CLIENT_WEB_REMIX)
  local results = search_parser.parse_search_results(data, query)

  -- 若单曲不足且未满足请求量，发起歌曲过滤搜索作为补充。
  -- 关键优化：
  -- 1. 当 requested_limit <= 8 时 (如 Lazer 榜单自动匹配批量并发场景)，若已搜到至少 1 首歌，严禁发起二次 HTTP 请求，防止超时；
  -- 2. 普通搜索场景（requested_limit > 8），只要返回的单曲数未达 requested_limit（例如请求 20 仅搜出 7 首综合歌曲），
  --    使用标准单曲过滤 params（EgWKAQIIAWoMEA4QChADEAQQCRAF）扩充歌曲，过滤非音乐分集并去重。
  local need_secondary_search = false
  if requested_limit <= 8 then
    need_secondary_search = (#results.songs == 0)
  else
    need_secondary_search = (#results.songs < requested_limit)
  end

  if need_secondary_search then
    local payload_songs = {
      query = query,
      params = "EgWKAQIIAWoMEA4QChADEAQQCRAF"
    }
    local data_songs = transport.post_music("search", payload_songs, constants.CLIENT_WEB_REMIX)
    if data_songs then
      local song_items = {}
      nav.find_music_items(data_songs, song_items)
      local seen_songs = {}
      for _, s in ipairs(results.songs) do
        seen_songs[s.id] = true
      end
      local max_songs_cap = math.max(requested_limit, 30)
      for _, it in ipairs(song_items) do
        local s = search_parser.parse_song_item(it, query, seen_songs)
        if s then
          table.insert(results.songs, s)
          if #results.songs >= max_songs_cap then
            break
          end
        end
      end
    end
  end

  set_cached_search(cache_key, results)
  return results
end

--- 单曲详情业务
function catalog_service.song(id)
  local vid = tostring(id or "")
  if string.len(vid) == 0 then
    error("Invalid song id", 0)
  end

  transport.ensure_visitor_data()

  local payload = {
    videoId = vid,
    playbackContext = {
      contentPlaybackContext = {
        html5Preference = "HTML5_PREF_WANTS"
      }
    }
  }

  local res = transport.post_youtube("player?prettyPrint=false", payload, constants.CLIENT_VISIONOS)
  return browse_parser.parse_song_details(res, vid)
end

--- 规范化 InnerTube browseId (防止专辑 MPREb_ 与歌手 UC 被错误追加 VL 前缀)
local function normalize_browse_id(raw_id)
  local id = tostring(raw_id or "")
  id = string.match(id, "([a-zA-Z0-9_-]+)$") or id
  -- 官方专辑 MPREb_ 或歌手频道 UC，严禁追加 VL 前缀
  if string.sub(id, 1, 6) == "MPREb_" or string.sub(id, 1, 2) == "UC" then
    return id
  end
  -- 已有标准歌单前缀，直接返回
  if string.sub(id, 1, 2) == "VL" or string.sub(id, 1, 2) == "PL" or string.sub(id, 1, 4) == "RDCL" then
    return id
  end
  -- 纯歌单短 ID，补全 VL
  return "VL" .. id
end

--- 歌单详情业务 (对齐 Lazer MusicPlaylist 契约)
function catalog_service.playlist(playlist_id)
  local pid = tostring(playlist_id or "")
  if string.len(pid) == 0 then return nil end

  -- 特殊处理：Lazer 内建喜欢歌单标识，重定向至 favorites
  local is_fav = (pid == "__lazer_favorites__" or pid == "favorites" or pid == "VLLM" or pid == "LM"
                  or string.find(pid, "favorites", 1, true) or string.find(pid, "喜欢", 1, true))
  if is_fav then
    local favs = catalog_service.favorites({ limit = 100, offset = 0 })
    local total = (favs and #favs > 0 and #favs) or cached_favs_total_count or 100
    local cover = (favs and favs[1] and favs[1].coverUrl) or cached_favs_cover or "https://www.gstatic.com/youtube/media/ytm/images/pbg/liked-songs-delhi-576.png"
    return {
      id = pid,
      name = (store.get("user_name") or "YouTube") .. "喜欢的音乐",
      description = "在 YouTube Music 标记为喜欢的曲目",
      coverUrl = cover,
      songCount = total,
      isFavorites = true,
      owner = store.get("user_name") or "YouTube Music"
    }
  end

  local b_id = normalize_browse_id(pid)

  transport.ensure_visitor_data()
  local ok, data = pcall(transport.post_music, "browse", { browseId = b_id }, constants.CLIENT_WEB_REMIX)
  if not ok or not data then
    return {
      id = pid,
      name = "Playlist",
      description = "",
      coverUrl = "",
      songCount = 0,
      owner = "YouTube Music"
    }
  end

  local pl = browse_parser.parse_playlist_header(data, pid)

  -- 若歌单无独立大图，自动继承首曲高清封面，详情页唱片质感立现
  if pl and (not pl.coverUrl or pl.coverUrl == "") then
    local songs = browse_parser.parse_playlist_songs(data)
    if songs and #songs > 0 and songs[1].coverUrl and string.len(songs[1].coverUrl) > 0 then
      pl.coverUrl = songs[1].coverUrl
    end
  end

  return pl
end

--- 歌单歌曲分页业务 (对齐 Lazer List<MusicSong> 契约)
function catalog_service.playlist_songs(playlist_id, limit, offset)
  local pid = playlist_id
  local take = limit
  local skip = offset
  if type(playlist_id) == "table" then
    pid = playlist_id.id or playlist_id.playlistId or ""
    take = playlist_id.limit or limit
    skip = playlist_id.offset or offset
  end
  pid = tostring(pid or "")
  if string.len(pid) == 0 then return {} end

  -- 特殊处理：Lazer 内建喜欢歌单标识，重定向至 favorites 业务
  local is_fav = (pid == "__lazer_favorites__" or pid == "favorites" or pid == "VLLM" or pid == "LM"
                  or string.find(pid, "favorites", 1, true) or string.find(pid, "喜欢", 1, true))
  if is_fav then
    return catalog_service.favorites({ limit = take, offset = skip })
  end

  local b_id = normalize_browse_id(pid)

  transport.ensure_visitor_data()
  local ok, data = pcall(transport.post_music, "browse", { browseId = b_id }, constants.CLIENT_WEB_REMIX)
  if not ok or not data then return {} end

  local songs = browse_parser.parse_playlist_songs(data)
  local take = tonumber(limit) or 50
  local skip = tonumber(offset) or 0

  local paged = {}
  for i = skip + 1, math.min(#songs, skip + take) do
    table.insert(paged, songs[i])
  end

  return paged
end

--- 获取宿主安全毫秒时间戳 (坚决不访问全局 os.*)
local function get_now_ms()
  if host and type(host.now) == "function" then
    local ok, t = pcall(host.now)
    if ok and tonumber(t) then return tonumber(t) end
  end
  if type(os) == "table" and type(os.time) == "function" then
    local ok, s = pcall(os.time)
    if ok and tonumber(s) then return tonumber(s) * 1000 end
  end
  return 0
end

local cached_favs = nil
local cached_favs_time = 0
local cached_favs_token = nil
local cached_favs_total_count = nil
local cached_favs_cover = nil

--- 专辑详情业务
function catalog_service.album(album_id)
  local aid = tostring(album_id or "")
  if string.len(aid) == 0 then return nil end

  local b_id = normalize_browse_id(aid)

  transport.ensure_visitor_data()
  local ok, data = pcall(transport.post_music, "browse", { browseId = b_id }, constants.CLIENT_WEB_REMIX)
  if not ok or not data then return nil end

  local header = browse_parser.parse_playlist_header(data, aid)
  local songs = browse_parser.parse_playlist_songs(data)
  return {
    id = aid,
    title = header and header.name or "Album",
    name = header and header.name or "Album",
    coverUrl = header and header.coverUrl or (songs[1] and songs[1].coverUrl or ""),
    artists = { { id = "yt_artist_unk", name = header and header.owner or "YouTube Music" } },
    songCount = songs and #songs or 0,
    description = header and header.description or ""
  }
end

--- 专辑歌曲列表业务
function catalog_service.album_songs(album_id, limit, offset)
  return catalog_service.playlist_songs(album_id, limit, offset)
end

--- 歌手详情业务
function catalog_service.artist(artist_id)
  local aid = tostring(artist_id or "")
  if string.len(aid) == 0 then return nil end

  local b_id = normalize_browse_id(aid)

  -- 若传入的是虚拟 ID (如历史生成的 yt_artist_<vid>)，通过 player 反查真实 channelId
  if string.sub(b_id, 1, 10) == "yt_artist_" then
    local vid = string.sub(b_id, 11)
    if string.len(vid) == 11 then
      local p_ok, p_res = pcall(transport.post_youtube, "player?prettyPrint=false", { videoId = vid }, constants.CLIENT_VISIONOS)
      if p_ok and p_res and p_res.videoDetails and p_res.videoDetails.channelId then
        b_id = p_res.videoDetails.channelId
      end
    end
  end

  transport.ensure_visitor_data()
  local ok, data = pcall(transport.post_music, "browse", { browseId = b_id }, constants.CLIENT_WEB_REMIX)
  if not ok or not data then return nil end

  return browse_parser.parse_artist(data, aid)
end

--- 歌手热门歌曲列表业务
function catalog_service.artist_songs(artist_id, limit, offset)
  local aid = tostring(artist_id or "")
  if string.len(aid) == 0 then return {} end

  local b_id = normalize_browse_id(aid)

  -- 若传入的是虚拟 ID (如历史生成的 yt_artist_<vid>)，通过 player 反查真实 channelId
  if string.sub(b_id, 1, 10) == "yt_artist_" then
    local vid = string.sub(b_id, 11)
    if string.len(vid) == 11 then
      local p_ok, p_res = pcall(transport.post_youtube, "player?prettyPrint=false", { videoId = vid }, constants.CLIENT_VISIONOS)
      if p_ok and p_res and p_res.videoDetails and p_res.videoDetails.channelId then
        b_id = p_res.videoDetails.channelId
      end
    end
  end

  transport.ensure_visitor_data()
  local ok, data = pcall(transport.post_music, "browse", { browseId = b_id }, constants.CLIENT_WEB_REMIX)
  if not ok or not data then return {} end

  -- 深度提取：检查歌手主页是否有热门歌曲全部列表端点 (如 VLOLAK... 或 params)
  local more_browse_id = browse_parser.extract_artist_more_songs_id(data)
  local songs = {}
  if more_browse_id and string.len(more_browse_id) > 0 then
    local m_ok, m_data = pcall(transport.post_music, "browse", { browseId = more_browse_id }, constants.CLIENT_WEB_REMIX)
    if m_ok and m_data then
      songs = browse_parser.parse_playlist_songs(m_data)
    end
  end

  -- 若未能通过专属播放列表解析到，回退解析主页预览曲目 (5 首或 Carousel)
  if not songs or #songs == 0 then
    songs = browse_parser.parse_artist_songs(data, aid)
  end
  local take = tonumber(limit) or 50
  local skip = tonumber(offset) or 0

  local paged = {}
  for i = skip + 1, math.min(#songs, skip + take) do
    table.insert(paged, songs[i])
  end

  return paged
end

--- URL 安全编码回退
local function safe_url_encode(s)
  if host and type(host.url_encode) == "function" then
    return host.url_encode(s)
  end
  return string.gsub(tostring(s or ""), "[^%w%-_%.~]", function(c)
    return string.format("%%%02X", string.byte(c))
  end)
end

--- 我喜欢的音乐 (VLLM)
function catalog_service.favorites(args)
  if not store.is_authenticated() then
    return {}
  end

  local limit = 100
  local offset = 0
  if type(args) == "table" then
    limit = tonumber(args.limit) or 100
    offset = tonumber(args.offset) or 0
  end

  local now = get_now_ms()
  -- 极速并发防抖：仅拦截 3 秒内的重复突发并发（如 UI 启动时多个组件同时发起请求）
  -- 超过 3 秒的用户手动刷新或切页直接向 YouTube 重新拉取最新数据
  local is_burst = cached_favs and #cached_favs > 0 and (now - cached_favs_time <= 3000)

  if (not is_burst and offset == 0) or not cached_favs or #cached_favs == 0 then
    local cookie = store.get_cookie()
    local access_token = store.get_access_token()
    local is_pure_oauth = (not cookie or string.len(cookie) == 0) and (access_token and string.len(access_token) > 0)

    local payload = {
      browseId = "VLLM"
    }

    local ok, data = false, nil
    if is_pure_oauth then
      -- OAuth 扫码模式: 直接走 TV 端点，规避 Google 对 Web Remix + OAuth Bearer 报 400 限制
      ok, data = pcall(transport.post_youtube, "browse?alt=json", payload, constants.CLIENT_TVHTML5)
    else
      -- Cookie 导入模式: 优先 Web 端点，失败则降级到 TV 端点
      ok, data = pcall(transport.post_music, "browse", payload, constants.CLIENT_WEB_REMIX)
      if not ok or not data then
        ok, data = pcall(transport.post_youtube, "browse?alt=json", payload, constants.CLIENT_TVHTML5)
      end
    end

    if ok and data then
      local songs, next_token, total_count = browse_parser.parse_favorites(data)
      if songs and #songs > 0 then
        cached_favs_time = now
        if total_count and total_count > 0 then
          cached_favs_total_count = total_count
        end
        if songs[1] and songs[1].coverUrl and string.len(songs[1].coverUrl) > 0 then
          cached_favs_cover = songs[1].coverUrl
        end

        cached_favs = songs
        cached_favs_token = next_token
        cached_favs_total_count = math.max(#songs, cached_favs_total_count or 0)
      end
    end
  end

  cached_favs = cached_favs or {}

  -- 若请求的 offset 达到了当前缓存末尾，且存在后续 continuation 令牌，执行增量续拉
  if offset >= #cached_favs and cached_favs_token and string.len(cached_favs_token) > 0 then
    local cookie = store.get_cookie()
    local access_token = store.get_access_token()
    local is_pure_oauth = (not cookie or string.len(cookie) == 0) and (access_token and string.len(access_token) > 0)

    local c_payload = { continuation = cached_favs_token }
    local c_ok, c_data = false, nil
    if is_pure_oauth then
      c_ok, c_data = pcall(transport.post_youtube, "browse?alt=json", c_payload, constants.CLIENT_TVHTML5)
    else
      c_ok, c_data = pcall(transport.post_music, "browse", c_payload, constants.CLIENT_WEB_REMIX)
      if not c_ok or not c_data then
        c_ok, c_data = pcall(transport.post_youtube, "browse?alt=json", c_payload, constants.CLIENT_TVHTML5)
      end
    end
    if c_ok and c_data then
      local seen = {}
      for _, s in ipairs(cached_favs) do seen[s.id] = true end
      local more_songs, new_token = browse_parser.parse_continuation_songs(c_data, seen)
      if more_songs and #more_songs > 0 then
        for _, s in ipairs(more_songs) do
          table.insert(cached_favs, s)
        end
      end
      cached_favs_token = new_token
      cached_favs_total_count = math.max(#cached_favs, cached_favs_total_count or 0)
    else
      cached_favs_token = nil
    end
  end

  local paged = {}
  for i = offset + 1, math.min(#cached_favs, offset + limit) do
    table.insert(paged, cached_favs[i])
  end

  return paged
end

--- 收藏/取消收藏单曲 (setFavorite)
function catalog_service.set_favorite(args)
  if not store.is_authenticated() then
    return false
  end

  local vid = ""
  local favorite = true
  if type(args) == "table" then
    vid = tostring(args.id or args.songId or "")
    if args.favorite ~= nil then
      favorite = (args.favorite == true or args.favorite == "true" or args.favorite == 1)
    end
  end

  if string.len(vid) == 0 then
    return false
  end

  local endpoint = favorite and "like/like" or "like/removelike"
  local payload = {
    target = {
      videoId = vid
    }
  }

  local ok, res = pcall(transport.post_music, endpoint, payload, constants.CLIENT_WEB_REMIX)

  -- 立即联动更新内存中的收藏列表缓存
  if cached_favs then
    if favorite then
      local exists = false
      for _, s in ipairs(cached_favs) do
        if s.id == vid then
          exists = true
          break
        end
      end
      if not exists then
        local s_info = catalog_service.song(vid)
        if s_info then
          s_info.starred = true
          table.insert(cached_favs, 1, s_info)
        else
          table.insert(cached_favs, 1, {
            id = vid,
            title = "Liked Song",
            artists = { { id = "yt_artist_unk", name = "YouTube Music" } },
            durationMs = 0,
            coverUrl = "",
            starred = true
          })
        end
      end
    else
      for i, s in ipairs(cached_favs) do
        if s.id == vid then
          table.remove(cached_favs, i)
          break
        end
      end
    end
  end

  return ok and res ~= nil
end

--- 用户歌单列表 (提供个人“我喜欢的音乐”入口，准确呈现真实总曲目数与最新首曲封面)
function catalog_service.playlists(args)
  if not store.is_authenticated() then return {} end

  -- 若尚未拉取过喜欢列表元数据，执行一次静默快速同步获取真实曲目总数与封面
  if not cached_favs or #cached_favs == 0 then
    catalog_service.favorites({ limit = 100, offset = 0 })
  end

  local user_name = store.get("user_name") or ""
  local user_id = store.get("user_id") or "YouTube Music"
  local total = (cached_favs and #cached_favs > 0 and #cached_favs) or cached_favs_total_count or 100
  local cover = (cached_favs and cached_favs[1] and cached_favs[1].coverUrl) or cached_favs_cover or "https://www.gstatic.com/youtube/media/ytm/images/pbg/liked-songs-delhi-576.png"

  local fav_pl = {
    id = "VLLM",
    name = (string.len(user_name) > 0 and user_name or "YouTube") .. "喜欢的音乐",
    description = "Liked Songs on YouTube Music",
    coverUrl = cover,
    songCount = total,
    writable = true,
    isFavorites = true,
    owner = user_id
  }

  return { fav_pl }
end

return catalog_service
