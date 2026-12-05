-- Client model mapping for amp-api resources.
--
-- Every helper tolerates a missing or differently shaped field: the catalogue
-- answers the same entity with different amounts of detail depending on the
-- `include`/`extend` the caller asked for, and a stale `next` page can arrive
-- with an empty `data` array.
local M = {}

function M.text(value)
  if value == nil then return "" end
  local kind = type(value)
  if kind == "string" then return value end
  if kind == "number" then
    if math.floor(value) == value then return tostring(math.floor(value)) end
    return tostring(value)
  end
  if kind == "boolean" then
    if value then return "true" end
    return "false"
  end
  return ""
end

function M.number(value, fallback)
  local result = fallback
  if result == nil then result = 0 end
  local kind = type(value)
  if kind == "number" then return math.floor(value) end
  if kind ~= "string" then return result end
  local parsed = tonumber(value)
  if parsed == nil then return result end
  return math.floor(parsed)
end

function M.list(value)
  if type(value) == "table" then return value end
  return {}
end

function M.field(value, ...)
  if type(value) ~= "table" then return nil end
  local count = select("#", ...)
  for index = 1, count do
    local key = select(index, ...)
    local item = value[key]
    if item ~= nil then return item end
  end
  return nil
end

-- Byte-boundary trim. The runtime backs `string` with Dart regular
-- expressions, so `gsub("^%s+")` silently does nothing here.
function M.trim(value)
  local source = M.text(value)
  local first = 1
  local last = string.len(source)
  while first <= last and string.byte(source, first) <= 32 do first = first + 1 end
  while last >= first and string.byte(source, last) <= 32 do last = last - 1 end
  return string.sub(source, first, last)
end

function M.lower(value)
  return string.lower(M.text(value))
end

-- The client only plays https, and amp-api hands out some artwork over
-- protocol-relative or plain http URLs.
function M.https(value)
  if type(value) ~= "string" then return nil end
  local url = M.trim(value)
  if url == "" then return nil end
  if string.sub(url, 1, 2) == "//" then return "https:" .. url end
  if string.sub(url, 1, 7) == "http://" then return "https://" .. string.sub(url, 8) end
  return url
end

-- Artwork arrives as a `{w}x{h}bb.jpg` template. The host fills the template
-- in through the `media` rule in `describe`, so the template is passed through
-- untouched; only the schemes the client refuses are rewritten.
function M.artwork(value)
  if type(value) == "table" then
    local url = M.https(value.url)
    if url == nil then return nil end
    return string.gsub(url, "{w}", "640")
  end
  return M.https(value)
end

-- A stable cover size is baked in because the host's resize rule expects a
-- concrete rendition parameter; `{w}`/`{h}` placeholders are replaced here so
-- every surface asks the CDN for the same file.
function M.cover(value, size)
  if type(value) ~= "table" then return nil end
  local url = M.https(value.url)
  if url == nil then return nil end
  local pixels = M.number(size, 640)
  local text = tostring(pixels)
  local replaced = url
  local marker = string.find(replaced, "{w}", 1, true)
  while marker ~= nil do
    replaced = string.sub(replaced, 1, marker - 1) .. text .. string.sub(replaced, marker + 3)
    marker = string.find(replaced, "{w}", 1, true)
  end
  marker = string.find(replaced, "{h}", 1, true)
  while marker ~= nil do
    replaced = string.sub(replaced, 1, marker - 1) .. text .. string.sub(replaced, marker + 3)
    marker = string.find(replaced, "{h}", 1, true)
  end
  return replaced
end

function M.window(values, count, offset)
  local out = {}
  local source = M.list(values)
  local start = M.number(offset, 0)
  if start < 0 then start = 0 end
  local take = M.number(count, 0)
  if take < 0 then take = 0 end
  local last = start + take
  if last > #source then last = #source end
  for index = start + 1, last do
    out[#out + 1] = source[index]
  end
  return out
end

function M.map_rows(values, mapper)
  local out = {}
  local source = M.list(values)
  for index = 1, #source do
    local mapped = mapper(source[index])
    if mapped ~= nil then out[#out + 1] = mapped end
  end
  return out
end

function M.artist(value)
  if type(value) ~= "table" then value = {} end
  local attributes = type(value.attributes) == "table" and value.attributes or value
  return {
    id = M.text(value.id),
    name = M.text(attributes.name),
    coverUrl = M.cover(attributes.artwork, 480),
  }
end

-- amp-api names the performers in a flat `artistName` string ("A & B"), and
-- only a `include=artists` request adds a real relationship. Splitting the
-- flat string keeps artist rows populated without a second round trip.
local function split_names(text)
  local out = {}
  local source = M.text(text)
  if source == "" then return out end
  local start = 1
  local length = string.len(source)
  local buffer = ""
  for index = 1, length do
    local byte = string.byte(source, index)
    local char = string.sub(source, index, index)
    if byte == 38 then
      local piece = M.trim(buffer)
      if piece ~= "" then out[#out + 1] = piece end
      buffer = ""
      index = index + 1
    elseif byte == 44 then
      local piece = M.trim(buffer)
      if piece ~= "" then out[#out + 1] = piece end
      buffer = ""
    else
      buffer = buffer .. char
    end
  end
  local piece = M.trim(buffer)
  if piece ~= "" then out[#out + 1] = piece end
  return out
end

function M.song(value)
  if type(value) ~= "table" then value = {} end
  local attributes = type(value.attributes) == "table" and value.attributes or value
  local relationships = type(value.relationships) == "table" and value.relationships or {}

  local artists = {}
  local performers = relationships.artists
  if type(performers) == "table" then
    artists = M.map_rows(performers.data, M.artist)
  end
  if #artists == 0 then
    local names = split_names(M.field(attributes, "artistName", "albumArtistName"))
    for index = 1, #names do
      artists[index] = { id = "", name = names[index] }
    end
  end

  local album_id = nil
  local albums = relationships.albums
  if type(albums) == "table" then
    local first = M.list(albums.data)[1]
    if type(first) == "table" then album_id = M.text(first.id) end
  end

  local previews = M.list(attributes.previews)
  local preview = nil
  if type(previews[1]) == "table" then preview = M.https(previews[1].url) end

  return {
    id = M.text(value.id),
    title = M.text(attributes.name),
    artists = artists,
    albumId = album_id,
    albumName = M.text(attributes.albumName),
    coverUrl = M.cover(attributes.artwork, 640),
    durationMs = M.number(attributes.durationInMillis, 0),
    trackNumber = M.number(attributes.trackNumber, 0),
    discNumber = M.number(attributes.discNumber, 0),
    isrc = M.text(attributes.isrc),
    hasLyrics = attributes.hasLyrics == true,
    hasTimedLyrics = attributes.hasTimeSyncedLyrics == true,
    previewUrl = preview,
  }
end

function M.album(value)
  if type(value) ~= "table" then value = {} end
  local attributes = type(value.attributes) == "table" and value.attributes or value
  local relationships = type(value.relationships) == "table" and value.relationships or {}
  local artists = {}
  local raw = relationships.artists
  if type(raw) == "table" then artists = M.map_rows(raw.data, M.artist) end
  if #artists == 0 then
    local names = split_names(M.field(attributes, "artistName", "albumArtistName"))
    for index = 1, #names do artists[index] = { id = "", name = names[index] } end
  end
  local tracks = nil
  local track_rows = relationships.tracks
  if type(track_rows) == "table" then
    tracks = M.map_rows(track_rows.data, M.song)
  end
  return {
    id = M.text(value.id),
    title = M.text(attributes.name),
    artists = artists,
    coverUrl = M.cover(attributes.artwork, 640),
    songCount = M.number(attributes.trackCount, 0),
    releaseDate = M.text(attributes.releaseDate),
    genreNames = M.list(attributes.genreNames),
    isSingle = attributes.isSingle == true,
    tracks = tracks,
  }
end

function M.playlist(value)
  if type(value) ~= "table" then value = {} end
  local attributes = type(value.attributes) == "table" and value.attributes or value
  local relationships = type(value.relationships) == "table" and value.relationships or {}
  local curator = nil
  if type(relationships.curator) == "table" then
    local first = M.list(relationships.curator.data)[1]
    if type(first) == "table" then curator = M.text((first.attributes or {}).name) end
  end
  if curator == nil or curator == "" then curator = M.text(attributes.curatorName) end
  return {
    id = M.text(value.id),
    name = M.text(attributes.name),
    description = M.text(M.field(attributes, "description", "descriptionStandard")),
    coverUrl = M.cover(attributes.artwork, 640),
    songCount = M.number(attributes.trackCount, 0),
    owner = curator,
    writable = attributes.canEdit == true,
    isPublic = true,
    isFavorites = false,
  }
end

function M.chart_playlist(value, storefront, kind)
  local playlist = M.playlist(value)
  if playlist.id == "" then
    playlist.id = "chart:" .. M.text(storefront) .. ":" .. M.text(kind)
  end
  if playlist.name == "" then
    playlist.name = M.text(kind) .. " chart"
  end
  return playlist
end

-- LRC generated from Apple's TTML / syllable timeline. The runtime's pattern
-- engine has no captures, so the conversion walks the text by hand.
local function two(value)
  local text = M.text(value)
  if string.len(text) >= 2 then return text end
  if string.len(text) == 1 then return "0" .. text end
  return "00"
end

local function three(value)
  local text = M.text(value)
  if string.len(text) >= 3 then return string.sub(text, 1, 3) end
  while string.len(text) < 3 do text = "0" .. text end
  return text
end

function M.lrc_time(milliseconds)
  local value = M.number(milliseconds, 0)
  if value < 0 then value = 0 end
  local minutes = math.floor(value / 60000)
  local seconds = math.floor((value % 60000) / 1000)
  local hundredths = math.floor((value % 1000) / 10)
  return "[" .. two(minutes) .. ":" .. two(seconds) .. "." .. two(hundredths) .. "]"
end

return M
