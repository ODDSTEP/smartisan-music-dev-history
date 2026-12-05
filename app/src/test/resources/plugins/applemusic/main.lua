-- Apple Music gateway for Lazer's isolated Lua plugin runtime.
--
-- Recovered from the Android Music 7.0.3 build (1626) and verified against
-- amp-api.music.apple.com. Layout:
--
--   main.lua           operation table, error mapping, media rules
--   am/config.lua      fixed wire constants (hosts, UA, limits)
--   am/store.lua       persisted session cookie
--   am/transport.lua   developer-token acquisition, headers, error mapping
--   am/models.lua      amp-api resource -> client model
--   am/account.lua     cookie sign-in, session, storefront
--   am/catalog.lua     search, albums, artists, playlists, charts
--   am/library.lua     the listener's library and ratings
--   am/playback.lua    the DRM-free preview stream
--   am/lyrics.lua      TTML -> timed lines, with an excerpt fallback
--   am/home.lua        the home shelves
--
-- The embedded interpreter is a Lua 5.3 subset whose string library is backed
-- by Dart regular expressions: `string.match` returns the whole match (no
-- captures) and `%d`/`%s` classes do not exist. Everything below therefore
-- extracts text with `string.find(.., true)` plus `string.sub`.
local account = require("am.account")
local catalog = require("am.catalog")
local config = require("am.config")
local home = require("am.home")
local library = require("am.library")
local lyrics = require("am.lyrics")
local models = require("am.models")
local playback = require("am.playback")
local store = require("am.store")
local transport = require("am.transport")

-- Only operations that actually work are declared. Playback exists but is
-- limited to Apple's 90 second preview, so no lossless or high-bitrate claim
-- is made anywhere.
local CAPABILITIES = {
  "search", "browseAlbums", "playlists", "favorites", "lyrics",
  "recommendations", "charts", "homeFeed", "savedAlbums",
}

local MEDIA = {
  {
    host = "*.mzstatic.com",
    headers = { ["Referer"] = "https://music.apple.com/" },
  },
}

local function describe()
  return {
    media = MEDIA,
    providers = {
      {
        id = "applemusic",
        name = "Apple Music",
        auth = { "cookie" },
        loginHint = "在浏览器登录 music.apple.com 后，复制 apple.com 域的 Cookie 粘贴到这里。",
        cookieHint = "需要包含 media-user-token 字段的 apple.com Cookie（登录 music.apple.com 后从开发者工具复制）。",
        capabilities = CAPABILITIES,
      },
    },
  }
end

-- The host hands out composite ids (`applemusic:song:1441133277`) in every
-- model it builds; the service only knows the tail.
local function remote_id(value)
  local text = models.text(value)
  if text == "" then return "" end
  local last = nil
  local at = 1
  while true do
    local found = string.find(text, ":", at, true)
    if found == nil then break end
    last = found
    at = found + 1
  end
  if last ~= nil then text = string.sub(text, last + 1) end
  return text
end

-- ---------------------------------------------------------------------------
-- Settings
-- ---------------------------------------------------------------------------

local settings = { storefront = config.default_storefront }

local function register_settings()
  local ok, value = pcall(host.add_setting, {
    id = "storefront",
    type = "select",
    title = "商店地区",
    subtitle = "未登录时读取哪个地区的曲库。登录后自动跟随账号所属地区。",
    default = config.default_storefront,
    options = {
      { value = "us", label = "美国 (us)" },
      { value = "cn", label = "中国大陆 (cn)" },
      { value = "jp", label = "日本 (jp)" },
      { value = "hk", label = "香港 (hk)" },
      { value = "tw", label = "台湾 (tw)" },
      { value = "gb", label = "英国 (gb)" },
      { value = "de", label = "德国 (de)" },
      { value = "fr", label = "法国 (fr)" },
    },
  })
  if ok and type(value) == "string" and string.len(value) == 2 then
    settings.storefront = string.lower(value)
  end
  transport.set_storefront(settings.storefront)
  transport.set_language("en-US")
end

pcall(register_settings)

local function settings_changed(args)
  if type(args) ~= "table" then return false end
  if args.id ~= "storefront" then return false end
  local value = models.text(args.value)
  if string.len(value) == 2 then
    settings.storefront = string.lower(value)
    transport.set_storefront(settings.storefront)
  end
  return true
end

-- Restores the pasted session into the transport before the first request.
local function restore_session()
  local token = store.user_token()
  transport.set_user_token(token)
end

pcall(restore_session)

-- ---------------------------------------------------------------------------
-- Operations
-- ---------------------------------------------------------------------------

local operations = {
  describe = describe,
  session = function() return account.session() end,
  settingChanged = function(args) return settings_changed(args) end,
  setting_changed = function(args) return settings_changed(args) end,

  loginCookie = function(args) return account.login_cookie(args.cookie) end,
  logout = function() return account.logout() end,

  search = function(args)
    return catalog.search(args.query, args.limit, args.offset, args.kind)
  end,
  searchAll = function(args)
    return catalog.search_all(args.query, args.limit, args.offset)
  end,
  suggestions = function(args) return catalog.suggestions(args.query) end,

  song = function(args) return catalog.song(remote_id(args.id)) end,
  songs = function(args)
    local raw = models.list(args.ids)
    local ids = {}
    for index = 1, #raw do ids[index] = remote_id(raw[index]) end
    return catalog.songs(ids)
  end,

  album = function(args) return catalog.album(remote_id(args.id), args.limit, args.offset) end,
  albums = function(args) return library.albums(args.limit, args.offset) end,
  savedAlbums = function(args) return library.albums(args.limit, args.offset) end,
  albumSongs = function(args)
    return catalog.album_tracks(remote_id(args.id), args.limit, args.offset)
  end,

  artist = function(args) return catalog.artist(remote_id(args.id), args.limit, args.offset) end,
  artistSongs = function(args)
    return catalog.artist_songs(remote_id(args.id), args.limit, args.offset)
  end,
  artistAlbums = function(args)
    return catalog.artist_albums(remote_id(args.id), args.limit, args.offset)
  end,

  playlists = function(args) return library.playlists(args.limit, args.offset) end,
  playlist = function(args) return catalog.playlist(remote_id(args.id)) end,
  playlistSongs = function(args)
    local id = remote_id(args.id)
    -- Catalogue playlists (`pl.…`) and library playlists (`p.…`) live behind
    -- different endpoints; the id prefix decides which.
    if string.sub(id, 1, 3) == "pl." then
      return catalog.playlist_songs(id, args.limit, args.offset)
    end
    return library.playlist_songs(id, args.limit, args.offset)
  end,
  createPlaylist = function(args) return library.create_playlist(args.name, args.songs) end,
  addToPlaylist = function(args) return library.add_to_playlist(remote_id(args.playlist), args.songs) end,

  favorites = function(args) return library.favorites(args.limit, args.offset) end,
  setFavorite = function(args) return library.set_favorite(remote_id(args.id), args.favorite) end,
  isFavorite = function(args) return library.is_favorite(remote_id(args.id)) end,

  stream = function(args) return playback.stream(remote_id(args.id), args.quality) end,
  playbackAssets = function(args) return playback.assets(remote_id(args.id)) end,
  lyrics = function(args) return lyrics.lyrics(remote_id(args.id)) end,

  charts = function(args) return catalog.charts(args.limit) end,
  chartSongs = function(args) return catalog.chart_songs(args.kind, args.limit, args.offset) end,
  genres = function() return catalog.genres() end,

  homeFeed = function() return home.home_feed() end,
  recommendations = function(args) return home.recommendations(args.limit) end,
  recent = function(args) return library.recent(args.limit, args.offset) end,
}

local function dispatch(operation, args)
  local handler = operations[operation]
  if handler == nil then
    error("unsupported operation: " .. tostring(operation), 0)
  end
  if type(args) ~= "table" then args = {} end
  return handler(args)
end

local function number_after(message, marker)
  local start = string.find(message, marker, 1, true)
  if start == nil then return nil end
  local index = start + string.len(marker)
  local negative = false
  if string.sub(message, index, index) == "-" then
    negative = true
    index = index + 1
  end
  local digits = index
  while index <= string.len(message) do
    local byte = string.byte(message, index)
    if byte == nil or byte < 48 or byte > 57 then break end
    index = index + 1
  end
  if index == digits then return nil end
  local value = tonumber(string.sub(message, digits, index - 1))
  if value == nil then return nil end
  if negative then value = -value end
  return value
end

-- The host only ever receives a status pair: never the upstream body, a
-- signed URL, a cookie or a request identifier.
local function failure(message)
  local reason = tostring(message)
  local code = number_after(reason, "Gateway code ")
  local status = number_after(reason, "HTTP ")
  if status == 429 then
    return { error = { code = nil, httpStatus = 429, reason = "Rate limited" } }
  end
  if code == 40 then
    return { error = { code = 40, httpStatus = 401, reason = "Request failed" } }
  end
  if code == 70 then
    return { error = { code = 70, httpStatus = 404, reason = "Request failed" } }
  end
  return { error = { code = code, httpStatus = status, reason = "Request failed" } }
end

return {
  call = function(operation, args)
    local ok, value = pcall(dispatch, operation, args)
    if ok then return value end
    return failure(value)
  end,
}
